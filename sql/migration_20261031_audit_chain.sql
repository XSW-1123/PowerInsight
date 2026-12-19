-- 审计日志前向哈希链：用于发现直接改库造成的断链。
-- 注意：哈希链是 tamper-evident（可发现篡改），不是 tamper-proof；
-- 生产应把每日最后哈希外送到 WORM/SIEM 或独立日志平台。
ALTER TABLE `pi_audit_log`
  ADD COLUMN `prev_hash` CHAR(64) DEFAULT NULL COMMENT '上一条日志 entry_hash，创世为 GENESIS',
  ADD COLUMN `entry_hash` CHAR(64) DEFAULT NULL COMMENT '本条日志 SHA-256 链哈希',
  ADD KEY `idx_audit_entry_hash` (`entry_hash`);