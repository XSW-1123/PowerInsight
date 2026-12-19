package com.njit.powerinsight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 交接班双签：交班人创建记录，接班人用本人账号确认后才生效。
 * 未签认记录不计为已完成交接，避免单人代签。
 */
@Data
@TableName("pi_shift_handover")
public class ShiftHandover implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String handoverNo;
    private String outgoingName;
    private String incomingName;
    private String summary;
    private String pendingItems;
    private String safetyTools;
    /** PENDING_INCOMING / SIGNED */
    private String status;
    private LocalDateTime signedAt;
    private LocalDateTime createTime;
}