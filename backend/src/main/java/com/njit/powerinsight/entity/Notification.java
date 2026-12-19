package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 站内告警通知：持久化未读状态，避免只靠大屏轮播。 */
@Data
@TableName("pi_notification")
public class Notification implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String category;
    private String severity;
    private String title;
    private String content;
    private String targetRole;
    private String targetUser;
    private String bizType;
    private Long bizId;
    private Boolean readFlag;
    private LocalDateTime createdAt;
}