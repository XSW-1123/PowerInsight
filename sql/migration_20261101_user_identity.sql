-- =============================================================
-- 用户实名注册 / 管理员审批 / 账号生命周期
-- 适用：MySQL 8.0+
-- 说明：本迁移只增列与索引，不修改既有业务数据；存量账号统一置为 ACTIVE。
-- =============================================================
USE `power_insight`;

ALTER TABLE `pi_user`
  ADD COLUMN `status` VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
    COMMENT '账号状态：PENDING/ACTIVE/REJECTED/DISABLED' AFTER `role`,
  ADD COLUMN `org_name` VARCHAR(128) DEFAULT NULL COMMENT '所属单位/电网集体' AFTER `status`,
  ADD COLUMN `department` VARCHAR(64) DEFAULT NULL COMMENT '部门/班组' AFTER `org_name`,
  ADD COLUMN `employee_no` VARCHAR(64) DEFAULT NULL COMMENT '工号/员工编号（实名核验）' AFTER `department`,
  ADD COLUMN `email` VARCHAR(128) DEFAULT NULL COMMENT '工作邮箱' AFTER `phone`,
  ADD COLUMN `requested_role` VARCHAR(32) DEFAULT NULL COMMENT '注册时申请岗位，审批时由管理员核定' AFTER `email`,
  ADD COLUMN `status_reason` VARCHAR(255) DEFAULT NULL COMMENT '驳回/停用原因' AFTER `requested_role`,
  ADD COLUMN `approved_by` BIGINT DEFAULT NULL COMMENT '审批管理员 ID' AFTER `status_reason`,
  ADD COLUMN `approved_at` DATETIME DEFAULT NULL COMMENT '审批时间' AFTER `approved_by`,
  ADD COLUMN `last_login_at` DATETIME DEFAULT NULL COMMENT '最近登录时间' AFTER `approved_at`,
  ADD COLUMN `last_login_ip` VARCHAR(64) DEFAULT NULL COMMENT '最近登录来源 IP' AFTER `last_login_at`,
  ADD KEY `idx_user_status_role` (`status`, `role`),
  ADD KEY `idx_user_org` (`org_name`);

-- 存量演示账号视为已审批，避免升级后无法登录。
UPDATE `pi_user` SET `status` = 'ACTIVE' WHERE `status` IS NULL OR `status` = '';