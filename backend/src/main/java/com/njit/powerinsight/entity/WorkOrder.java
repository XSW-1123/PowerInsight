package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 维修工单。
 */
@Data
@TableName("pi_work_order")
public class WorkOrder implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String orderNo;

    private Long defectId;

    private Long deviceId;

    private String title;

    private String content;

    private String assignee;

    /** LOW/MIDDLE/HIGH/URGENT */
    private String priority;

    /** CREATED/ASSIGNED/HANDLING/ACCEPTING/CLOSED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    private LocalDateTime assignTime;

    /** 按优先级计算的响应目标时间（产品可配置，不是国家标准时限）。 */
    private LocalDateTime slaDueTime;

    /** 现场开始处理时间，用于统计响应耗时。 */
    private LocalDateTime handleTime;

    private LocalDateTime finishTime;

    private LocalDateTime acceptTime;

    /** 处理结果说明（维修、试验、复测结论）。 */
    private String remark;

    /** 故障原因分析。 */
    private String causeAnalysis;

    /** 更换备件与材料。 */
    private String spareParts;

    /** 验收结论与遗留问题。 */
    private String acceptanceNote;

    /** 以下为瞬态计算字段，不落库。 */
    @TableField(exist = false)
    private Boolean slaOverdue;

    @TableField(exist = false)
    private Long slaRemainingHours;

    /** 已闭环但超过响应目标（历史违约）。 */
    @TableField(exist = false)
    private Boolean slaMissed;
}