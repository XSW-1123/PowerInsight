-- 2026-10-31 安全作业与结构化巡检增量脚本（不删除既有业务数据）
USE `power_insight`;

ALTER TABLE `pi_inspection_task`
  ADD COLUMN `check_results` JSON DEFAULT NULL COMMENT '逐项结果：item/status/value/unit' AFTER `checklist`;
