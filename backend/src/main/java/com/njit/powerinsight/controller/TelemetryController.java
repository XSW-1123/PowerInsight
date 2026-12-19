package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.TelemetryReading;
import com.njit.powerinsight.service.TelemetryService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

/** 真实遥测接入：网关直采、CSV 导入、质量与在线状态。 */
@RestController
@RequestMapping("/telemetry")
public class TelemetryController {
    private final TelemetryService telemetryService;

    public TelemetryController(TelemetryService telemetryService) {
        this.telemetryService = telemetryService;
    }

    /** 边缘网关批量上报；JSON 字段与 TelemetryReading 一致。 */
    @PostMapping("/ingest")
    public Result<Map<String, Object>> ingest(@RequestBody List<TelemetryReading> readings,
                                               @RequestParam String sourceRef,
                                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "AGENT");
        return Result.success(telemetryService.ingest(readings, "FIELD", sourceRef));
    }

    /** 经现场人员确认的 CSV 历史遥测导入；来源始终标记 IMPORT。 */
    @PostMapping("/import")
    public Result<Map<String, Object>> importCsv(@RequestParam("file") MultipartFile file,
                                                  @RequestParam String sourceRef,
                                                  HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        return Result.success(telemetryService.importCsv(file, sourceRef));
    }

    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.success(telemetryService.status());
    }

    @GetMapping("/page")
    public Result<Page<TelemetryReading>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                @RequestParam(defaultValue = "20") long pageSize) {
        return Result.success(telemetryService.page(new Page<>(pageNum, Math.min(pageSize, 100)),
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TelemetryReading>()
                        .orderByDesc(TelemetryReading::getCollectedAt)));
    }
}
