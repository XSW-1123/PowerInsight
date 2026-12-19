package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 登录失败窗口计数；账号键仅保存 SHA-256，不落明文用户名。 */
@Data
@TableName("pi_login_attempt")
public class LoginAttempt implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String scopeKey;
    private LocalDateTime windowStart;
    private Integer attemptCount;
    private LocalDateTime blockedUntil;
    private LocalDateTime updatedAt;
}