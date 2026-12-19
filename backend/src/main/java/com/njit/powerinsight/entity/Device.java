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
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 设备台账。
 */
@Data
@TableName("pi_device")
public class Device implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 设备编号 */
    @NotBlank(message = "设备编号不能为空")
    @Size(max = 64, message = "设备编号不能超过 64 个字符")
    private String deviceCode;

    /** 设备名称 */
    @NotBlank(message = "设备名称不能为空")
    @Size(max = 128, message = "设备名称不能超过 128 个字符")
    private String deviceName;

    /** 设备类型：TRANSFORMER/SWITCHGEAR/METER/CABINET */
    @NotBlank(message = "设备类型不能为空")
    @Size(max = 32, message = "设备类型不合法")
    private String deviceType;

    /** 所在位置 */
    @Size(max = 128, message = "安装位置不能超过 128 个字符")
    private String location;

    /** 配电房编号 */
    @Size(max = 64, message = "配电房编号不能超过 64 个字符")
    private String roomCode;

    /** 额定参数 */
    @Size(max = 255, message = "额定参数不能超过 255 个字符")
    private String ratedParams;

    /** 投运日期 */
    private LocalDate installDate;

    /** 运行状态：RUNNING/MAINTENANCE/OFFLINE */
    private String status;

    /** 健康度评分 0-100 */
    @Min(value = 0, message = "健康度范围为 0-100")
    @Max(value = 100, message = "健康度范围为 0-100")
    private Integer healthScore;

    /** 巡检周期（天） */
    @Min(value = 1, message = "巡检周期至少 1 天")
    @Max(value = 3650, message = "巡检周期不能超过 10 年")
    private Integer inspectCycleDays;

    /** 下次巡检日期 */
    private LocalDate nextInspectDate;

    @Size(max = 500, message = "备注不能超过 500 个字符")
    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}