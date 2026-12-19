-- 2026-10-31 真实遥测与生产安全增量脚本（适用于既有数据库）
USE `power_insight`;

CREATE TABLE IF NOT EXISTS `pi_telemetry_reading` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT,
  `device_id`      BIGINT       DEFAULT NULL,
  `room_code`      VARCHAR(64)  DEFAULT NULL,
  `metric`         VARCHAR(32)  NOT NULL,
  `metric_value`   DOUBLE       NOT NULL,
  `unit`           VARCHAR(16)  NOT NULL,
  `collected_at`   DATETIME     NOT NULL,
  `source`         VARCHAR(16)  NOT NULL,
  `source_ref`     VARCHAR(128) NOT NULL,
  `sequence_no`    VARCHAR(128) DEFAULT NULL,
  `dedupe_key`     CHAR(64)     NOT NULL,
  `quality`        VARCHAR(16)  NOT NULL DEFAULT 'GOOD',
  `quality_reason` VARCHAR(500) DEFAULT NULL,
  `raw_payload`    TEXT         DEFAULT NULL,
  `received_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_telemetry_dedupe` (`dedupe_key`),
  KEY `idx_telemetry_device_metric` (`device_id`,`metric`,`collected_at`),
  KEY `idx_telemetry_room_metric` (`room_code`,`metric`,`collected_at`),
  KEY `idx_telemetry_source` (`source`,`source_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='真实遥测与数据质量表';

CREATE TABLE IF NOT EXISTS `pi_qualification` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `qualification_type` VARCHAR(32) NOT NULL,
  `certificate_no` VARCHAR(128) NOT NULL,
  `issuing_authority` VARCHAR(128) NOT NULL,
  `valid_from` DATE DEFAULT NULL,
  `valid_until` DATE NOT NULL,
  `verification_status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  `verified_at` DATETIME DEFAULT NULL,
  `remark` VARCHAR(500) DEFAULT NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_qualification` (`user_id`,`qualification_type`,`certificate_no`),
  KEY `idx_qualification_valid` (`qualification_type`,`status`,`valid_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='人员作业与两票资质';

CREATE TABLE IF NOT EXISTS `pi_auth_token` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `token_hash` CHAR(64) NOT NULL,
  `user_id` BIGINT NOT NULL,
  `issued_at` DATETIME NOT NULL,
  `expires_at` DATETIME NOT NULL,
  `revoked` TINYINT(1) NOT NULL DEFAULT 0,
  `last_seen_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_auth_token_hash` (`token_hash`),
  KEY `idx_auth_token_user` (`user_id`,`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='持久登录令牌哈希';

INSERT IGNORE INTO `pi_qualification`
(`user_id`,`qualification_type`,`certificate_no`,`issuing_authority`,`valid_from`,`valid_until`,`verification_status`,`status`,`remark`) VALUES
(1,'HIGH_VOLTAGE','DEMO-HV-ADMIN','演示环境（非真实证书）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(1,'TICKET_ISSUER','DEMO-ISSUER-ADMIN','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(1,'TICKET_PERMITTER','DEMO-PERMIT-ADMIN','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'HIGH_VOLTAGE','DEMO-HV-INSPECTOR','演示环境（非真实证书）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'TICKET_PERMITTER','DEMO-PERMIT-INSPECTOR','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'GUARDIAN','DEMO-GUARDIAN-INSPECTOR','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'WORK_LEADER','DEMO-LEADER-INSPECTOR','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(3,'HIGH_VOLTAGE','DEMO-HV-REPAIRER','演示环境（非真实证书）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(3,'OPERATOR','DEMO-OPERATOR-REPAIRER','演示环境（非真实批准名单）','2020-01-01','2099-12-31','DEMO','ACTIVE','仅本机演示，生产禁用');

DELETE FROM `pi_feedback`;
