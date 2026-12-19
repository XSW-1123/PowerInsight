package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.AuditLog;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AuditHashChainTest {

    @Test
    void chain_hash_changes_when_audit_record_is_tampered() {
        AuditLog log = new AuditLog();
        log.setPrevHash("GENESIS");
        log.setTraceId("abc");
        log.setUserId(1L);
        log.setUsername("admin");
        log.setRole("ADMIN");
        log.setEventType("WRITE");
        log.setAction("POST /api/device");
        log.setHttpMethod("POST");
        log.setRequestPath("/api/device");
        log.setStatusCode(200);
        log.setSuccess(true);
        log.setClientIp("127.0.0.1");
        log.setCreatedAt(LocalDateTime.of(2026, 10, 31, 12, 0));
        String original = AuditLogService.chainHash(log);
        assertThat(original).hasSize(64);

        log.setClientIp("10.0.0.9");
        assertThat(AuditLogService.chainHash(log)).isNotEqualTo(original);
    }

    @Test
    void chain_hash_is_stable_across_mysql_second_precision() {
        AuditLog log = new AuditLog();
        log.setPrevHash("GENESIS");
        log.setTraceId("abc");
        log.setEventType("READ");
        log.setCreatedAt(LocalDateTime.of(2026, 10, 31, 12, 0, 0, 987_654_321));
        String beforeInsert = AuditLogService.chainHash(log);
        // 模拟 MySQL DATETIME 读回后纳秒被截断
        log.setCreatedAt(LocalDateTime.of(2026, 10, 31, 12, 0, 0));
        assertThat(AuditLogService.chainHash(log)).isEqualTo(beforeInsert);
    }
}