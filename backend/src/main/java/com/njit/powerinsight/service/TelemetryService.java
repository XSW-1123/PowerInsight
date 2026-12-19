package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.TelemetryReading;
import com.njit.powerinsight.mapper.TelemetryReadingMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 现场遥测接入、幂等去重、时效性与数据质量管理。 */
@Service
public class TelemetryService extends ServiceImpl<TelemetryReadingMapper, TelemetryReading> {

    private static final Map<String, Set<String>> UNITS = new HashMap<>();
    static {
        UNITS.put("ACTIVE_POWER", new HashSet<>(Arrays.asList("kW", "W")));
        UNITS.put("TEMPERATURE", new HashSet<>(Arrays.asList("℃", "°C", "C")));
        UNITS.put("HUMIDITY", new HashSet<>(Arrays.asList("%RH", "%")));
        UNITS.put("VOLTAGE", new HashSet<>(Arrays.asList("V", "kV")));
        UNITS.put("CURRENT", new HashSet<>(Arrays.asList("A", "kA")));
        UNITS.put("ENERGY", new HashSet<>(Arrays.asList("kWh", "MWh")));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> ingest(List<TelemetryReading> readings, String source, String sourceRef) {
        if (readings == null || readings.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "遥测记录不能为空");
        }
        if (readings.size() > 2000) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "单批最多接收 2000 条遥测");
        }
        int accepted = 0;
        int duplicates = 0;
        List<String> errors = new ArrayList<>();
        for (int i = 0; i < readings.size(); i++) {
            TelemetryReading reading = readings.get(i);
            try {
                prepare(reading, source, sourceRef);
                Long existing = baseMapper.selectCount(new LambdaQueryWrapper<TelemetryReading>()
                        .eq(TelemetryReading::getDedupeKey, reading.getDedupeKey()));
                if (existing != null && existing > 0) {
                    duplicates++;
                    continue;
                }
                this.save(reading);
                accepted++;
            } catch (BusinessException ex) {
                errors.add("第 " + (i + 1) + " 条：" + ex.getMessage());
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("accepted", accepted);
        result.put("duplicates", duplicates);
        result.put("rejected", errors.size());
        result.put("errors", errors.size() > 20 ? errors.subList(0, 20) : errors);
        result.put("source", source);
        result.put("sourceRef", sourceRef);
        return result;
    }

    /** 数据标准化与质量校验；异常值进入 SUSPECT，不参与实时判断。 */
    private void prepare(TelemetryReading r, String source, String sourceRef) {
        if (r == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "记录为空");
        }
        r.setMetric(r.getMetric() == null ? "" : r.getMetric().trim().toUpperCase());
        r.setSource(source);
        r.setSourceRef(StringUtils.hasText(sourceRef) ? sourceRef.trim() : "unknown");
        String error = validateReading(r);
        r.setQuality(error == null ? "GOOD" : "SUSPECT");
        r.setQualityReason(error);
        r.setDedupeKey(dedupeKey(r));
    }

    public static String validateReading(TelemetryReading r) {
        if (r.getDeviceId() == null && !StringUtils.hasText(r.getRoomCode())) {
            return "deviceId 与 roomCode 至少填写一项";
        }
        if (!UNITS.containsKey(r.getMetric())) {
            return "不支持的测点类型：" + r.getMetric();
        }
        if (r.getMetricValue() == null || !Double.isFinite(r.getMetricValue())) {
            return "测点数值必须为有限数字";
        }
        if (!StringUtils.hasText(r.getUnit()) || !UNITS.get(r.getMetric()).contains(r.getUnit().trim())) {
            return "测点单位不匹配：" + r.getMetric() + "/" + r.getUnit();
        }
        if (r.getCollectedAt() == null) {
            return "采集时间不能为空";
        }
        if (r.getCollectedAt().isAfter(LocalDateTime.now().plusMinutes(5))) {
            return "采集时间超过当前时间 5 分钟以上";
        }
        double value = r.getMetricValue();
        if ("HUMIDITY".equals(r.getMetric()) && (value < 0 || value > 100)) {
            return "湿度超出 0~100%RH 物理量程";
        }
        if ("TEMPERATURE".equals(r.getMetric()) && (value < -50 || value > 300)) {
            return "温度超出系统隔离量程，需人工确认";
        }
        if (("ACTIVE_POWER".equals(r.getMetric()) || "VOLTAGE".equals(r.getMetric())
                || "CURRENT".equals(r.getMetric()) || "ENERGY".equals(r.getMetric()))
                && (value < 0 || value > 1000000)) {
            return "电气量超出系统隔离量程，需人工确认";
        }
        return null;
    }

    /** 只返回有效且未超过时效的真实记录；查询不到时调用方必须显式回退并标注。 */
    public TelemetryReading latestForDevice(Long deviceId, String metric, int maxAgeMinutes) {
        if (deviceId == null) return null;
        TelemetryReading reading = latest(new LambdaQueryWrapper<TelemetryReading>()
                .eq(TelemetryReading::getDeviceId, deviceId)
                .eq(TelemetryReading::getMetric, metric));
        return fresh(reading, maxAgeMinutes) ? reading : null;
    }

    public TelemetryReading latestForRoom(String roomCode, String metric, int maxAgeMinutes) {
        if (!StringUtils.hasText(roomCode)) return null;
        TelemetryReading reading = latest(new LambdaQueryWrapper<TelemetryReading>()
                .eq(TelemetryReading::getRoomCode, roomCode)
                .eq(TelemetryReading::getMetric, metric));
        return fresh(reading, maxAgeMinutes) ? reading : null;
    }

    private TelemetryReading latest(LambdaQueryWrapper<TelemetryReading> wrapper) {
        return this.getOne(wrapper.eq(TelemetryReading::getQuality, "GOOD")
                .orderByDesc(TelemetryReading::getCollectedAt).last("LIMIT 1"), false);
    }

    private boolean fresh(TelemetryReading reading, int maxAgeMinutes) {
        return reading != null && reading.getCollectedAt() != null
                && Duration.between(reading.getCollectedAt(), LocalDateTime.now()).toMinutes() <= Math.max(maxAgeMinutes, 1)
                && !reading.getCollectedAt().isAfter(LocalDateTime.now().plusMinutes(5));
    }

    public Map<String, Object> status() {
        List<TelemetryReading> all = this.list();
        Map<String, Object> result = new HashMap<>();
        result.put("total", all.size());
        result.put("field", all.stream().filter(x -> "FIELD".equals(x.getSource())).count());
        result.put("imported", all.stream().filter(x -> "IMPORT".equals(x.getSource())).count());
        result.put("suspect", all.stream().filter(x -> "SUSPECT".equals(x.getQuality())).count());
        LocalDateTime latest = all.stream().map(TelemetryReading::getCollectedAt)
                .filter(x -> x != null).max(LocalDateTime::compareTo).orElse(null);
        result.put("latestCollectedAt", latest);
        result.put("online", latest != null && Duration.between(latest, LocalDateTime.now()).toMinutes() <= 15);
        result.put("dataPolicy", "仅 FIELD/IMPORT 可进入遥测表；SIMULATION 永不写入");
        return result;
    }

    public Map<String, Object> importCsv(MultipartFile file, String sourceRef) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "CSV 文件不能为空");
        }
        if (file.getSize() > 2 * 1024 * 1024) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "CSV 文件不能超过 2MB");
        }
        List<TelemetryReading> readings = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (!StringUtils.hasText(line) || line.trim().startsWith("#")) continue;
                List<String> cells = parseCsvLine(line);
                if (cells.get(0).equalsIgnoreCase("deviceId")) continue;
                if (cells.size() != 7) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "第 " + lineNo + " 行应为 7 列");
                }
                TelemetryReading r = new TelemetryReading();
                if (StringUtils.hasText(cells.get(0))) r.setDeviceId(Long.valueOf(cells.get(0).trim()));
                r.setRoomCode(cells.get(1).trim());
                r.setMetric(cells.get(2).trim());
                r.setMetricValue(Double.valueOf(cells.get(3).trim()));
                r.setUnit(cells.get(4).trim());
                r.setCollectedAt(LocalDateTime.parse(cells.get(5).trim()));
                r.setSequenceNo(cells.get(6).trim());
                readings.add(r);
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "CSV 解析失败：" + ex.getMessage());
        }
        return ingest(readings, "IMPORT", sourceRef);
    }

    /** 支持双引号与转义逗号，避免直接 split 破坏含逗号的来源字段。 */
    static List<String> parseCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"'); i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                cells.add(cell.toString()); cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    private static String dedupeKey(TelemetryReading r) {
        try {
            String raw = r.getSource() + "|" + r.getSourceRef() + "|" + r.getDeviceId() + "|"
                    + r.getRoomCode() + "|" + r.getMetric() + "|" + r.getCollectedAt() + "|" + r.getSequenceNo();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("无法生成遥测去重键", ex);
        }
    }
}
