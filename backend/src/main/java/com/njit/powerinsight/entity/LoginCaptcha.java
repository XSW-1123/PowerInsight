package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 登录人机验证一次性挑战；答案只存哈希，5 分钟过期且只能用一次。 */
@Data
@TableName("pi_login_captcha")
public class LoginCaptcha implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.INPUT)
    private String id;
    private String answerHash;
    private LocalDateTime expiresAt;
    private Boolean used;
    private LocalDateTime createdAt;
}