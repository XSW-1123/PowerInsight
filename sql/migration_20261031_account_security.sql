-- 2026-10-31 账号安全：TOTP MFA、改密、人机验证
ALTER TABLE `pi_user`
  ADD COLUMN `mfa_secret` VARCHAR(64) DEFAULT NULL COMMENT 'TOTP Base32 密钥（生产应使用 KMS 加密）',
  ADD COLUMN `mfa_enabled` TINYINT(1) NOT NULL DEFAULT 0,
  ADD COLUMN `last_totp_step` BIGINT DEFAULT NULL COMMENT '已使用的 TOTP 时间步，防重放',
  ADD COLUMN `password_changed_at` DATETIME DEFAULT NULL;

CREATE TABLE IF NOT EXISTS `pi_login_captcha` (
  `id`          CHAR(36)     NOT NULL,
  `answer_hash` CHAR(64)     NOT NULL COMMENT 'SHA-256(captchaId|answer)',
  `expires_at`  DATETIME     NOT NULL,
  `used`        TINYINT(1)   NOT NULL DEFAULT 0,
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_captcha_expiry` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录人机验证一次性挑战';