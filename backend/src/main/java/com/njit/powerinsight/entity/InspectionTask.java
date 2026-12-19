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

/**
 * 巡检任务。
 */
@Data
@TableName("pi_inspection_task")
public class InspectionTask implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String taskNo;

    private Long deviceId;

    private LocalDate planDate;

    private String assignee;

    /** PENDING/RUNNING/FINISHED/OVERDUE */
    private String status;

    /** 巡检项清单（JSON 字符串） */
    private String checklist;

    /** 逐项执行结果（JSON：item/status/value/unit），用于证明不是空表一键完成。 */
    private String checkResults;

    /** 现场照片 URL 列表（JSON 字符串） */
    private String photos;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}