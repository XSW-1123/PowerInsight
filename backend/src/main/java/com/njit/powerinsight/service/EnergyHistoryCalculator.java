package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.TelemetryReading;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 真实历史电量计算（纯函数，可单测）。
 *
 * <p>计量优先级：
 * <ol>
 *   <li>电表累计电量（DL/T 645 当前/冻结电能思路）：区间首尾累计值之差；
 *       表计清零/倒走单独计数，不把负增量当节电；</li>
 *   <li>无累计电量时，才用有功功率梯形积分；超过允许间隔的断点不插值，
 *       避免把停机/通信中断伪装成用电。</li>
 * </ol>
 *
 * <p>输出必须带覆盖率、基线缺失、断点、表计清零和可信标记。覆盖率不足
 * 或存在清零时不得宣称为完整结算电量。
 */
public final class EnergyHistoryCalculator {

    private EnergyHistoryCalculator() {
    }

    public static Map<String, Object> calculate(List<TelemetryReading> readings,
                                                LocalDateTime start, LocalDateTime end,
                                                int expectedMeterIntervalMinutes,
                                                int expectedPowerIntervalMinutes) {
        List<TelemetryReading> safe = readings == null ? new ArrayList<>() : readings;
        Map<String, List<TelemetryReading>> energyByPoint = new LinkedHashMap<>();
        Map<String, List<TelemetryReading>> powerByPoint = new LinkedHashMap<>();
        for (TelemetryReading r : safe) {
            if (r == null || r.getCollectedAt() == null || r.getMetricValue() == null
                    || !Double.isFinite(r.getMetricValue()) || !"GOOD".equals(r.getQuality())
                    || (!"FIELD".equals(r.getSource()) && !"IMPORT".equals(r.getSource()))) continue;
            String key = pointKey(r);
            if ("ENERGY".equals(r.getMetric()) && ("kWh".equalsIgnoreCase(r.getUnit()) || "MWh".equalsIgnoreCase(r.getUnit()))) {
                energyByPoint.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            } else if ("ACTIVE_POWER".equals(r.getMetric())
                    && ("kW".equalsIgnoreCase(r.getUnit()) || "W".equalsIgnoreCase(r.getUnit()))) {
                powerByPoint.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }
        }
        Set<String> keys = new HashSet<>();
        keys.addAll(energyByPoint.keySet());
        keys.addAll(powerByPoint.keySet());

        List<Map<String, Object>> points = new ArrayList<>();
        double total = 0;
        int methods = 0;
        boolean meterMethod = false, powerMethod = false;
        boolean anyBaselineMissing = false, anyReset = false, anyIncomplete = false, anyBoundaryUnaligned = false;
        double coverageSum = 0;
        int coverageCount = 0;

        for (String key : keys) {
            boolean useMeter = energyByPoint.containsKey(key);
            Map<String, Object> point = useMeter
                    ? meterResult(key, energyByPoint.get(key), start, end, Math.max(1, expectedMeterIntervalMinutes))
                    : powerResult(key, powerByPoint.get(key), start, end, Math.max(1, expectedPowerIntervalMinutes));
            points.add(point);
            total += ((Number) point.get("energyKwh")).doubleValue();
            double cov = ((Number) point.get("coveragePct")).doubleValue();
            coverageSum += cov;
            coverageCount++;
            if (useMeter) meterMethod = true; else powerMethod = true;
            anyBaselineMissing |= Boolean.TRUE.equals(point.get("baselineMissing"));
            anyReset |= ((Number) point.get("meterResets")).intValue() > 0;
            anyIncomplete |= !Boolean.TRUE.equals(point.get("completeSeries"));
            anyBoundaryUnaligned |= !Boolean.TRUE.equals(point.get("boundaryAligned"));
        }
        if (meterMethod && powerMethod) methods = 3;
        else if (meterMethod) methods = 1;
        else if (powerMethod) methods = 2;

        double coverage = coverageCount == 0 ? 0 : round2(coverageSum / coverageCount);
        String method = methods == 3 ? "MIXED" : methods == 1 ? "METER_CUMULATIVE"
                : methods == 2 ? "POWER_INTEGRATION" : "INSUFFICIENT_DATA";
        List<String> warnings = new ArrayList<>();
        if (coverageCount == 0) warnings.add("所选区间没有可用的 FIELD/IMPORT 真实遥测，不能计算历史电量");
        if (anyBaselineMissing) warnings.add("部分测点缺少区间起点前的累计电量基线，电量只从首个有效读数起算");
        if (anyIncomplete) warnings.add("部分测点有效读数不足两个，无法形成可核验的计量区间");
        if (anyBoundaryUnaligned) warnings.add("部分测点首个累计值早于查询起点，区间边界未对齐，起止电量需人工核对");
        if (anyReset) warnings.add("检测到电表累计值回退/清零，回退区间电量无法还原，需以电表冻结量或换表记录核对");
        if (coverageCount > 0 && coverage < 95) warnings.add("数据覆盖率低于 95%，结果只能用于趋势分析，不能直接作为结算依据");
        boolean trusted = coverageCount > 0 && coverage >= 95 && !anyBaselineMissing && !anyReset
                && !anyIncomplete && !anyBoundaryUnaligned;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("start", start.toString());
        result.put("end", end.toString());
        result.put("energyKwh", round2(total));
        result.put("method", method);
        result.put("coveragePct", coverage);
        result.put("trustedForSettlement", trusted);
        result.put("baselineMissing", anyBaselineMissing);
        result.put("meterResets", anyReset);
        result.put("pointCount", points.size());
        result.put("points", points);
        result.put("warnings", warnings);
        result.put("dataPolicy", "仅使用 FIELD/IMPORT 遥测；演示模型数据不进入历史电量计算");
        return result;
    }

    private static Map<String, Object> meterResult(String key, List<TelemetryReading> raw,
                                                   LocalDateTime start, LocalDateTime end,
                                                   int expectedMinutes) {
        List<TelemetryReading> list = validBetween(raw, start.minusDays(2), end);
        list.sort(Comparator.comparing(TelemetryReading::getCollectedAt));
        Map<String, Object> result = base(key, list, "METER_CUMULATIVE");
        boolean baselineMissing = true;
        TelemetryReading previous = null;
        for (TelemetryReading r : list) {
            if (!r.getCollectedAt().isAfter(start)) {
                previous = r;
                baselineMissing = false;
                break;
            }
        }
        if (previous != null && previous.getCollectedAt().isBefore(start.minusDays(1))) {
            // 超过两天的旧基线不能代表区间起点，视为缺基线。
            previous = null;
            baselineMissing = true;
        }
        boolean boundaryAligned = previous != null
                && !previous.getCollectedAt().isBefore(start.minusMinutes(1))
                && !previous.getCollectedAt().isAfter(start.plusMinutes(expectedMinutes));
        double energy = 0;
        int resets = 0, gaps = 0;
        long measuredSeconds = 0;
        List<TelemetryReading> inRange = new ArrayList<>();
        for (TelemetryReading r : list) {
            if (r.getCollectedAt().isAfter(start) && !r.getCollectedAt().isAfter(end)) inRange.add(r);
        }
        LocalDateTime cursor = previous == null ? null : previous.getCollectedAt();
        for (TelemetryReading current : inRange) {
            if (previous == null) {
                previous = current;
                cursor = current.getCollectedAt();
                continue;
            }
            double prevValue = kwh(previous);
            double currValue = kwh(current);
            long minutes = Duration.between(previous.getCollectedAt(), current.getCollectedAt()).toMinutes();
            long overlapSeconds = overlapSeconds(previous.getCollectedAt(), current.getCollectedAt(), start, end);
            if (minutes > expectedMinutes * 3L) {
                gaps++;
            } else {
                measuredSeconds += overlapSeconds;
            }
            if (currValue + 0.0001 < prevValue) {
                resets++;
                // 清零/换表：负增量不抵扣历史电量，新增量从新表首个读数起算。
            } else {
                energy += currValue - prevValue;
            }
            previous = current;
            cursor = current.getCollectedAt();
        }
        long totalSeconds = Math.max(1, Duration.between(start, end).getSeconds());
        double coverage = Math.min(100, measuredSeconds * 100.0 / totalSeconds);
        result.put("energyKwh", round2(energy));
        result.put("coveragePct", round2(coverage));
        result.put("baselineMissing", baselineMissing);
        result.put("boundaryAligned", boundaryAligned);
        result.put("completeSeries", list.size() >= 2 && !inRange.isEmpty());
        result.put("meterResets", resets);
        result.put("gaps", gaps);
        result.put("samples", list.size());
        return result;
    }

    private static Map<String, Object> powerResult(String key, List<TelemetryReading> raw,
                                                   LocalDateTime start, LocalDateTime end,
                                                   int expectedMinutes) {
        List<TelemetryReading> list = validBetween(raw, start, end);
        list.sort(Comparator.comparing(TelemetryReading::getCollectedAt));
        Map<String, Object> result = base(key, list, "POWER_INTEGRATION");
        double energy = 0;
        int gaps = 0;
        long measuredSeconds = 0;
        boolean baselineMissing = list.isEmpty() || list.get(0).getCollectedAt().isAfter(start.plusMinutes(expectedMinutes));
        for (int i = 1; i < list.size(); i++) {
            TelemetryReading a = list.get(i - 1), b = list.get(i);
            long seconds = Duration.between(a.getCollectedAt(), b.getCollectedAt()).getSeconds();
            if (seconds <= 0) continue;
            if (seconds > expectedMinutes * 3L * 60L) {
                gaps++;
                continue;
            }
            double kwA = kw(a), kwB = kw(b);
            energy += (kwA + kwB) / 2.0 * seconds / 3600.0;
            measuredSeconds += seconds;
        }
        long totalSeconds = Math.max(1, Duration.between(start, end).getSeconds());
        double coverage = Math.min(100, measuredSeconds * 100.0 / totalSeconds);
        result.put("energyKwh", round2(energy));
        result.put("coveragePct", round2(coverage));
        result.put("baselineMissing", baselineMissing);
        result.put("boundaryAligned", !baselineMissing && !list.isEmpty()
                && !list.get(0).getCollectedAt().isAfter(start.plusMinutes(expectedMinutes)));
        result.put("completeSeries", list.size() >= 2);
        result.put("meterResets", 0);
        result.put("gaps", gaps);
        result.put("samples", list.size());
        return result;
    }

    private static long overlapSeconds(LocalDateTime from, LocalDateTime to,
                                       LocalDateTime start, LocalDateTime end) {
        LocalDateTime a = from.isBefore(start) ? start : from;
        LocalDateTime b = to.isAfter(end) ? end : to;
        return Math.max(0, Duration.between(a, b).getSeconds());
    }

    private static Map<String, Object> base(String key, List<TelemetryReading> list, String method) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("point", key);
        m.put("method", method);
        m.put("source", list.isEmpty() ? null : list.get(list.size() - 1).getSource());
        return m;
    }

    private static List<TelemetryReading> validBetween(List<TelemetryReading> raw, LocalDateTime from, LocalDateTime to) {
        List<TelemetryReading> list = new ArrayList<>();
        for (TelemetryReading r : raw) {
            if (r.getCollectedAt() != null && !r.getCollectedAt().isBefore(from) && !r.getCollectedAt().isAfter(to)) {
                list.add(r);
            }
        }
        return list;
    }

    private static String pointKey(TelemetryReading r) {
        return r.getDeviceId() != null ? "DEV:" + r.getDeviceId()
                : "ROOM:" + (r.getRoomCode() == null ? "UNKNOWN" : r.getRoomCode());
    }

    private static double kwh(TelemetryReading r) {
        return "MWh".equalsIgnoreCase(r.getUnit()) ? r.getMetricValue() * 1000 : r.getMetricValue();
    }

    private static double kw(TelemetryReading r) {
        return "W".equalsIgnoreCase(r.getUnit()) ? r.getMetricValue() / 1000 : r.getMetricValue();
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}