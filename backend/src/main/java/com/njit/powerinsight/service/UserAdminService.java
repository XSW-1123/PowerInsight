package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.dto.UserReviewRequest;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.AuthTokenMapper;
import com.njit.powerinsight.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 账号全生命周期治理：申请 → 管理员核验审批 → 在岗 → 调整岗位/停用/恢复。
 *
 * <p>关键约束：管理员不能停用自己的账号、不能把最后一个在用管理员降级；
 * 停用或调整角色立即撤销该用户全部令牌，权限变更不等待令牌 TTL。
 */
@Service
public class UserAdminService extends ServiceImpl<UserMapper, User> {

    private static final List<String> ROLES = Arrays.asList("ADMIN", "INSPECTOR", "REPAIRER");
    private static final int MAX_PAGE_SIZE = 100;

    private final AuthTokenMapper authTokenMapper;

    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder =
            new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();
    private final SecureRandom secureRandom = new SecureRandom();
    private static final char[] TEMP_PASSWORD_CHARS =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%".toCharArray();

    public UserAdminService(AuthTokenMapper authTokenMapper) {
        this.authTokenMapper = authTokenMapper;
    }

    /** 管理员分页检索；支持姓名/账号/工号/单位模糊搜索与状态、角色筛选。 */
    public Map<String, Object> pageUsers(String keyword, String status, String role,
                                         Integer pageNum, Integer pageSize) {
        int current = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, MAX_PAGE_SIZE);
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            wrapper.and(w -> w.like(User::getUsername, k)
                    .or().like(User::getRealName, k)
                    .or().like(User::getEmployeeNo, k)
                    .or().like(User::getOrgName, k));
        }
        if (StringUtils.hasText(status)) wrapper.eq(User::getStatus, status.trim());
        if (StringUtils.hasText(role)) wrapper.eq(User::getRole, role.trim());
        // 待审批永远排在最前：这是管理员每天进入系统后的第一项处置待办。
        wrapper.last("ORDER BY FIELD(status, 'PENDING', 'REJECTED', 'ACTIVE', 'DISABLED'), create_time DESC");

        Page<User> result = this.page(new Page<>(current, size), wrapper);
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("total", result.getTotal());
        page.put("pages", result.getPages());
        page.put("pageNum", result.getCurrent());
        page.put("pageSize", result.getSize());
        page.put("records", result.getRecords().stream().map(this::adminView).collect(Collectors.toList()));
        return page;
    }

    public Map<String, Object> detail(Long id) {
        return adminView(requireUser(id));
    }

    /** 审批通过：核定岗位与单位，账号转为 ACTIVE。 */
    @Transactional(rollbackFor = Exception.class)
    public void approve(Long id, UserReviewRequest request, Long adminId) {
        User user = requireUser(id);
        if (!AuthService.STATUS_PENDING.equals(user.getStatus())
                && !AuthService.STATUS_REJECTED.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有待审批或已驳回的申请可以审批");
        }
        if (request == null) throw new BusinessException(ResultCode.PARAM_ERROR, "审批信息不能为空");
        String role = requireRole(request.getRole());
        String orgName = trim(request.getOrgName());
        String department = trim(request.getDepartment());
        if (orgName.length() < 2 || orgName.length() > 128) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请核定所属单位/集体（2-128 字）");
        }
        if (department.length() > 64) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "部门/班组不超过 64 字");
        }
        user.setRole(role);
        user.setOrgName(orgName);
        user.setDepartment(department);
        user.setStatus(AuthService.STATUS_ACTIVE);
        user.setStatusReason(null);
        user.setApprovedBy(adminId);
        user.setApprovedAt(LocalDateTime.now().withNano(0));
        this.updateById(user);
    }

    @Transactional(rollbackFor = Exception.class)
    public void reject(Long id, UserReviewRequest request) {
        User user = requireUser(id);
        if (!AuthService.STATUS_PENDING.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有待审批申请可以驳回");
        }
        String reason = requireReason(request);
        user.setStatus(AuthService.STATUS_REJECTED);
        user.setStatusReason(reason);
        this.updateById(user);
        authTokenMapper.revokeAllForUser(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void disable(Long id, UserReviewRequest request, Long adminId) {
        User user = requireUser(id);
        if (id.equals(adminId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "不能停用当前登录的管理员账号");
        }
        if (!AuthService.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有正常在用账号可以停用");
        }
        if ("ADMIN".equals(user.getRole())) ensureNotLastAdmin(id);
        String reason = requireReason(request);
        user.setStatus(AuthService.STATUS_DISABLED);
        user.setStatusReason(reason);
        this.updateById(user);
        // 停用后立即撤销现有会话，避免旧令牌继续操作。
        authTokenMapper.revokeAllForUser(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void enable(Long id) {
        User user = requireUser(id);
        if (!AuthService.STATUS_DISABLED.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有已停用账号可以恢复");
        }
        user.setStatus(AuthService.STATUS_ACTIVE);
        user.setStatusReason(null);
        this.updateById(user);
    }

    /** 在岗岗位调整；立即撤销旧令牌，让新权限在下次登录时生效。 */
    @Transactional(rollbackFor = Exception.class)
    public void changeRole(Long id, UserReviewRequest request, Long adminId) {
        User user = requireUser(id);
        if (id.equals(adminId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "不能调整当前登录管理员的岗位");
        }
        if (!AuthService.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有正常在用账号可以调整岗位");
        }
        if ("ADMIN".equals(user.getRole())) ensureNotLastAdmin(id);
        user.setRole(requireRole(request == null ? null : request.getRole()));
        this.updateById(user);
        authTokenMapper.revokeAllForUser(id);
    }

    /**
     * 管理员重置遗忘密码：生成一次性强临时密码，仅在本次响应中返回一次。
     * 重置后立即撤销该用户全部会话，临时密码需由管理员线下交付并提醒本人改密。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> resetPassword(Long id, Long adminId) {
        User user = requireUser(id);
        if (id.equals(adminId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请通过账号安全修改自己的密码");
        }
        if (!AuthService.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "只有正常在用账号可以重置密码");
        }
        String temporaryPassword = generateTemporaryPassword();
        user.setPassword(encoder.encode(temporaryPassword));
        user.setPasswordChangedAt(LocalDateTime.now().withNano(0));
        user.setMustChangePassword(true);
        this.updateById(user);
        authTokenMapper.revokeAllForUser(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("temporaryPassword", temporaryPassword);
        result.put("message", "临时密码仅显示一次，请线下交付本人并在个人中心立即修改");
        return result;
    }

    private String generateTemporaryPassword() {
        StringBuilder builder = new StringBuilder("Pw#");
        for (int i = 0; i < 13; i++) {
            builder.append(TEMP_PASSWORD_CHARS[secureRandom.nextInt(TEMP_PASSWORD_CHARS.length)]);
        }
        return builder.toString();
    }

    private void ensureNotLastAdmin(Long excludingId) {
        long remaining = this.count(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "ADMIN")
                .eq(User::getStatus, AuthService.STATUS_ACTIVE)
                .ne(User::getId, excludingId));
        if (remaining < 1) {
            throw new BusinessException(ResultCode.CONFLICT, "系统必须至少保留一名在用管理员");
        }
    }

    private String requireRole(String role) {
        String value = trim(role).toUpperCase();
        if (!ROLES.contains(value)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "岗位只能是 ADMIN / INSPECTOR / REPAIRER");
        }
        return value;
    }

    private String requireReason(UserReviewRequest request) {
        String reason = trim(request == null ? null : request.getReason());
        if (reason.length() < 2 || reason.length() > 255) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写 2-255 字的原因，便于本人知晓和审计追溯");
        }
        return reason;
    }

    private User requireUser(Long id) {
        User user = this.getById(id);
        if (user == null) throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        return user;
    }

    /** 管理员视图包含核验所需字段；仅 ADMIN 接口可访问，绝不返回密码与 MFA 密钥。 */
    private Map<String, Object> adminView(User user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.getId());
        m.put("username", user.getUsername());
        m.put("realName", user.getRealName());
        m.put("role", user.getRole());
        m.put("status", user.getStatus());
        m.put("orgName", user.getOrgName());
        m.put("department", user.getDepartment());
        m.put("employeeNo", user.getEmployeeNo());
        m.put("phone", user.getPhone());
        m.put("email", user.getEmail());
        m.put("requestedRole", user.getRequestedRole());
        m.put("statusReason", user.getStatusReason());
        m.put("approvedBy", user.getApprovedBy());
        m.put("approvedAt", user.getApprovedAt());
        m.put("lastLoginAt", user.getLastLoginAt());
        m.put("lastLoginIp", user.getLastLoginIp());
        m.put("createTime", user.getCreateTime());
        m.put("mfaEnabled", Boolean.TRUE.equals(user.getMfaEnabled()));
        return m;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}