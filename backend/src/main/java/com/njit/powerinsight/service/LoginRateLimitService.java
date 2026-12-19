package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.LoginAttempt;
import com.njit.powerinsight.mapper.LoginAttemptMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * 登录限流：账号维度 5 次/15 分钟锁定 15 分钟，IP 维度 20 次/15 分钟锁定 30 分钟。
 *
 * <p>使用数据库行锁保证单实例和多实例并发下计数不丢；账号键为 SHA-256，
 * 避免把用户输入的账号明文写入安全表。代理头默认不信任，需显式配置。
 */
@Service
public class LoginRateLimitService {

    private static final int WINDOW_MINUTES = 15;
    private static final int ACCOUNT_MAX_FAILURES = 5;
    private static final int ACCOUNT_BLOCK_MINUTES = 15;
    private static final int IP_MAX_FAILURES = 20;
    private static final int IP_BLOCK_MINUTES = 30;

    private final LoginAttemptMapper mapper;

    public LoginRateLimitService(LoginAttemptMapper mapper) {
        this.mapper = mapper;
    }

    public void checkAllowed(String ip, String username) {
        LocalDateTime now = LocalDateTime.now();
        long accountWait = waitSeconds(accountKey(username), now);
        long ipWait = waitSeconds(ipKey(ip), now);
        long wait = Math.max(accountWait, ipWait);
        if (wait > 0) {
            long minutes = Math.max(1, (wait + 59) / 60);
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS,
                    "登录失败次数过多，请 " + minutes + " 分钟后再试");
        }
    }

    /** 连续失败达到 3 次即要求人机验证；验证失败不计入密码失败次数。 */
    public boolean captchaRequired(String ip, String username) {
        return Math.max(failureCount(accountKey(username)), failureCount(ipKey(ip))) >= 3;
    }

    private int failureCount(String key) {
        LoginAttempt row = mapper.selectOne(new LambdaQueryWrapper<LoginAttempt>()
                .eq(LoginAttempt::getScopeKey, key).last("LIMIT 1"));
        return row == null || row.getAttemptCount() == null ? 0 : row.getAttemptCount();
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordFailure(String ip, String username) {
        LocalDateTime now = LocalDateTime.now();
        increment(accountKey(username), now, ACCOUNT_MAX_FAILURES, ACCOUNT_BLOCK_MINUTES);
        increment(ipKey(ip), now, IP_MAX_FAILURES, IP_BLOCK_MINUTES);
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordSuccess(String username) {
        // 成功只清除账号计数；IP 计数保留到窗口结束，防止用已知账号反复重置攻击配额。
        mapper.delete(new LambdaQueryWrapper<LoginAttempt>().eq(LoginAttempt::getScopeKey, accountKey(username)));
    }

    private long waitSeconds(String key, LocalDateTime now) {
        LoginAttempt row = mapper.selectOne(new LambdaQueryWrapper<LoginAttempt>()
                .eq(LoginAttempt::getScopeKey, key).last("LIMIT 1"));
        if (row == null || row.getBlockedUntil() == null) return 0;
        return Math.max(0, Duration.between(now, row.getBlockedUntil()).getSeconds());
    }

    private void increment(String key, LocalDateTime now, int maxFailures, int blockMinutes) {
        mapper.ensureRow(key, now);
        LoginAttempt row = mapper.lockRow(key);
        if (row == null) return;
        LocalDateTime windowStart = row.getWindowStart();
        int count = row.getAttemptCount() == null ? 0 : row.getAttemptCount();
        if (windowStart == null || windowStart.plusMinutes(WINDOW_MINUTES).isBefore(now)
                || row.getBlockedUntil() != null && row.getBlockedUntil().isBefore(now)) {
            windowStart = now;
            count = 0;
        }
        count++;
        row.setWindowStart(windowStart);
        row.setAttemptCount(count);
        row.setUpdatedAt(now);
        if (count >= maxFailures) {
            row.setBlockedUntil(now.plusMinutes(blockMinutes));
        }
        mapper.updateById(row);
    }

    static String accountKey(String username) {
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        return "ACC:" + hash(normalized);
    }

    static String ipKey(String ip) {
        String normalized = ip == null || ip.isBlank() ? "unknown" : ip.trim();
        return "IP:" + hash(normalized);
    }

    private static String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("登录限流键生成失败", ex);
        }
    }
}