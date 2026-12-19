package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 真实现场或经确认导入的遥测记录，演示模型数据禁止写入本表。 */
@Data
@TableName("pi_telemetry_reading")
public class TelemetryReading implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deviceId;
    private String roomCode;
    private String metric;
    private Double metricValue;
    private String unit;
    @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss", timezone = "Asia/Shanghai")
    private LocalDateTime collectedAt;
    /** FIELD 网关直采 / IMPORT 经人工确认导入 */
    private String source;
    private String sourceRef;
    private String sequenceNo;
    private String dedupeKey;
    /** GOOD / SUSPECT；时效性由查询按采集时间动态判断，不写死 */
    private String quality;
    private String qualityReason;
    private String rawPayload;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime receivedAt;
}
