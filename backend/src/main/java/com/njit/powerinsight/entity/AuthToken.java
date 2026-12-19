package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 持久化登录令牌：数据库只存 SHA-256 哈希，不存明文。 */
@Data
@TableName("pi_auth_token")
public class AuthToken implements Serializable {
    private static final long serialVersionUID = 1L;
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tokenHash;
    private Long userId;
    private LocalDateTime issuedAt;
    private LocalDateTime expiresAt;
    private Boolean revoked;
    private LocalDateTime lastSeenAt;
}
