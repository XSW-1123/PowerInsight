package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.service.DashboardService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 运维数据可视化看板接口（对应功能模块 4）。
 */
@RestController
@RequestMapping("/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** 看板总览指标。 */
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.success(dashboardService.overview());
    }

    /** 缺陷趋势（近 N 天，默认 7 天，限制 1~90 天）。 */
    @GetMapping("/defect-trend")
    public Result<List<Map<String, Object>>> defectTrend(@RequestParam(defaultValue = "7") int days) {
        int range = Math.min(Math.max(days, 1), 90);
        return Result.success(dashboardService.defectTrend(range));
    }

    /** 健康检查。 */
    @GetMapping("/health")
    public Result<String> health() {
        return Result.success("OK");
    }

    /** 试点运行统计：AI 与人工作业量对照（支撑《试点运行报告》与对比实验）。 */
    @GetMapping("/trial")
    public Result<Map<String, Object>> trial() {
        return Result.success(dashboardService.trialReport());
    }

    /** 设备健康画像与预测性维护：劣化趋势 / 风险分级 / 剩余安全窗口 / 维护建议。 */
    @GetMapping("/health-portrait")
    public Result<Map<String, Object>> healthPortrait() {
        return Result.success(dashboardService.healthPortrait());
    }

    /** 设备状态评价：正常/注意/异常/严重四级分布与下次评价日期（对齐行业规程）。 */
    @GetMapping("/state-evaluation")
    public Result<Map<String, Object>> stateEvaluation() {
        return Result.success(dashboardService.stateEvaluation());
    }

    /** 月度运行分析报告：巡视/缺陷/SLA/工单/两票/状态评价聚合 + 下月建议。 */
    @GetMapping("/monthly-report")
    public Result<Map<String, Object>> monthlyReport(@RequestParam(required = false) String month) {
        return Result.success(dashboardService.monthlyReport(month));
    }
}