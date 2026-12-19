package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.TelemetryReading;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 从真实遥测表计算任意区间历史电量。 */
@Service
public class EnergyHistoryService {

    private static final double GRID_FACTOR = 0.5566;
    private final TelemetryService telemetryService;

    public EnergyHistoryService(TelemetryService telemetryService) {
        this.telemetryService = telemetryService;
    }

    public Map<String, Object> history(Long deviceId, LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "起止时间不能为空");
        }
        if (!start.isBefore(end)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "开始时间必须早于结束时间");
        }
        if (Duration.between(start, end).toDays() > 366) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "单次查询区间不能超过 366 天");
        }
        LocalDateTime queryFrom = start.minusDays(2);
        LambdaQueryWrapper<TelemetryReading> q = new LambdaQueryWrapper<TelemetryReading>()
                .in(TelemetryReading::getMetric, Arrays.asList("ENERGY", "ACTIVE_POWER"))
                .in(TelemetryReading::getSource, Arrays.asList("FIELD", "IMPORT"))
                .eq(TelemetryReading::getQuality, "GOOD")
                .ge(TelemetryReading::getCollectedAt, queryFrom)
                .le(TelemetryReading::getCollectedAt, end);
        if (deviceId != null) q.eq(TelemetryReading::getDeviceId, deviceId);
        List<TelemetryReading> readings = telemetryService.list(q);
        Map<String, Object> result = EnergyHistoryCalculator.calculate(readings, start, end, 60, 15);
        result.put("deviceId", deviceId);
        result.put("carbonKg", Math.round(((Number) result.get("energyKwh")).doubleValue() * GRID_FACTOR * 100.0) / 100.0);
        result.put("gridFactor", GRID_FACTOR);
        Map<String, Long> sources = new HashMap<>();
        for (TelemetryReading r : readings) sources.merge(r.getSource(), 1L, Long::sum);
        result.put("sourceCounts", sources);
        result.put("dataSource", sources.isEmpty() ? "NO_REAL_DATA" : String.join("+", sources.keySet()));
        return result;
    }
}