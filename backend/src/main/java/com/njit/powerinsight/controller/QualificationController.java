package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.Qualification;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.QualificationService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/** 人员电工作业与两票资质管理。 */
@RestController
@RequestMapping("/qualification")
public class QualificationController {
    private final QualificationService qualificationService;

    public QualificationController(QualificationService qualificationService) {
        this.qualificationService = qualificationService;
    }

    @GetMapping("/my")
    public Result<List<Qualification>> my(HttpServletRequest request) {
        User user = AuthContext.get(request);
        return Result.success(qualificationService.list(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Qualification>()
                .eq(Qualification::getUserId, user.getId()).orderByDesc(Qualification::getValidUntil)));
    }

    @GetMapping("/page")
    public Result<List<Qualification>> page(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(qualificationService.list());
    }

    @GetMapping("/expiring")
    public Result<List<Qualification>> expiring(@RequestParam(defaultValue = "60") int days,
                                                 HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        return Result.success(qualificationService.expiring(days));
    }

    @PostMapping
    public Result<Qualification> create(@RequestBody Qualification qualification, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(qualificationService.create(qualification));
    }

    /** 管理员已在应急管理部平台或单位批准名单中完成线下核验后登记。 */
    @PostMapping("/{id}/verify")
    public Result<Void> verify(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        qualificationService.verify(id);
        return Result.success();
    }

    @PostMapping("/{id}/revoke")
    public Result<Void> revoke(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        qualificationService.revoke(id);
        return Result.success();
    }
}
