package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.entity.AuditLog;
import com.njit.powerinsight.mapper.AuditLogMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 审计日志查询、前向哈希链与保留管理。 */
@Service
public class AuditLogService extends ServiceImpl<AuditLogMapper, AuditLog> {

    public static final String GENESIS = "GENESIS";

    @Value("${audit.retention-days:365}")
    private int retentionDays;

    /** 单实例内串行追加，保证链不交叉；多实例部署需改为数据库锚点/集中日志。 */
    public synchronized void append(AuditLog entry) {
        AuditLog last = this.getOne(new LambdaQueryWrapper<AuditLog>()
                .isNotNull(AuditLog::getEntryHash)
                .orderByDesc(AuditLog::getId).last("LIMIT 1"), false);
        entry.setPrevHash(last == null ? GENESIS : last.getEntryHash());
        entry.setEntryHash(chainHash(entry));
        this.save(entry);
    }

    public Map<String, Object> verifyChain() {
        List<AuditLog> logs = this.list(new LambdaQueryWrapper<AuditLog>()
                .isNotNull(AuditLog::getEntryHash).orderByAsc(AuditLog::getId));
        String expectedPrev = null;
        long checked = 0;
        Long brokenAt = null;
        for (AuditLog log : logs) {
            if (expectedPrev == null) expectedPrev = log.getPrevHash();
            if (!expectedPrev.equals(log.getPrevHash()) || !chainHash(log).equals(log.getEntryHash())) {
                brokenAt = log.getId();
                break;
            }
            expectedPrev = log.getEntryHash();
            checked++;
        }
        Map<String, Object> result = new HashMap<>();
        result.put("valid", brokenAt == null);
        result.put("checked", checked);
        result.put("brokenAt", brokenAt);
        result.put("note", "哈希链用于发现直接改库造成的断链；生产应将每日末哈希外送到独立 WORM/SIEM");
        return result;
    }

    static String chainHash(AuditLog log) {
        String canonical = String.join("|",
                nvl(log.getPrevHash()), nvl(log.getTraceId()), nvl(log.getUserId()),
                nvl(log.getUsername()), nvl(log.getRole()), nvl(log.getEventType()),
                nvl(log.getAction()), nvl(log.getHttpMethod()), nvl(log.getRequestPath()),
                nvl(log.getQueryString()), nvl(log.getStatusCode()), nvl(log.getSuccess()),
                nvl(log.getClientIp()), nvl(log.getUserAgent()), nvl(log.getRequestBody()),
                nvl(log.getDurationMs()), timestamp(log.getCreatedAt()));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("审计链哈希计算失败", ex);
        }
    }

    private static String nvl(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** 数据库 DATETIME 默认只到秒，链哈希必须使用同一精度，否则读回校验会误报断链。 */
    private static String timestamp(LocalDateTime value) {
        return value == null ? "" : value.withNano(0).toString();
    }

    /** 保留期不得短于法规要求的 180 天。 */
    @Scheduled(cron = "0 30 3 * * ?")
    public void purgeExpired() {
        int days = Math.max(180, retentionDays);
        baseMapper.purgeBefore(LocalDateTime.now().minusDays(days));
    }

    public Page<AuditLog> pageLogs(String eventType, String username, String path, Long userId,
                                   LocalDate dateFrom, LocalDate dateTo, long pageNum, long pageSize) {
        LambdaQueryWrapper<AuditLog> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(eventType)) q.eq(AuditLog::getEventType, eventType);
        if (StringUtils.hasText(username)) q.like(AuditLog::getUsername, username);
        if (StringUtils.hasText(path)) q.like(AuditLog::getRequestPath, path);
        if (userId != null) q.eq(AuditLog::getUserId, userId);
        if (dateFrom != null) q.ge(AuditLog::getCreatedAt, dateFrom.atStartOfDay());
        if (dateTo != null) q.lt(AuditLog::getCreatedAt, dateTo.plusDays(1).atStartOfDay());
        q.orderByDesc(AuditLog::getCreatedAt);
        return this.page(new Page<>(PageParams.pageNum(pageNum), PageParams.pageSize(pageSize)), q);
    }

    public Map<String, Object> summary() {
        LocalDateTime since = LocalDateTime.now().minusDays(7);
        Map<String, Object> result = new HashMap<>();
        result.put("total", this.count());
        result.put("last7Days", this.count(new LambdaQueryWrapper<AuditLog>().ge(AuditLog::getCreatedAt, since)));
        result.put("securityEvents", this.count(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getEventType, "SECURITY").ge(AuditLog::getCreatedAt, since)));
        result.put("failedLogins", this.count(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getEventType, "LOGIN").eq(AuditLog::getSuccess, false)
                .ge(AuditLog::getCreatedAt, since)));
        result.put("retentionDays", Math.max(180, retentionDays));
        result.put("legalMinimumDays", 180);
        result.put("writable", false);
        return result;
    }
}