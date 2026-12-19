-- 2026-10-31 告警通知与交接班双签
CREATE TABLE IF NOT EXISTS `pi_notification` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT,
  `category`    VARCHAR(32)  NOT NULL COMMENT 'DEFECT/WORKORDER/SLA/SECURITY',
  `severity`    VARCHAR(16)  NOT NULL COMMENT 'INFO/WARNING/CRITICAL',
  `title`       VARCHAR(200) NOT NULL,
  `content`     VARCHAR(1000) DEFAULT NULL,
  `target_role` VARCHAR(32)  NOT NULL,
  `target_user` VARCHAR(64)  DEFAULT NULL COMMENT '为空表示按角色广播',
  `biz_type`    VARCHAR(32)  DEFAULT NULL,
  `biz_id`      BIGINT       DEFAULT NULL,
  `read_flag`   TINYINT(1)   NOT NULL DEFAULT 0,
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_notification_target` (`target_role`,`target_user`,`read_flag`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内告警通知';

CREATE TABLE IF NOT EXISTS `pi_shift_handover` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT,
  `handover_no`    VARCHAR(64)  NOT NULL,
  `outgoing_name`  VARCHAR(64)  NOT NULL COMMENT '交班人',
  `incoming_name`  VARCHAR(64)  NOT NULL COMMENT '接班人',
  `summary`        VARCHAR(1500) NOT NULL COMMENT '本班运行情况、操作与异常',
  `pending_items`  VARCHAR(1500) DEFAULT NULL COMMENT '遗留缺陷/未完成操作/工作票',
  `safety_tools`   VARCHAR(1000) DEFAULT NULL COMMENT '安全工器具、钥匙、备件交接',
  `status`         VARCHAR(16)  NOT NULL DEFAULT 'PENDING_INCOMING' COMMENT 'PENDING_INCOMING/SIGNED',
  `signed_at`      DATETIME     DEFAULT NULL COMMENT '接班人签认时间',
  `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_handover_no` (`handover_no`),
  KEY `idx_handover_create` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配电房交接班双签记录';