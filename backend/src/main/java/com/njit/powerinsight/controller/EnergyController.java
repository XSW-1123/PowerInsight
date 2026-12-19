package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.service.EnergyHistoryService;
import com.njit.powerinsight.service.EnergyService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 能耗与双碳分析：负荷曲线、能耗碳排总览、主动预警、真实历史电量。
 */
@RestController
@RequestMapping("/energy")
public class EnergyController {

    private final EnergyService energyService;
    private final EnergyHistoryService energyHistoryService;

    public EnergyController(EnergyService energyService, EnergyHistoryService energyHistoryService) {
        this.energyService = energyService;
        this.energyHistoryService = energyHistoryService;
    }

    /** 能耗总览：今日/本月电量、峰平谷、碳排与节能建议。 */
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.success(energyService.overview());
    }

    /** 全站 24h 负荷曲线（按配电房分线）。 */
    @GetMapping("/load-curve")
    public Result<Map<String, Object>> loadCurve() {
        return Result.success(energyService.loadCurve());
    }

    /** 单设备 24h 负荷与温度曲线。 */
    @GetMapping("/device/{id}/curve")
    public Result<Map<String, Object>> deviceCurve(@PathVariable("id") long id) {
        return Result.success(energyService.deviceCurve(id));
    }

    /** 主动预警列表（规则引擎实时计算）。 */
    @GetMapping("/alerts")
    public Result<List<Map<String, Object>>> alerts() {
        return Result.success(energyService.activeAlerts());
    }

    /**
     * 真实历史电量：仅从 FIELD/IMPORT 遥测算，优先电表累计值，功率积分仅作降级。
     * 返回覆盖率、基线缺失、断点、表计清零与是否可用于结算，不做任何模型补值。
     */
    @GetMapping("/history")
    public Result<Map<String, Object>> history(
            @RequestParam(required = false) Long deviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime end) {
        return Result.success(energyHistoryService.history(deviceId, start, end));
    }
}
