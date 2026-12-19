package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 试点反馈与试用申请（用户验证闭环）。
 *
 * <p>记录真实使用方的试用申请、建议、问题与好评，支撑「明确使用方/受益方」
 * 与《试点运行报告》，是「应用真实性」评分的证据来源。
 */
@Data
@TableName("pi_feedback")
public class Feedback implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 反馈类型：APPLY 试用申请 / SUGGESTION 建议 / ISSUE 问题 / PRAISE 好评 */
    @NotBlank(message = "反馈类型不能为空")
    @Size(max = 32, message = "反馈类型不合法")
    private String type;

    /** 使用单位/部门 */
    @Size(max = 128, message = "单位名称不能超过 128 个字符")
    private String org;

    /** 使用角色 */
    @Size(max = 64, message = "角色不能超过 64 个字符")
    private String role;

    /** 联系方式（脱敏展示） */
    @Size(max = 64, message = "联系方式不能超过 64 个字符")
    private String contact;

    /** 满意度 1-5 */
    @Min(value = 1, message = "满意度范围 1-5")
    @Max(value = 5, message = "满意度范围 1-5")
    private Integer satisfaction;

    /** 反馈内容 */
    @NotBlank(message = "反馈内容不能为空")
    @Size(max = 1000, message = "反馈内容不能超过 1000 个字符")
    private String content;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}