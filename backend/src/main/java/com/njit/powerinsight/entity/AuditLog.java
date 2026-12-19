package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 安全审计日志：只追加、不提供业务修改/删除接口。
 *
 * <p>记录“何时、何地、何人、何事、结果”，请求体和查询串已脱敏。
 * 默认保留 365 天，满足《网络安全法》网络日志不少于六个月的要求。
 */
@Data
@TableName("pi_audit_log")
public class AuditLog implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String traceId;
    private Long userId;
    private String username;
    private String role;
    /** LOGIN / LOGOUT / READ / WRITE / SECURITY */
    private String eventType;
    private String action;
    private String httpMethod;
    private String requestPath;
    private String queryString;
    private Integer statusCode;
    private Boolean success;
    private String clientIp;
    private String userAgent;
    private String requestBody;
    private Long durationMs;
    /** 上一条日志哈希；创世记录为 GENESIS */
    private String prevHash;
    /** 本条日志 SHA-256 链哈希，用于发现断链/篡改 */
    private String entryHash;
    private LocalDateTime createdAt;
}