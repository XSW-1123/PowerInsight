package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.ComplianceRequirement;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.ComplianceRequirementService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.List;
import java.util.Map;

/**
 * 合规需求登记：读取对所有登录用户开放，新增仅管理员。
 * 不提供把公开法规自动“升级”为真实用户需求的接口。
 */
@RestController
@RequestMapping("/compliance")
public class ComplianceController {

    private final ComplianceRequirementService service;

    public ComplianceController(ComplianceRequirementService service) {
        this.service = service;
    }

    @GetMapping("/requirements")
    public Result<List<ComplianceRequirement>> list(@RequestParam(required = false) String sourceType) {
        return Result.success(service.listAll(sourceType));
    }

    @GetMapping("/summary")
    public Result<Map<String, Object>> summary() {
        return Result.success(service.summary());
    }

    @PostMapping("/requirements")
    public Result<ComplianceRequirement> create(@RequestBody @Valid ComplianceRequirement req,
                                                HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        User user = AuthContext.get(request);
        return Result.success(service.create(req, user));
    }
}