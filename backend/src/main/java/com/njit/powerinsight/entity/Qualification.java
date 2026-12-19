package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 人员电工作业与两票岗位资格，独立于系统角色。 */
@Data
@TableName("pi_qualification")
public class Qualification implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** HIGH_VOLTAGE / TICKET_ISSUER / TICKET_PERMITTER / OPERATOR / GUARDIAN / WORK_LEADER */
    private String qualificationType;
    private String certificateNo;
    private String issuingAuthority;
    private LocalDate validFrom;
    private LocalDate validUntil;
    /** PENDING / VERIFIED / DEMO；DEMO 仅演示环境允许 */
    private String verificationStatus;
    /** ACTIVE / REVOKED */
    private String status;
    private LocalDateTime verifiedAt;
    private String remark;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
