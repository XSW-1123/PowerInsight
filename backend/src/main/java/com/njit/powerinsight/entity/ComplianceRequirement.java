package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 合规需求登记。公开法规/招标要求与真实使用方要求严格分栏，禁止互相冒充。
 *
 * <p>只有 sourceType=REAL_USER 且填写提出人、书面证据编号、确认人的记录，
 * 才能计入“真实用户提出”的合规需求；公开制度推导一律标记待使用方确认。
 */
@Data
@TableName("pi_compliance_requirement")
public class ComplianceRequirement implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String requirementNo;

    @NotBlank(message = "需求标题不能为空")
    @Size(max = 200)
    private String title;

    /** PUBLIC_REGULATION / PUBLIC_PROCUREMENT / REAL_USER */
    @NotBlank(message = "来源类型不能为空")
    private String sourceType;

    @Size(max = 300)
    private String sourceRef;

    @Size(max = 500)
    private String sourceUrl;

    @NotBlank(message = "合规要求不能为空")
    @Size(max = 1500)
    private String requirement;

    /** 系统当前措施与证据 */
    @Size(max = 1500)
    private String systemResponse;

    /** OPEN / IN_PROGRESS / SATISFIED / ACCEPTED_RISK */
    private String status;

    /** PUBLIC_DERIVED_PENDING_USER_CONFIRMATION / USER_CONFIRMED / NOT_APPLICABLE */
    private String verificationStatus;

    private String proposedBy;
    private String confirmedBy;
    private LocalDateTime confirmedAt;

    /** 书面证据编号或会议纪要/邮件归档号；REAL_USER 必填 */
    @Size(max = 300)
    private String evidenceRef;

    private String owner;

    @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate dueDate;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}