package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.dto.ContactUpdateRequest;
import com.njit.powerinsight.dto.UserReviewRequest;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.AuthService;
import com.njit.powerinsight.service.UserAdminService;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 用户接口：个人中心、派单候选人、管理员账号审批与生命周期治理。
 *
 * <p>公开/普通接口只返回非敏感字段；手机号、邮箱、工号仅在本人或管理员视图出现。
 */
@RestController
@RequestMapping("/user")
public class UserController {

    private final AuthService authService;
    private final UserAdminService userAdminService;

    public UserController(AuthService authService, UserAdminService userAdminService) {
        this.authService = authService;
        this.userAdminService = userAdminService;
    }

    /** 个人中心：本人身份、组织、联系方式与最近登录信息。 */
    @GetMapping("/profile")
    public Result<Map<String, Object>> profile(HttpServletRequest request) {
        return Result.success(authService.profile(currentUser(request).getId()));
    }

    /** 本人可维护手机号与工作邮箱；姓名/工号/单位/岗位由管理员核定。 */
    @PutMapping("/profile")
    public Result<Void> updateProfile(@RequestBody ContactUpdateRequest body, HttpServletRequest request) {
        authService.updateContact(currentUser(request).getId(), body);
        return Result.success();
    }

    /** 按角色查询在用用户（role=REPAIRER 时为可派单的维修人员）。 */
    @GetMapping("/list")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String role) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getStatus, AuthService.STATUS_ACTIVE);
        if (StringUtils.hasText(role)) {
            wrapper.eq(User::getRole, role);
        }
        wrapper.orderByAsc(User::getRealName);
        List<Map<String, Object>> users = authService.list(wrapper).stream()
                .map(u -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", u.getId());
                    m.put("username", u.getUsername());
                    m.put("realName", u.getRealName());
                    m.put("role", u.getRole());
                    m.put("orgName", u.getOrgName());
                    m.put("department", u.getDepartment());
                    return m;
                })
                .collect(Collectors.toList());
        return Result.success(users);
    }

    // ---------------- 管理员账号治理 ----------------

    @GetMapping("/page")
    public Result<Map<String, Object>> page(@RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String role,
                                            @RequestParam(required = false) Integer pageNum,
                                            @RequestParam(required = false) Integer pageSize,
                                            HttpServletRequest request) {
        requireAdmin(request);
        return Result.success(userAdminService.pageUsers(keyword, status, role, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result<Map<String, Object>> detail(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return Result.success(userAdminService.detail(id));
    }

    @PostMapping("/{id}/approve")
    public Result<Void> approve(@PathVariable Long id, @RequestBody UserReviewRequest body,
                                HttpServletRequest request) {
        User admin = requireAdmin(request);
        userAdminService.approve(id, body, admin.getId());
        return Result.success();
    }

    @PostMapping("/{id}/reject")
    public Result<Void> reject(@PathVariable Long id, @RequestBody UserReviewRequest body,
                               HttpServletRequest request) {
        requireAdmin(request);
        userAdminService.reject(id, body);
        return Result.success();
    }

    @PostMapping("/{id}/disable")
    public Result<Void> disable(@PathVariable Long id, @RequestBody UserReviewRequest body,
                                HttpServletRequest request) {
        User admin = requireAdmin(request);
        userAdminService.disable(id, body, admin.getId());
        return Result.success();
    }

    @PostMapping("/{id}/enable")
    public Result<Void> enable(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        userAdminService.enable(id);
        return Result.success();
    }

    @PostMapping("/{id}/role")
    public Result<Void> changeRole(@PathVariable Long id, @RequestBody UserReviewRequest body,
                                   HttpServletRequest request) {
        User admin = requireAdmin(request);
        userAdminService.changeRole(id, body, admin.getId());
        return Result.success();
    }

    /** 生成一次性临时密码；仅本次响应可见，并立即撤销目标账号全部会话。 */
    @PostMapping("/{id}/reset-password")
    public Result<Map<String, Object>> resetPassword(@PathVariable Long id,
                                                     HttpServletRequest request) {
        User admin = requireAdmin(request);
        return Result.success(userAdminService.resetPassword(id, admin.getId()));
    }

    private User currentUser(HttpServletRequest request) {
        User user = AuthContext.get(request);
        if (user == null) throw new BusinessException(ResultCode.UNAUTHORIZED);
        return user;
    }

    private User requireAdmin(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return currentUser(request);
    }
}