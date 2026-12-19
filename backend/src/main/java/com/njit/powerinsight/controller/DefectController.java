package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.service.DefectService;
import org.springframework.web.bind.annotation.*;

/**
 * 缺陷接口（对应功能模块 2 的结果落库）。
 */
@RestController
@RequestMapping("/defect")
public class DefectController {

    private final DefectService defectService;

    public DefectController(DefectService defectService) {
        this.defectService = defectService;
    }

    @GetMapping("/page")
    public Result<Page<Defect>> page(@RequestParam(required = false) String defectLevel,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) Long deviceId,
                                     @RequestParam(defaultValue = "1") long pageNum,
                                     @RequestParam(defaultValue = "10") long pageSize) {
        return Result.success(defectService.pageDefects(defectLevel, status, deviceId, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result<Defect> detail(@PathVariable Long id) {
        Defect defect = defectService.getById(id);
        if (defect == null) {
            throw new com.njit.powerinsight.common.BusinessException(
                    com.njit.powerinsight.common.ResultCode.NOT_FOUND, "缺陷不存在：" + id);
        }
        return Result.success(defect);
    }

    /** AI（或人工）上报缺陷。 */
    @PostMapping("/report")
    public Result<Defect> report(@RequestBody Defect defect) {
        return Result.success(defectService.createFromAi(defect));
    }

    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(@PathVariable Long id, @RequestParam String status,
                                     javax.servlet.http.HttpServletRequest request) {
        if ("CLOSED".equals(status)) {
            com.njit.powerinsight.config.AuthContext.requireRole(request, "ADMIN");
        } else {
            com.njit.powerinsight.config.AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        }
        defectService.transitStatus(id, status);
        return Result.success();
    }

    /** 相似历史缺陷与处置经验（辅助消缺决策，缩短处置时间）。 */
    @GetMapping("/{id}/similar")
    public Result<java.util.List<java.util.Map<String, Object>>> similar(
            @PathVariable Long id, @RequestParam(defaultValue = "5") int limit) {
        return Result.success(defectService.similarDefects(id, Math.min(Math.max(limit, 1), 10)));
    }
}