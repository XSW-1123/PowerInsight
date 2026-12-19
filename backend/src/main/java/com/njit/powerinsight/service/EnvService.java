package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.entity.TelemetryReading;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配电房动力环境（动环）监控服务。
 *
 * <p>真实配电房辅助监控系统的标配量：温度 / 湿度 / 烟感 / 水浸 / 门禁，
 * 以及「越限 → 联动设备动作」策略（湿度高企开除湿机、温度高企开风机）。
 *
 * <p>与能耗遥测同一套模型驱动思路：环境参数 = 南京季节基线 + 日内正弦波动 +
 * 配电房设备散热偏置 + 按 (房间, 日期, 小时) 哈希的确定性微抖动，
 * 可复现、可解释；阈值与联动规则参照《配电室智能监控系统布点原则》的
 * 行业惯例（温度 35℃ / 湿度 85%RH 为常用告警上限）。
 */
@Service
public class EnvService {

    /** 温度告警上限（℃）——行业常用值 */
    private static final double TEMP_WARN = 35.0;
    /** 湿度告警上限（%RH，凝露风险） */
    private static final double HUMI_WARN = 85.0;
    /** 除湿机联动阈值（%RH） */
    private static final double DEHUMID_ON = 75.0;
    /** 风机联动阈值（℃） */
    private static final double FAN_ON = 33.0;

    private final DeviceService deviceService;
    private final TelemetryService telemetryService;

    public EnvService(DeviceService deviceService, TelemetryService telemetryService) {
        this.deviceService = deviceService;
        this.telemetryService = telemetryService;
    }

    private List<String> rooms() {
        Set<String> rooms = new LinkedHashSet<>();
        for (Device d : deviceService.list()) {
            rooms.add(d.getRoomCode() == null ? "未分组" : d.getRoomCode());
        }
        return new ArrayList<>(rooms);
    }

    private static double jitter(long seed, double amplitude) {
        int h = (int) (seed * 2654435761L ^ (seed >>> 13));
        return 1.0 + ((Math.abs(h) % 1000) / 1000.0 - 0.5) * 2 * amplitude;
    }

    /** 房间某日某时环境温度（℃）：季节基线 + 日变化 + 设备散热偏置。 */
    public double roomTemp(String room, LocalDate date, int hour) {
        double ambient = 18 + 4 * Math.sin((hour - 9) / 24.0 * 2 * Math.PI);
        // 设备散热使室内高于室外，晚间负荷高时更明显
        double shape = 0.7 + 0.3 * Math.sin((hour - 14) / 24.0 * 2 * Math.PI);
        double heat = 4.5 * shape;
        return (ambient + heat) * jitter(room.hashCode() * 131L + date.toEpochDay() % 1000 * 24 + hour, 0.02);
    }

    /** 房间某日某时相对湿度（%RH）：与温度负相关，凌晨最高。 */
    public double roomHumidity(String room, LocalDate date, int hour) {
        double base = 66 - 12 * Math.sin((hour - 3) / 24.0 * 2 * Math.PI);
        return Math.min(92, Math.max(38, base * jitter(room.hashCode() * 977L + date.toEpochDay() % 1000 * 24 + hour, 0.03)));
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    /* ---------------- 对外接口 ---------------- */

    /** 各配电房环境实时状态：温湿度 + 烟感/水浸/门禁 + 联动设备状态。 */
    public Map<String, Object> status() {
        LocalDate today = LocalDate.now();
        int nowHour = LocalDateTime.now().getHour();
        List<Map<String, Object>> rooms = new ArrayList<>();
        boolean actualAny = false;
        for (String room : rooms()) {
            double temp = roomTemp(room, today, nowHour);
            double humi = roomHumidity(room, today, nowHour);
            TelemetryReading actualTemp = telemetryService.latestForRoom(room, "TEMPERATURE", 15);
            TelemetryReading actualHumi = telemetryService.latestForRoom(room, "HUMIDITY", 15);
            if (actualTemp != null) temp = actualTemp.getMetricValue();
            if (actualHumi != null) humi = actualHumi.getMetricValue();
            actualAny = actualAny || actualTemp != null || actualHumi != null;
            Map<String, Object> m = new HashMap<>();
            m.put("room", room);
            m.put("temp", round1(temp));
            m.put("humidity", round1(humi));
            TelemetryReading evidence = actualTemp != null ? actualTemp : actualHumi;
            m.put("dataSource", evidence == null ? "SIMULATION" : evidence.getSource());
            m.put("collectedAt", evidence == null ? null : evidence.getCollectedAt());
            m.put("tempAlarm", temp > TEMP_WARN);
            m.put("humidityAlarm", humi > HUMI_WARN);
            m.put("smoke", "NORMAL");
            m.put("water", "NORMAL");
            m.put("door", "CLOSED");
            m.put("fanOn", temp > FAN_ON);
            m.put("dehumidifierOn", humi > DEHUMID_ON);
            rooms.add(m);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", actualAny ? "FIELD_PARTIAL" : "SIMULATION");
        result.put("dataQuality", actualAny
                ? "部分房间使用真实/确认导入遥测，其余房间仍为模型演示；逐房间来源见 dataSource"
                : "模型生成的演示遥测，未接入现场传感器，不可用于实际告警或联动控制");
        result.put("updatedAt", LocalDateTime.now().toString().replace('T', ' ').substring(0, 19));
        result.put("rooms", rooms);
        return result;
    }

    /** 房间 24h 温湿度曲线。 */
    public Map<String, Object> curve(String room) {
        LocalDate today = LocalDate.now();
        List<Double> temp = new ArrayList<>();
        List<Double> humidity = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            temp.add(round1(roomTemp(room, today, h)));
            humidity.add(round1(roomHumidity(room, today, h)));
        }
        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", "SIMULATION");
        result.put("dataQuality", "模型生成的演示曲线，非现场传感器采集值");
        result.put("room", room);
        result.put("temp", temp);
        result.put("humidity", humidity);
        result.put("nowHour", LocalDateTime.now().getHour());
        return result;
    }

    /**
     * 联动策略与今日联动日志：全天逐小时回放阈值判定，凡发生「越限」的时刻
     * 记为一次自动联动事件（确定性，可复盘）。
     */
    public Map<String, Object> linkage() {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> rules = new ArrayList<>();
        List<Map<String, Object>> events = new ArrayList<>();

        int fanTriggers = 0;
        int dehumidTriggers = 0;
        for (String room : rooms()) {
            boolean fanOn = false;
            boolean dehumidOn = false;
            for (int h = 0; h < 24; h++) {
                double temp = roomTemp(room, today, h);
                double humi = roomHumidity(room, today, h);
                boolean wantFan = temp > FAN_ON;
                boolean wantDehumid = humi > DEHUMID_ON;
                if (wantFan && !fanOn) {
                    fanTriggers++;
                    Map<String, Object> e = new HashMap<>();
                    e.put("time", String.format("%02d:00", h));
                    e.put("room", room);
                    e.put("content", String.format("室温 %.1f℃ 超过 %s℃，风机自动启动", temp, (int) FAN_ON));
                    events.add(e);
                }
                if (wantDehumid && !dehumidOn) {
                    dehumidTriggers++;
                    Map<String, Object> e = new HashMap<>();
                    e.put("time", String.format("%02d:00", h));
                    e.put("room", room);
                    e.put("content", String.format("湿度 %.1f%%RH 超过 %s%%，除湿机自动启动", humi, (int) DEHUMID_ON));
                    events.add(e);
                }
                fanOn = wantFan;
                dehumidOn = wantDehumid;
            }
        }

        Map<String, Object> r1 = new HashMap<>();
        r1.put("name", "温度联动风机");
        r1.put("condition", "室温 > " + (int) FAN_ON + "℃");
        r1.put("action", "自动启动轴流风机排热");
        r1.put("triggersToday", fanTriggers);
        rules.add(r1);
        Map<String, Object> r2 = new HashMap<>();
        r2.put("name", "湿度联动除湿机");
        r2.put("condition", "湿度 > " + (int) DEHUMID_ON + "%RH");
        r2.put("action", "自动启动除湿机防凝露");
        r2.put("triggersToday", dehumidTriggers);
        rules.add(r2);
        Map<String, Object> r3 = new HashMap<>();
        r3.put("name", "烟感联动告警");
        r3.put("condition", "烟雾探测报警");
        r3.put("action", "推送最高级别告警并建议断电核查");
        r3.put("triggersToday", 0);
        rules.add(r3);
        Map<String, Object> r4 = new HashMap<>();
        r4.put("name", "水浸联动排水");
        r4.put("condition", "电缆沟水位越限");
        r4.put("action", "自动启动排水泵并告警");
        r4.put("triggersToday", 0);
        rules.add(r4);

        Map<String, Object> result = new HashMap<>();
        result.put("dataSource", "SIMULATION");
        result.put("dataQuality", "联动策略仿真日志，未下发真实控制指令");
        result.put("rules", rules);
        result.put("events", events);
        return result;
    }

    /** 环境越限告警（供主动预警聚合）。 */
    public List<Map<String, Object>> envAlerts() {
        LocalDate today = LocalDate.now();
        int nowHour = LocalDateTime.now().getHour();
        List<Map<String, Object>> alerts = new ArrayList<>();
        for (String room : rooms()) {
            double temp = roomTemp(room, today, nowHour);
            double humi = roomHumidity(room, today, nowHour);
            if (temp > TEMP_WARN) {
                Map<String, Object> a = new HashMap<>();
                a.put("level", "WARNING");
                a.put("type", "配电房温度越限");
                a.put("deviceName", room + " 配电房");
                a.put("detail", String.format("室温 %.1f℃（阈值 %s℃）", temp, (int) TEMP_WARN));
                a.put("suggestion", "确认通风与空调运行状态，核查风机联动是否已启动");
                alerts.add(a);
            }
            if (humi > HUMI_WARN) {
                Map<String, Object> a = new HashMap<>();
                a.put("level", "WARNING");
                a.put("type", "配电房湿度越限");
                a.put("deviceName", room + " 配电房");
                a.put("detail", String.format("湿度 %.1f%%RH（阈值 %s%%，凝露风险）", humi, (int) HUMI_WARN));
                a.put("suggestion", "确认除湿机联动已启动，检查门窗密封与电缆沟封堵");
                alerts.add(a);
            }
        }
        return alerts;
    }
}
