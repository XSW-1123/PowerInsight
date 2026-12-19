-- =============================================================
-- 工单响应 SLA 与检修闭环记录
-- 说明：SLA 为产品可配置的响应目标，不是国家标准时限。
-- =============================================================
USE `power_insight`;

ALTER TABLE `pi_work_order`
  ADD COLUMN `sla_due_time` DATETIME DEFAULT NULL COMMENT '响应目标时间（按优先级计算）' AFTER `assign_time`,
  ADD COLUMN `handle_time` DATETIME DEFAULT NULL COMMENT '开始处理时间' AFTER `sla_due_time`,
  ADD COLUMN `cause_analysis` VARCHAR(1000) DEFAULT NULL COMMENT '故障原因分析' AFTER `remark`,
  ADD COLUMN `spare_parts` VARCHAR(500) DEFAULT NULL COMMENT '更换备件与材料' AFTER `cause_analysis`,
  ADD COLUMN `acceptance_note` VARCHAR(500) DEFAULT NULL COMMENT '验收结论与遗留问题' AFTER `spare_parts`;

-- 存量工单回填响应目标：URGENT 4h / HIGH 8h / MIDDLE 24h / LOW 48h。
UPDATE `pi_work_order`
SET `sla_due_time` = DATE_ADD(`create_time`, INTERVAL CASE `priority`
    WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 8 WHEN 'MIDDLE' THEN 24 ELSE 48 END HOUR)
WHERE `sla_due_time` IS NULL;