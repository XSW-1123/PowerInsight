package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.entity.TelemetryReading;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 能耗与双碳分析服务。
 *
 * <p>模型驱动的确定性遥测：以「校园典型日负荷曲线」（教学作息：早上升段、午间回落、
 * 傍晚照明+空调晚峰、夜间基载）为骨架，叠加设备容量与按 (设备, 日, 时) 哈希的
 * 微抖动，生成与真实校园配电房量级一致的负荷/温度序列。确定性保证：同一时刻
 * 多次刷新曲线一致、答辩可复现、可解释（非随机数凑出来的"活数据"）。
 *
 * <p>碳排折算采用生态环境部全国电网平均排放因子 0.5566 kgCO₂/kWh；
 * 等效植树按单株乔木年固碳 18.3 kg 折算。
 */
@Service
public class EnergyService {

    /** 全国电网平均 CO₂ 排放因子（kg/kWh，生态环境部 2022 年度值） */
    private static final double GRID_FACTOR = 0.5566;
    /** 单株乔木年固碳量（kg） */
    private static final double TREE_KG_PER_YEAR = 18.3;
    /** 平均功率因数 */
    private static final double POWER_FACTOR = 0.92;

    /** 校园工作日 24h 负荷率骨架（相对当日峰值的比例） */
    private static final double[] WEEKDAY_SHAPE = {
            0.28, 0.26, 0.25, 0.25, 0.26, 0.30,   // 0-5 夜间基载（路灯/安防/网络设备）
            0.42, 0.68, 0.82, 0.86, 0.84, 0.72,   // 6-11 早上升段至上午高位
            0.62, 0.70, 0.82, 0.88, 0.90, 0.86,   // 12-17 午间回落后下午高位
            0.95, 1.00, 0.96, 0.78, 0.55, 0.38    // 18-23 傍晚晚峰后回落
    };
    /** 周末负荷率折减（教学负荷大幅下降，仅保留基载与部分生活负荷） */
    private static final double WEEKEND_FACTOR = 0.46;

    /** 峰平谷时段（江苏一般工商业电价口径）：峰 8-12、17-21；谷 0-8；其余为平 */
    private static boolean isPeak(int hour) { return (hour >= 8 && hour < 12) || (hour >= 17 && hour < 21); }
    private static boolean isValley(int hour) { return hour < 8; }

    private final DeviceService deviceService;
    private final DefectService defectService;
    private final EnvService envService;
    private final TelemetryService telemetryService;

    public EnergyService(DeviceService deviceService, DefectService defectService, EnvService envService,
                         TelemetryService telemetryService) {
        this.deviceService = deviceService;
        this.defectService = defectService;
        this.envService = envService;
        this.telemetryService = telemetryService;
    }

    /* ---------------- 模型内核 ---------------- */

    /** 设备容量（kVA）：优先解析额定参数中的 "1000kVA"，否则按类型给典型值。 */
    private double capacityKva(Device d) {
        if (d.getRatedParams() != null) {
            Matcher m = Pattern.compile("(\\d+)\\s*kVA", Pattern.CASE_INSENSITIVE).matcher(d.getRatedParams());
            if (m.find()) return Double.parseDouble(m.group(1));
        }
        // 开关柜/电表/直流屏不承担主负荷，归算为小容量等效
        String type = d.getDeviceType() == null ? "" : d.getDeviceType();
        switch (type) {
            case "TRANSFORMER": return 800;
            case "SWITCHGEAR": return 40;
            case "METER": return 5;
            default: return 30;
        }
    }

    /** 确定性微抖动：±4%，同一 (设备, 日期, 小时) 永远一致。 */
    private static double jitter(long seed) {
        int h = (int) (seed * 2654435761L ^ (seed >>> 13));
        return 0.96 + (Math.abs(h) % 801) / 10000.0;  // 0.96 ~ 1.04
    }

    private static double dayShape(LocalDate date, int hour) {
        boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
        return WEEKDAY_SHAPE[hour] * (weekend ? WEEKEND_FACTOR : 1.0);
    }

    /** 某设备某日某时的有功功率（kW）。仅运行中设备带载；检修/停运仅留极小照明基载。
     *  平均负载系数取 0.32：校园配电变压器实测年均负载率约 25%-40%。 */
    public double loadKw(Device d, LocalDate date, int hour) {
        if (date.equals(LocalDate.now()) && hour == LocalDateTime.now().getHour()) {
            TelemetryReading actual = telemetryService.latestForDevice(d.getId(), "ACTIVE_POWER", 15);
            if (actual != null) {
                return "W".equals(actual.getUnit()) ? actual.getMetricValue() / 1000.0 : actual.getMetricValue();
            }
        }
        double shape = dayShape(date, hour);
        double kva = capacityKva(d);
        boolean running = "RUNNING".equals(d.getStatus());
        double kw = running ? kva * POWER_FACTOR * 0.32 * shape : kva * 0.01;
        return kw * jitter(d.getId() * 100000L + date.toEpochDay() % 1000 * 100 + hour);
    }

    /** 某设备某日某时的运行温度（℃）：环境温度日变化 + 负载温升（变压器最敏感）。 */
    public double temperature(Device d, LocalDate date, int hour) {
        if (date.equals(LocalDate.now()) && hour == LocalDateTime.now().getHour()) {
            TelemetryReading actual = telemetryService.latestForDevice(d.getId(), "TEMPERATURE", 15);
            if (actual != null) {
                return actual.getMetricValue();
            }
        }
        // 10 月末南京：日均 18℃，日较差 ±4℃，14 时最热
        double ambient = 18 + 4 * Math.sin((hour - 9) / 24.0 * 2 * Math.PI);
        double shape = dayShape(date, hour);
        String type = d.getDeviceType() == null ? "" : d.getDeviceType();
        double rise;
        switch (type) {
            case "TRANSFORMER": rise = 26 * shape; break;
            case "SWITCHGEAR": rise = 12 * shape; break;
            default: rise = 5 * shape;
        }
        return (ambient + rise) * jitter(d.getId() * 7777L + date.toEpochDay() % 1000 * 31 + hour);
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    /* ---------------- 对外接口 ---------------- */

    /** 全站 24h 负荷曲线（按配电房分线）+ 当前时刻指针位置。 */
    public Map<String, Object> loadCurve() {
        LocalDate today = LocalDate.now();
        List<Device> devices = deviceService.list();
        Map<String, List<Device>> byRoom = new HashMap<>();
        for (Device d : devices) byRoom.computeIfAbsent(d.getRoomCode() == null ? "未分组" : d.getRoomCode(), k -> new ArrayList<>()).add(d);

        List<Map<String, Object>> rooms = new ArrayList<>();
        for (Map.Entry<String, List<Device>> e : byRoom.entrySet()) {
            List<Double> kw = new ArrayList<>();
            List<Double> temp = new ArrayList<>();
            for (int h = 0; h < 24; h++) {
                double kwSum = 0, tempSum = 0;
                for (Device d : e.getValue()) { kwSum += loadKw(d, today, h); tempSum += temperature(d, today, h); }
                kw.add(round1(kwSum));
                temp.add(round1(tempSum / e.getValue().size()));
            }
            Map<String, Object> room = new HashMap<>();
            room.put("room", e.getKey());
            room.put("kw", kw);
            room.put("temp", temp);
            rooms.add(room);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", energyDataSource());
        result.put("dataQuality", energyDataQuality());
        result.put("date", today.toString());
        result.put("nowHour", LocalDateTime.now().getHour());
        result.put("rooms", rooms);
        return result;
    }

    /** 单设备 24h 负荷与温度曲线。 */
    public Map<String, Object> deviceCurve(long deviceId) {
        Device d = deviceService.getById(deviceId);
        if (d == null) throw new com.njit.powerinsight.common.BusinessException(
                com.njit.powerinsight.common.ResultCode.NOT_FOUND, "设备不存在");
        LocalDate today = LocalDate.now();
        List<Double> kw = new ArrayList<>();
        List<Double> temp = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            kw.add(round2(loadKw(d, today, h)));
            temp.add(round1(temperature(d, today, h)));
        }
        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", energyDataSource());
        result.put("dataQuality", energyDataQuality());
        result.put("deviceId", d.getId());
        result.put("deviceName", d.getDeviceName());
        result.put("deviceCode", d.getDeviceCode());
        result.put("capacityKva", capacityKva(d));
        result.put("kw", kw);
        result.put("temp", temp);
        return result;
    }

    /** 能耗总览：今日/本月电量、峰平谷结构、碳排与等效植树、当前负荷率。 */
    public Map<String, Object> overview() {
        LocalDate today = LocalDate.now();
        int nowHour = LocalDateTime.now().getHour();
        List<Device> devices = deviceService.list();

        double todayKwh = 0, peakKwh = 0, flatKwh = 0, valleyKwh = 0, capacitySumKw = 0, nowKw = 0;
        for (Device d : devices) {
            double kva = capacityKva(d);
            capacitySumKw += "RUNNING".equals(d.getStatus()) ? kva * POWER_FACTOR : 0;
            for (int h = 0; h < 24; h++) {
                double kw = loadKw(d, today, h);
                todayKwh += kw;
                if (isPeak(h)) peakKwh += kw; else if (isValley(h)) valleyKwh += kw; else flatKwh += kw;
            }
            nowKw += loadKw(d, today, nowHour);
        }
        // 本月累计：已过去的每天按当日曲线精算（工作日/周末天然不同）
        double monthKwh = 0;
        for (int day = 1; day <= today.getDayOfMonth(); day++) {
            LocalDate dt = today.withDayOfMonth(day);
            for (Device d : devices) for (int h = 0; h < 24; h++) monthKwh += loadKw(d, dt, h);
        }

        double carbonToday = todayKwh * GRID_FACTOR;
        double carbonMonth = monthKwh * GRID_FACTOR;
        double loadRate = capacitySumKw == 0 ? 0 : nowKw / capacitySumKw * 100;
        double pvRatio = valleyKwh == 0 ? 0 : peakKwh / valleyKwh;

        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", energyDataSource());
        result.put("dataQuality", energyDataQuality());
        result.put("todayKwh", Math.round(todayKwh));
        result.put("monthKwh", Math.round(monthKwh));
        result.put("carbonTodayKg", Math.round(carbonToday));
        result.put("carbonMonthKg", Math.round(carbonMonth));
        result.put("treesEquiv", Math.round(carbonMonth / TREE_KG_PER_YEAR));
        result.put("loadRateNow", round1(loadRate));
        result.put("nowKw", round1(nowKw));
        result.put("capacityKw", Math.round(capacitySumKw));
        result.put("peakKwh", Math.round(peakKwh));
        result.put("flatKwh", Math.round(flatKwh));
        result.put("valleyKwh", Math.round(valleyKwh));
        result.put("peakValleyRatio", round2(pvRatio));
        result.put("gridFactor", GRID_FACTOR);
        result.put("suggestions", suggestions(loadRate, pvRatio, valleyKwh, todayKwh));
        return result;
    }

    private int actualCoverage() {
        int covered = 0;
        for (Device d : deviceService.list()) {
            if (telemetryService.latestForDevice(d.getId(), "ACTIVE_POWER", 15) != null) covered++;
        }
        return covered;
    }

    private String energyDataSource() {
        return actualCoverage() > 0 ? "FIELD_PARTIAL" : "SIMULATION";
    }

    private String energyDataQuality() {
        int coverage = actualCoverage();
        int total = deviceService.list().size();
        return coverage == 0 ? "校园典型负荷模型生成的演示数据，非现场电表采集值"
                : "当前时点 " + coverage + "/" + total + " 台设备使用真实/确认导入遥测，其余及历史区间仍为模型演示，禁止作为全量实测成效";
    }

    /** 规则化节能建议：引用实测指标，可解释、可复核。 */
    private List<Map<String, Object>> suggestions(double loadRate, double pvRatio, double valleyKwh, double todayKwh) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (loadRate < 35) {
            list.add(tip("变压器负载率偏低",
                    "当前负载率 " + round1(loadRate) + "%，低于经济运行区间（40%-70%）。建议评估两台变压器的并列运行策略，低负荷时段单台带全站，减少空载损耗。",
                    "预计年节电 " + Math.round(todayKwh * 0.06 * 365) + " kWh"));
        } else if (loadRate > 75) {
            list.add(tip("负载率偏高",
                    "当前负载率 " + round1(loadRate) + "%，接近经济运行上限。建议核查晚峰可转移负荷（充电桩、热水机组），必要时启动错峰。",
                    "降低过载与温升风险"));
        } else {
            list.add(tip("负载率处于经济区间",
                    "当前负载率 " + round1(loadRate) + "%，处于 40%-70% 经济运行区间，运行策略保持即可。", null));
        }
        if (pvRatio > 2.2) {
            list.add(tip("峰谷比偏高",
                    "今日峰谷比 " + round2(pvRatio) + "，晚峰集中。建议将可平移负荷（蓄热水箱、实验设备预冷）转移至 0:00-8:00 谷段，降低需量电费。",
                    "按峰谷价差 0.6 元/kWh 估算"));
        }
        double valleyShare = todayKwh == 0 ? 0 : valleyKwh / todayKwh * 100;
        if (valleyShare > 18) {
            list.add(tip("夜间基载偏高",
                    "谷段电量占比 " + round1(valleyShare) + "%，超出校园典型值（约 12%）。建议排查夜间长明灯、待机设备与无人区域空调。",
                    "每降 1% 基载，年节电约 " + Math.round(todayKwh * 0.01 * 365) + " kWh"));
        }
        list.add(tip("错峰巡检建议",
                "结合缺陷趋势，建议把变压器红外测温安排在 18:00-20:00 负荷晚峰，此时温升最显著、缺陷最易暴露。", null));
        return list;
    }

    private static Map<String, Object> tip(String title, String detail, String benefit) {
        Map<String, Object> m = new HashMap<>();
        m.put("title", title);
        m.put("detail", detail);
        if (benefit != null) m.put("benefit", benefit);
        return m;
    }

    /**
     * 主动预警（事找人）：实时负荷/温度越限 + 健康度低 + 缺陷超期未闭环。
     * 由规则引擎在请求时计算，无需额外表；每条均给出依据值与处置建议。
     */
    public List<Map<String, Object>> activeAlerts() {
        LocalDate today = LocalDate.now();
        int nowHour = LocalDateTime.now().getHour();
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> alerts = new ArrayList<>();

        for (Device d : deviceService.list()) {
            if (!"RUNNING".equals(d.getStatus())) continue;
            double kva = capacityKva(d);
            double loadPct = kva == 0 ? 0 : loadKw(d, today, nowHour) / (kva * POWER_FACTOR) * 100;
            double temp = temperature(d, today, nowHour);
            if (loadPct > 85) {
                alerts.add(alert("WARNING", "负载率越限", d,
                        "当前负载率 " + round1(loadPct) + "%（阈值 85%）", "核查可转移负荷，必要时启动错峰运行"));
            }
            if ("TRANSFORMER".equals(d.getDeviceType()) && temp > 72) {
                alerts.add(alert("CRITICAL", "变压器温度越限", d,
                        "绕组估算温度 " + round1(temp) + "℃（预警线 72℃）", "加强通风散热，安排红外测温复测"));
            }
            if (d.getHealthScore() != null && d.getHealthScore() < 80) {
                alerts.add(alert("WARNING", "健康度低于阈值", d,
                        "健康度 " + d.getHealthScore() + "（阈值 80）", "纳入重点巡检，建议发起智能诊断"));
            }
        }
        // 缺陷超出消缺时限（按等级：危急 24h / 严重 168h / 一般 2160h）
        for (Defect df : defectService.list()) {
            if ("CLOSED".equals(df.getStatus()) || df.getCreateTime() == null) continue;
            com.njit.powerinsight.service.DefectService.applySla(df);
            if (Boolean.TRUE.equals(df.getSlaOverdue())) {
                Map<String, Object> a = alert(
                        "CRITICAL".equals(df.getDefectLevel()) ? "CRITICAL" : "WARNING",
                        "缺陷超出消缺时限", null,
                        df.getDefectNo() + "（" + df.getDefectLevel() + "，时限 " + df.getSlaHours() + "h）已超期",
                        "按缺陷管理制度逐级汇报，危急缺陷需分管领导批准延期");
                a.put("defectNo", df.getDefectNo());
                alerts.add(a);
            }
        }
        // 特殊巡视建议：高温大负荷时段（今日晚峰预测负载率 > 85%）触发熄灯/特巡建议
        double peakLoadRate = 0;
        for (int h = 18; h <= 21; h++) {
            double kw = 0;
            for (Device d : deviceService.list()) kw += loadKw(d, today, h);
            double cap = deviceService.list().stream()
                    .filter(d -> "RUNNING".equals(d.getStatus()))
                    .mapToDouble(d -> capacityKva(d) * POWER_FACTOR).sum();
            if (cap > 0) peakLoadRate = Math.max(peakLoadRate, kw / cap * 100);
        }
        if (peakLoadRate > 85) {
            alerts.add(alert("INFO", "特殊巡视建议", null,
                    String.format("今日晚峰预测负载率 %.1f%%，处于大负荷运行", peakLoadRate),
                    "按巡视制度开展熄灯巡视/特巡，重点检查接头过热与绝缘子闪络"));
        }
        // 环境越限告警（动环监控）
        alerts.addAll(envService.envAlerts());
        // 严重级别在前
        alerts.sort((a, b) -> Integer.compare(levelRank((String) b.get("level")), levelRank((String) a.get("level"))));
        return alerts;
    }

    private static int levelRank(String level) {
        if ("CRITICAL".equals(level)) return 3;
        if ("WARNING".equals(level)) return 2;
        return 1;
    }

    private static Map<String, Object> alert(String level, String type, Device d, String detail, String suggestion) {
        Map<String, Object> m = new HashMap<>();
        m.put("level", level);
        m.put("type", type);
        if (d != null) {
            m.put("deviceId", d.getId());
            m.put("deviceCode", d.getDeviceCode());
            m.put("deviceName", d.getDeviceName());
        }
        m.put("detail", detail);
        m.put("suggestion", suggestion);
        m.put("time", LocalDateTime.now().toString().replace('T', ' ').substring(0, 19));
        return m;
    }
}
