package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.AuditLog;
import com.njit.powerinsight.service.AuditLogService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Map;

/** 审计日志只读接口：仅管理员可查询，不提供修改/删除入口。 */
@RestController
@RequestMapping("/audit")
public class AuditController {

    private final AuditLogService auditLogService;
    private final com.njit.powerinsight.service.AuditAnchorService auditAnchorService;

    public AuditController(AuditLogService auditLogService,
                           com.njit.powerinsight.service.AuditAnchorService auditAnchorService) {
        this.auditLogService = auditLogService;
        this.auditAnchorService = auditAnchorService;
    }

    @GetMapping("/logs")
    public Result<Page<AuditLog>> logs(@RequestParam(required = false) String eventType,
                                       @RequestParam(required = false) String username,
                                       @RequestParam(required = false) String path,
                                       @RequestParam(required = false) Long userId,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
                                       @RequestParam(defaultValue = "1") long pageNum,
                                       @RequestParam(defaultValue = "20") long pageSize,
                                       HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(auditLogService.pageLogs(eventType, username, path, userId,
                dateFrom, dateTo, pageNum, pageSize));
    }

    @GetMapping("/summary")
    public Result<Map<String, Object>> summary(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(auditLogService.summary());
    }

    /** 校验审计哈希链；返回首个断链记录 ID。 */
    @GetMapping("/verify")
    public Result<Map<String, Object>> verify(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(auditLogService.verifyChain());
    }

    /** 手动生成一次审计链外锚（仍需独立卷/WORM/SIEM 才具备外部不可抵赖性）。 */
    @org.springframework.web.bind.annotation.PostMapping("/anchor")
    public Result<Map<String, Object>> anchor(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(auditAnchorService.anchorNow());
    }
}