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
 * 两票（工作票/操作票）。
 *
 * <p>依据 GB 26860 与 DL 408：任何可能影响配电系统的工作必须开票，
 * 严禁无票工作；操作实行「一人操作、一人监护唱票」。
 */
@Data
@TableName("pi_ticket")
public class Ticket implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String ticketNo;

    /** OPERATION 操作票 / WORK 工作票 */
    private String ticketType;

    private Long deviceId;

    private Long workOrderId;

    private String title;

    private String content;

    /** 操作步骤（JSON 数组字符串）。 */
    private String steps;

    /** 五防规则校验结果（JSON 数组字符串）。 */
    private String fiveCheck;

    /** 逐项执行留痕（JSON 数组：index/at/operator），防跳项漏项。 */
    private String stepLogs;

    /** DRAFT/ISSUED/EXECUTING/FINISHED/CANCELLED */
    private String status;

    private String issuer;

    private String permitter;

    private String operatorName;

    private String guardian;

    private LocalDateTime plannedStart;

    private LocalDateTime plannedEnd;

    private String noticeText;

    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
