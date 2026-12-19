package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.dto.ContactUpdateRequest;
import com.njit.powerinsight.dto.RegisterRequest;
import com.njit.powerinsight.entity.AuthToken;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.AuthTokenMapper;
import com.njit.powerinsight.mapper.UserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** BCrypt 密码校验 + 数据库持久令牌 + TOTP MFA + 改密撤销旧会话。 */
@Service
public class AuthService extends ServiceImpl<UserMapper, User> {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_DISABLED = "DISABLED";

    private static final long TOKEN_TTL_HOURS = 8;
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9._-]{3,31}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    /**
     * 常见弱口令与项目上下文词。NIST SP 800-63B 建议以长度 + 泄露字典比对替代
     * 复杂的“大小写数字符号组合”规则，并持续扩展该字典。
     */
    private static final List<String> BLOCKED_PASSWORD_FRAGMENTS = Arrays.asList(
            "password", "passw0rd", "123456", "qwerty", "admin", "letmein",
            "welcome", "abc123", "iloveyou", "111111", "000000", "powerinsight", "zhixun");
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final SecureRandom secureRandom = new SecureRandom();
    private final AuthTokenMapper authTokenMapper;
    private final TotpService totpService;

    public AuthService(AuthTokenMapper authTokenMapper, TotpService totpService) {
        this.authTokenMapper = authTokenMapper;
        this.totpService = totpService;
    }

    @lombok.Data
    public static class LoginResult {
        private final String token;
        private final Long userId;
        private final String username;
        private final String realName;
        private final String role;
        /** 管理员重置后的临时密码必须先改密 */
        private final boolean mustChangePassword;

        public LoginResult(String token, Long userId, String username, String realName, String role,
                           boolean mustChangePassword) {
            this.token = token;
            this.userId = userId;
            this.username = username;
            this.realName = realName;
            this.role = role;
            this.mustChangePassword = mustChangePassword;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public LoginResult login(String username, String password, String otpCode) {
        return login(username, password, otpCode, null);
    }

    /**
     * 登录只允许 ACTIVE 账号；待审批/已驳回/已停用均在密码校验通过后才提示状态，
     * 避免匿名请求借状态提示枚举账号。
     */
    @Transactional(rollbackFor = Exception.class)
    public LoginResult login(String username, String password, String otpCode, String loginIp) {
        User user = this.getOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username), false);
        if (user == null || !encoder.matches(password == null ? "" : password, user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户名或密码错误");
        }
        String status = StringUtils.hasText(user.getStatus()) ? user.getStatus() : STATUS_ACTIVE;
        if (STATUS_PENDING.equals(status)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "账号正在等待管理员实名审批，审批通过后方可登录");
        }
        if (STATUS_REJECTED.equals(status)) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    StringUtils.hasText(user.getStatusReason()) ? "注册申请未通过：" + user.getStatusReason() : "注册申请未通过，请联系管理员");
        }
        if (STATUS_DISABLED.equals(status)) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    StringUtils.hasText(user.getStatusReason()) ? "账号已停用：" + user.getStatusReason() : "账号已停用，请联系管理员");
        }
        if (!STATUS_ACTIVE.equals(status)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "账号状态异常，请联系管理员");
        }
        if (Boolean.TRUE.equals(user.getMfaEnabled())) {
            if (otpCode == null || otpCode.isBlank()) {
                throw new BusinessException(ResultCode.MFA_REQUIRED, "该账号已启用两步验证，请输入动态验证码");
            }
            long step = totpService.verify(user.getMfaSecret(), otpCode);
            if (step < 0) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "动态验证码错误");
            }
            if (user.getLastTotpStep() != null && step <= user.getLastTotpStep()) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "动态验证码已使用，请等待下一组");
            }
            user.setLastTotpStep(step);
        }
        user.setLastLoginAt(LocalDateTime.now().withNano(0));
        user.setLastLoginIp(loginIp);
        this.updateById(user);
        return issueToken(user);
    }

    /**
     * 实名注册：只创建待审批账号，不签发令牌、不分配任何业务权限。
     * 管理员核验单位/工号后审批，才能进入生产权限体系。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> register(RegisterRequest request) {
        if (request == null) throw new BusinessException(ResultCode.PARAM_ERROR, "注册信息不能为空");
        String username = trim(request.getUsername());
        String realName = trim(request.getRealName());
        String phone = trim(request.getPhone());
        String email = trim(request.getEmail());
        String orgName = trim(request.getOrgName());
        String department = trim(request.getDepartment());
        String employeeNo = trim(request.getEmployeeNo());
        String requestedRole = trim(request.getRequestedRole());

        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户名需以字母开头，4-32 位，仅含字母、数字、点、下划线或短横线");
        }
        if (realName.length() < 2 || realName.length() > 64) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请输入真实姓名（2-64 字）");
        }
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请输入有效的 11 位手机号");
        }
        if (StringUtils.hasText(email) && !EMAIL_PATTERN.matcher(email).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "工作邮箱格式不正确");
        }
        if (orgName.length() < 2 || orgName.length() > 128) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写所属电网单位/集体（2-128 字）");
        }
        if (employeeNo.length() < 2 || employeeNo.length() > 64) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写工号/员工编号，供管理员实名核验");
        }
        if (!"INSPECTOR".equals(requestedRole) && !"REPAIRER".equals(requestedRole)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "申请岗位仅支持巡检员或维修员");
        }
        if (request.getPassword() == null || !request.getPassword().equals(request.getConfirmPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "两次输入的密码不一致");
        }
        validateNewPassword(request.getPassword(), username, realName, orgName);

        if (this.count(new LambdaQueryWrapper<User>().eq(User::getUsername, username)) > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "用户名已被使用，请更换");
        }
        if (this.count(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)) > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "该手机号已注册，请联系管理员");
        }

        User user = new User();
        user.setUsername(username);
        user.setPassword(encoder.encode(request.getPassword()));
        user.setRealName(realName);
        user.setRole("INSPECTOR");
        user.setStatus(STATUS_PENDING);
        user.setOrgName(orgName);
        user.setDepartment(department);
        user.setEmployeeNo(employeeNo);
        user.setPhone(phone);
        user.setEmail(StringUtils.hasText(email) ? email : null);
        user.setRequestedRole(requestedRole);
        user.setMfaEnabled(false);
        user.setCreateTime(LocalDateTime.now().withNano(0));
        this.save(user);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", user.getId());
        result.put("username", user.getUsername());
        result.put("status", STATUS_PENDING);
        result.put("message", "注册申请已提交，管理员核验单位和工号后即可登录");
        return result;
    }

    /** 个人中心视图；手机号/邮箱仅返回给本人，角色与单位不可自助篡改。 */
    public Map<String, Object> profile(Long userId) {
        User user = requireUser(userId);
        Map<String, Object> result = baseProfile(user);
        result.put("phone", user.getPhone());
        result.put("email", user.getEmail());
        result.put("employeeNo", user.getEmployeeNo());
        result.put("requestedRole", user.getRequestedRole());
        result.put("lastLoginAt", user.getLastLoginAt());
        result.put("lastLoginIp", user.getLastLoginIp());
        result.put("createTime", user.getCreateTime());
        result.put("approvedAt", user.getApprovedAt());
        result.put("mfaEnabled", Boolean.TRUE.equals(user.getMfaEnabled()));
        result.put("passwordChangedAt", user.getPasswordChangedAt());
        result.put("mustChangePassword", Boolean.TRUE.equals(user.getMustChangePassword()));
        return result;
    }

    /** 仅允许本人维护手机号与工作邮箱；实名与组织信息变更走管理员审批。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateContact(Long userId, ContactUpdateRequest request) {
        User user = requireUser(userId);
        if (request == null) throw new BusinessException(ResultCode.PARAM_ERROR, "资料不能为空");
        String phone = trim(request.getPhone());
        String email = trim(request.getEmail());
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请输入有效的 11 位手机号");
        }
        if (StringUtils.hasText(email) && !EMAIL_PATTERN.matcher(email).matches()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "工作邮箱格式不正确");
        }
        if (this.count(new LambdaQueryWrapper<User>()
                .eq(User::getPhone, phone).ne(User::getId, userId)) > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "该手机号已被其他账号使用");
        }
        user.setPhone(phone);
        user.setEmail(StringUtils.hasText(email) ? email : null);
        this.updateById(user);
    }

    /** 供登录后 /auth/me 返回的身份摘要（不含手机号等敏感字段）。 */
    public Map<String, Object> sessionProfile(User user) {
        Map<String, Object> result = baseProfile(user);
        result.put("orgName", user.getOrgName());
        result.put("department", user.getDepartment());
        result.put("status", user.getStatus());
        return result;
    }

    private Map<String, Object> baseProfile(User user) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", user.getId());
        result.put("username", user.getUsername());
        result.put("realName", user.getRealName());
        result.put("role", user.getRole());
        result.put("status", user.getStatus());
        result.put("orgName", user.getOrgName());
        result.put("department", user.getDepartment());
        result.put("statusReason", user.getStatusReason());
        return result;
    }

    public Map<String, Object> mfaStatus(Long userId) {
        User user = this.getById(userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", user != null && Boolean.TRUE.equals(user.getMfaEnabled()));
        result.put("setupPending", user != null && user.getMfaSecret() != null && !Boolean.TRUE.equals(user.getMfaEnabled()));
        result.put("passwordChangedAt", user == null ? null : user.getPasswordChangedAt());
        return result;
    }

    /** 生成 TOTP 密钥但不启用；用户需用下一组动态码确认后才真正开启。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> setupMfa(Long userId, String password) {
        User user = requireUser(userId);
        verifyPassword(user, password);
        String secret = totpService.generateSecret();
        user.setMfaSecret(secret);
        user.setMfaEnabled(false);
        user.setLastTotpStep(null);
        this.updateById(user);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("secret", secret);
        result.put("otpauthUri", totpService.otpauthUri("PowerInsight", user.getUsername(), secret));
        result.put("instructions", "将 secret 或 otpauthUri 添加到支持 TOTP 的验证器，再输入当前 6 位码完成启用");
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void enableMfa(Long userId, String code) {
        User user = requireUser(userId);
        if (user.getMfaSecret() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "请先发起两步验证初始化");
        }
        long step = totpService.verify(user.getMfaSecret(), code);
        if (step < 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "动态验证码错误，未启用");
        }
        user.setMfaEnabled(true);
        user.setLastTotpStep(step);
        this.updateById(user);
    }

    @Transactional(rollbackFor = Exception.class)
    public void disableMfa(Long userId, String password, String code) {
        User user = requireUser(userId);
        verifyPassword(user, password);
        if (Boolean.TRUE.equals(user.getMfaEnabled()) && totpService.verify(user.getMfaSecret(), code) < 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "动态验证码错误，未关闭");
        }
        user.setMfaEnabled(false);
        user.setMfaSecret(null);
        user.setLastTotpStep(null);
        this.updateById(user);
        authTokenMapper.revokeAllForUser(userId);
    }

    /** 改密后撤销该用户全部旧令牌；前端必须重新登录。 */
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User user = requireUser(userId);
        verifyPassword(user, oldPassword);
        validateNewPassword(newPassword, user.getUsername(), user.getRealName(), user.getOrgName());
        if (encoder.matches(newPassword, user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "新密码不能与旧密码相同");
        }
        user.setPassword(encoder.encode(newPassword));
        user.setPasswordChangedAt(LocalDateTime.now().withNano(0));
        user.setMustChangePassword(false);
        this.updateById(user);
        authTokenMapper.revokeAllForUser(userId);
    }

    /**
     * 口令策略：至少 12 个字符、不超过 BCrypt 72 字节有效长度，并与常见弱口令、
     * 用户名/姓名/单位等上下文词比对。不再强制“大小写+数字+符号”组合，
     * 避免用户产生可预测的变形口令（NIST SP 800-63B 5.1.1）。
     */
    static void validateNewPassword(String password) {
        validateNewPassword(password, new String[0]);
    }

    static void validateNewPassword(String password, String... contextWords) {
        if (password == null || password.length() < 12) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "密码至少 12 个字符");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "密码过长（UTF-8 编码不得超过 72 字节）");
        }
        String lower = password.toLowerCase();
        for (String blocked : BLOCKED_PASSWORD_FRAGMENTS) {
            if (lower.contains(blocked)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "密码包含常见弱口令片段，请更换");
            }
        }
        if (contextWords != null) {
            for (String word : contextWords) {
                if (StringUtils.hasText(word) && word.trim().length() >= 3
                        && lower.contains(word.trim().toLowerCase())) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "密码不能包含用户名、姓名或单位名称");
                }
            }
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private User requireUser(Long userId) {
        User user = this.getById(userId);
        if (user == null) throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        return user;
    }

    private void verifyPassword(User user, String password) {
        if (!encoder.matches(password == null ? "" : password, user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "当前密码错误");
        }
    }

    private LoginResult issueToken(User user) {
        byte[] random = new byte[32];
        secureRandom.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        LocalDateTime now = LocalDateTime.now();
        AuthToken record = new AuthToken();
        record.setTokenHash(hash(token));
        record.setUserId(user.getId());
        record.setIssuedAt(now);
        record.setExpiresAt(now.plusHours(TOKEN_TTL_HOURS));
        record.setRevoked(false);
        authTokenMapper.insert(record);
        return new LoginResult(token, user.getId(), user.getUsername(), user.getRealName(), user.getRole(),
                Boolean.TRUE.equals(user.getMustChangePassword()));
    }

    public User currentUser(String token) {
        if (token == null || token.isBlank()) return null;
        AuthToken record = authTokenMapper.selectOne(new LambdaQueryWrapper<AuthToken>()
                .eq(AuthToken::getTokenHash, hash(token)).last("LIMIT 1"));
        if (record == null || Boolean.TRUE.equals(record.getRevoked())
                || record.getExpiresAt() == null || record.getExpiresAt().isBefore(LocalDateTime.now())) {
            return null;
        }
        User user = this.getById(record.getUserId());
        // 账号被停用后旧令牌立即失效，不能等到 8 小时 TTL 自然过期。
        if (user == null || (StringUtils.hasText(user.getStatus()) && !STATUS_ACTIVE.equals(user.getStatus()))) {
            return null;
        }
        return user;
    }

    public void logout(String token) {
        if (token == null || token.isBlank()) return;
        AuthToken record = authTokenMapper.selectOne(new LambdaQueryWrapper<AuthToken>()
                .eq(AuthToken::getTokenHash, hash(token)).last("LIMIT 1"));
        if (record != null) {
            record.setRevoked(true);
            authTokenMapper.updateById(record);
        }
    }

    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("令牌哈希失败", ex);
        }
    }
}