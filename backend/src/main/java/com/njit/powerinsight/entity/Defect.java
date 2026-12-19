package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 缺陷记录。
 */
@Data
@TableName("pi_defect")
public class Defect implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String defectNo;

    /** 关联设备 ID，允许为空（AI 未定位到具体设备时仍可记录缺陷） */
    private Long deviceId;

    private Long inspectionTaskId;

    /** READING_ANOMALY/RUST/OIL_LEAK/SWITCH_MISPLACE */
    private String defectType;

    /** GENERAL/SERIOUS/CRITICAL */
    private String defectLevel;

    /** AI/MANUAL */
    private String source;

    private String imageUrl;

    private BigDecimal aiConfidence;

    private String description;

    /** AI 诊断给出的处置建议 */
    private String suggestion;

    /** OPEN/HANDLING/CLOSED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 消缺时限（小时，按等级：危急24 / 严重168 / 一般2160），查询时计算不落库 */
    @TableField(exist = false)
    private Integer slaHours;

    /** 消缺截止时间（发现时间 + 时限），查询时计算不落库 */
    @TableField(exist = false)
    private LocalDateTime slaDeadline;

    /** 剩余时限（小时，闭环后为空），查询时计算不落库 */
    @TableField(exist = false)
    private Long slaRemainingHours;

    /** 是否已超出消缺时限（闭环后视为不超时） */
    @TableField(exist = false)
    private Boolean slaOverdue;

    /** 本次上报是否复用了同设备同类型的未闭环缺陷（防重复开单/重复派工） */
    @TableField(exist = false)
    private Boolean duplicate;
}