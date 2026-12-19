-- =============================================================
-- 「智巡电务」校园配电房智能运维管理系统 —— 建库建表 + 演示数据
-- 编码：UTF-8（本文件必须以 UTF-8 保存与导入）
-- 用法：mysql -uroot -p < sql/schema.sql
-- 说明：演示数据的业务日期均用 NOW()-INTERVAL 动态生成并带时分秒抖动，
--       保证任意时间导入后，趋势图 / 动态流 / 闭环样本都自然自洽。
--       演示后如需复位三张业务表，执行 sql/demo-reset.sql。
-- =============================================================

CREATE DATABASE IF NOT EXISTS `power_insight` DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `power_insight`;

SET NAMES utf8mb4;

-- -------------------------------------------------------------
-- 1. 用户表（统一 Token 鉴权 + 角色权限）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_user`;
CREATE TABLE `pi_user` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `username`    VARCHAR(64)  NOT NULL COMMENT '登录名',
  `password`    VARCHAR(128) NOT NULL COMMENT '密码（BCrypt）',
  `real_name`   VARCHAR(64)  DEFAULT NULL COMMENT '姓名',
  `role`        VARCHAR(32)  NOT NULL DEFAULT 'INSPECTOR' COMMENT '角色：ADMIN/INSPECTOR/REPAIRER',
  `status`      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态：PENDING/ACTIVE/REJECTED/DISABLED',
  `org_name`    VARCHAR(128) DEFAULT NULL COMMENT '所属单位/电网集体',
  `department`  VARCHAR(64)  DEFAULT NULL COMMENT '部门/班组',
  `employee_no` VARCHAR(64)  DEFAULT NULL COMMENT '工号/员工编号（实名核验）',
  `phone`       VARCHAR(20)  DEFAULT NULL COMMENT '联系电话',
  `email`       VARCHAR(128) DEFAULT NULL COMMENT '工作邮箱',
  `mfa_secret`  VARCHAR(64)  DEFAULT NULL COMMENT 'TOTP Base32 密钥（生产应 KMS 加密）',
  `mfa_enabled` TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否启用两步验证',
  `last_totp_step` BIGINT    DEFAULT NULL COMMENT '已使用的 TOTP 时间步，防重放',
  `password_changed_at` DATETIME DEFAULT NULL COMMENT '最近改密时间',
  `must_change_password` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '管理员重置后强制改密',
  `requested_role` VARCHAR(32) DEFAULT NULL COMMENT '注册申请岗位',
  `status_reason`  VARCHAR(255) DEFAULT NULL COMMENT '驳回/停用原因',
  `approved_by`    BIGINT      DEFAULT NULL COMMENT '审批管理员 ID',
  `approved_at`    DATETIME    DEFAULT NULL COMMENT '审批时间',
  `last_login_at`  DATETIME    DEFAULT NULL COMMENT '最近登录时间',
  `last_login_ip`  VARCHAR(64) DEFAULT NULL COMMENT '最近登录来源 IP',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  KEY `idx_user_status_role` (`status`, `role`),
  KEY `idx_user_org` (`org_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- 演示密码统一为 admin123（BCrypt 存储）
INSERT INTO `pi_user` (`username`, `password`, `real_name`, `role`, `status`, `org_name`, `department`, `employee_no`, `phone`) VALUES
('admin',     '$2a$10$qapeEYmOhdsGbenXz5xIcOVnZLrgEt8616Ej.2DMvVOjZbiJxXdTK', '系统管理员', 'ADMIN',     'ACTIVE', '南京工程学院', '后勤管理处 · 配电运维中心', 'NJIT-0001', '13800000001'),
('inspector', '$2a$10$qapeEYmOhdsGbenXz5xIcOVnZLrgEt8616Ej.2DMvVOjZbiJxXdTK', '张巡检',    'INSPECTOR', 'ACTIVE', '南京工程学院', '后勤管理处 · 配电运维中心', 'NJIT-0002', '13800000002'),
('repairer',  '$2a$10$qapeEYmOhdsGbenXz5xIcOVnZLrgEt8616Ej.2DMvVOjZbiJxXdTK', '李维修',    'REPAIRER',  'ACTIVE', '南京工程学院', '后勤管理处 · 配电运维中心', 'NJIT-0003', '13800000003');

-- -------------------------------------------------------------
-- 2. 设备台账表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_device`;
CREATE TABLE `pi_device` (
  `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `device_code`         VARCHAR(64)  NOT NULL COMMENT '设备编号',
  `device_name`         VARCHAR(128) NOT NULL COMMENT '设备名称',
  `device_type`         VARCHAR(32)  NOT NULL COMMENT '类型：TRANSFORMER/SWITCHGEAR/METER/CABINET',
  `location`            VARCHAR(128) DEFAULT NULL COMMENT '所在配电房/位置',
  `room_code`           VARCHAR(64)  DEFAULT NULL COMMENT '配电房编号',
  `rated_params`        VARCHAR(255) DEFAULT NULL COMMENT '额定参数（容量/电压等）',
  `install_date`        DATE         DEFAULT NULL COMMENT '投运日期',
  `status`              VARCHAR(32)  NOT NULL DEFAULT 'RUNNING' COMMENT '状态：RUNNING/MAINTENANCE/OFFLINE',
  `health_score`        INT          NOT NULL DEFAULT 100 COMMENT '健康度评分 0-100',
  `inspect_cycle_days`  INT          NOT NULL DEFAULT 30 COMMENT '巡检周期（天）',
  `next_inspect_date`   DATE         DEFAULT NULL COMMENT '下次巡检日期',
  `remark`              VARCHAR(500) DEFAULT NULL COMMENT '备注',
  `create_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_device_code` (`device_code`),
  KEY `idx_room` (`room_code`),
  KEY `idx_type` (`device_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备台账表';

INSERT INTO `pi_device`
(`device_code`,`device_name`,`device_type`,`location`,`room_code`,`rated_params`,`install_date`,`status`,`health_score`,`inspect_cycle_days`,`next_inspect_date`,`remark`) VALUES
('TR-01-001','1号干式变压器','TRANSFORMER','图书馆地下一层配电房','PD-01','SCB13-1000kVA 10/0.4kV','2019-06-15','RUNNING',92,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'运行温度正常，注意通风'),
('TR-01-002','2号干式变压器','TRANSFORMER','图书馆地下一层配电房','PD-01','SCB13-1000kVA 10/0.4kV','2019-06-15','RUNNING',88,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'B相温升偏高，需持续观察'),
('SW-01-001','1号高压开关柜','SWITCHGEAR','图书馆地下一层配电房','PD-01','KYN28A-12 1250A','2019-06-15','RUNNING',95,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'真空断路器分合闸正常'),
('SW-01-002','2号高压开关柜','SWITCHGEAR','图书馆地下一层配电房','PD-01','KYN28A-12 1250A','2019-06-15','MAINTENANCE',76,15,DATE_ADD(CURDATE(), INTERVAL 15 DAY),'接地刀闸位置异常，已派单'),
('SW-01-003','1号低压开关柜','SWITCHGEAR','图书馆地下一层配电房','PD-01','GGD 400V 1600A','2019-06-15','RUNNING',90,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'母线排温度正常'),
('MT-01-001','智能电表A','METER','图书馆地下一层配电房','PD-01','0.4kV 三相四线','2019-06-15','RUNNING',97,15,DATE_ADD(CURDATE(), INTERVAL 15 DAY),'有功读数与后台一致'),
('MT-01-002','智能电表B','METER','图书馆地下一层配电房','PD-01','0.4kV 三相四线','2019-06-15','RUNNING',85,15,DATE_ADD(CURDATE(), INTERVAL 15 DAY),'A相电流偏低，疑似负荷不均'),
('CB-01-001','直流屏/蓄电池柜','CABINET','图书馆地下一层配电房','PD-01','110V 100Ah','2019-06-15','RUNNING',93,60,DATE_ADD(CURDATE(), INTERVAL 60 DAY),'电池组电压正常'),
('TR-02-001','教学楼1号变压器','TRANSFORMER','教学楼A区配电房','PD-02','SCB13-800kVA 10/0.4kV','2020-09-01','RUNNING',89,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'低压侧温湿度正常'),
('SW-02-001','教学楼总开关柜','SWITCHGEAR','教学楼A区配电房','PD-02','MNS 400V 1250A','2020-09-01','RUNNING',94,30,DATE_ADD(CURDATE(), INTERVAL 30 DAY),'分合闸指示正常');

-- -------------------------------------------------------------
-- 3. 巡检任务表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_inspection_task`;
CREATE TABLE `pi_inspection_task` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `task_no`     VARCHAR(64)  NOT NULL COMMENT '任务编号',
  `device_id`   BIGINT       NOT NULL COMMENT '设备ID',
  `plan_date`   DATE         NOT NULL COMMENT '计划巡检日期',
  `assignee`    VARCHAR(64)  DEFAULT NULL COMMENT '执行人',
  `status`      VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING/RUNNING/FINISHED/OVERDUE',
  `checklist`   JSON         DEFAULT NULL COMMENT '巡检项清单（JSON数组）',
  `check_results` JSON       DEFAULT NULL COMMENT '逐项结果：item/status/value/unit',
  `photos`      JSON         DEFAULT NULL COMMENT '现场照片URL列表（JSON数组）',
  `start_time`  DATETIME     DEFAULT NULL COMMENT '开始时间',
  `end_time`    DATETIME     DEFAULT NULL COMMENT '完成时间',
  `remark`      VARCHAR(500) DEFAULT NULL COMMENT '备注',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_no` (`task_no`),
  KEY `idx_device` (`device_id`),
  KEY `idx_status` (`status`),
  KEY `idx_plan_date` (`plan_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='巡检任务表';

INSERT INTO `pi_inspection_task`
(`task_no`,`device_id`,`plan_date`,`assignee`,`status`,`checklist`,`start_time`,`end_time`,`remark`) VALUES
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 10 DAY,'%Y%m%d'),'-001'),1,DATE(NOW()-INTERVAL 10 DAY),'张巡检','FINISHED','["检查温升","检查声音","检查连接部位","记录读数"]',NOW()-INTERVAL 10 DAY - INTERVAL 15 HOUR,NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR - INTERVAL 35 MINUTE,'一切正常'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 10 DAY,'%Y%m%d'),'-002'),4,DATE(NOW()-INTERVAL 10 DAY),'张巡检','FINISHED','["接地刀闸位置","机构箱检查","外观检查"]',NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR - INTERVAL 20 MINUTE,NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR,'发现接地刀闸位置异常'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 6 DAY,'%Y%m%d'),'-001'),2,DATE(NOW()-INTERVAL 6 DAY),'张巡检','FINISHED','["红外测温","检查B相温升","检查通风"]',NOW()-INTERVAL 6 DAY - INTERVAL 9 HOUR - INTERVAL 40 MINUTE,NOW()-INTERVAL 6 DAY - INTERVAL 9 HOUR - INTERVAL 5 MINUTE,'B 相温升略高，持续关注'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 1 DAY,'%Y%m%d'),'-001'),7,DATE(NOW()-INTERVAL 1 DAY),'张巡检','RUNNING','["读取有功/无功","检查三相电流平衡"]',NOW()-INTERVAL 1 DAY - INTERVAL 10 HOUR,NULL,'正在现场记录读数');

-- -------------------------------------------------------------
-- 4. 缺陷表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_defect`;
CREATE TABLE `pi_defect` (
  `id`                 BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `defect_no`          VARCHAR(64)   NOT NULL COMMENT '缺陷编号',
  `device_id`          BIGINT        DEFAULT NULL COMMENT '设备ID（AI 未定位到设备时为空）',
  `inspection_task_id` BIGINT        DEFAULT NULL COMMENT '关联巡检任务ID',
  `defect_type`        VARCHAR(32)   NOT NULL COMMENT '类型：READING_ANOMALY/RUST/OIL_LEAK/SWITCH_MISPLACE',
  `defect_level`       VARCHAR(32)   NOT NULL DEFAULT 'GENERAL' COMMENT '等级：GENERAL/SERIOUS/CRITICAL',
  `source`             VARCHAR(16)   NOT NULL DEFAULT 'AI' COMMENT '来源：AI/MANUAL',
  `image_url`          VARCHAR(500)  DEFAULT NULL COMMENT '缺陷图片URL',
  `ai_confidence`      DECIMAL(5,4)  DEFAULT NULL COMMENT 'AI识别置信度 0-1',
  `description`        VARCHAR(500)  DEFAULT NULL COMMENT '缺陷描述',
  `suggestion`         VARCHAR(500)  DEFAULT NULL COMMENT '处置建议（AI 诊断结论）',
  `status`             VARCHAR(32)   NOT NULL DEFAULT 'OPEN' COMMENT '状态：OPEN/HANDLING/CLOSED',
  `create_time`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_defect_no` (`defect_no`),
  KEY `idx_device` (`device_id`),
  KEY `idx_level` (`defect_level`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='缺陷表';

-- 缺陷演示数据：日期用 NOW()-INTERVAL 动态生成（编号与日期自洽）+ 时分秒抖动，
-- 保证任意时间导入后趋势图/动态流都有近 30 天自然分布的内容
INSERT INTO `pi_defect`
(`defect_no`,`device_id`,`inspection_task_id`,`defect_type`,`defect_level`,`source`,`image_url`,`ai_confidence`,`description`,`suggestion`,`status`,`create_time`) VALUES
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 26 DAY,'%Y%m%d'),'-001'),7,NULL,'RUST','GENERAL','MANUAL','/api/demo/rust-02.jpg',0.78,'教学楼1号变压器低压侧母排轻微锈蚀','打磨除锈并补涂防锈漆，加强通风除湿','CLOSED',NOW()-INTERVAL 26 DAY - INTERVAL 8 HOUR - INTERVAL 24 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 22 DAY,'%Y%m%d'),'-001'),9,NULL,'RUST','GENERAL','MANUAL','/api/demo/rust-01.jpg',0.81,'直流屏柜门铰链锈蚀，开合不畅','除锈并涂抹润滑防锈油','CLOSED',NOW()-INTERVAL 22 DAY - INTERVAL 15 HOUR - INTERVAL 41 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 18 DAY,'%Y%m%d'),'-001'),6,NULL,'READING_ANOMALY','GENERAL','AI','/api/demo/meter-02.jpg',0.8421,'智能电表 B 相电流读数波动异常','排查三相负荷分配，检查互感器接线','CLOSED',NOW()-INTERVAL 18 DAY - INTERVAL 10 HOUR - INTERVAL 7 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 14 DAY,'%Y%m%d'),'-001'),3,NULL,'SWITCH_MISPLACE','SERIOUS','AI','/api/demo/switch-02.jpg',0.9102,'1号高压开关柜机械连锁动作卡涩','停电检修连锁机构，试验合格后投运','CLOSED',NOW()-INTERVAL 14 DAY - INTERVAL 9 HOUR - INTERVAL 52 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 12 DAY,'%Y%m%d'),'-001'),6,NULL,'READING_ANOMALY','GENERAL','AI','/api/demo/meter-01.jpg',0.8612,'智能电表A夜间无功读数短时越限','核查无功补偿装置投切逻辑','CLOSED',NOW()-INTERVAL 12 DAY - INTERVAL 22 HOUR - INTERVAL 18 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 9 DAY,'%Y%m%d'),'-001'),8,NULL,'OIL_LEAK','SERIOUS','AI','/api/demo/oil-01.jpg',0.9230,'蓄电池柜侧面发现不明油渍，疑似渗漏','检查是否为电解液渗漏，必要时停运更换','CLOSED',NOW()-INTERVAL 9 DAY - INTERVAL 14 HOUR - INTERVAL 33 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 7 DAY,'%Y%m%d'),'-001'),2,NULL,'RUST','GENERAL','AI','/api/demo/rust-02.jpg',0.8044,'1号干式变压器散热片缝隙积尘伴轻微锈点','清扫积尘并做防锈处理，纳入下月重点复查','CLOSED',NOW()-INTERVAL 7 DAY - INTERVAL 16 HOUR - INTERVAL 5 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 6 DAY,'%Y%m%d'),'-001'),10,NULL,'RUST','GENERAL','MANUAL','/api/demo/rust-02.jpg',0.76,'教学楼总开关柜仪表窗边缘起锈','局部除锈补漆，观察是否扩展','CLOSED',NOW()-INTERVAL 6 DAY - INTERVAL 11 HOUR - INTERVAL 47 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 5 DAY,'%Y%m%d'),'-001'),4,2,'SWITCH_MISPLACE','SERIOUS','AI','/api/demo/switch-01.jpg',0.9321,'2号高压开关柜接地刀闸指示位置与机械连锁状态不一致','立即确认接地刀闸实际位置，禁止带接地合闸，停电检查机械连锁，处理完毕后恢复并验收','HANDLING',NOW()-INTERVAL 5 DAY - INTERVAL 9 HOUR - INTERVAL 12 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 5 DAY,'%Y%m%d'),'-002'),2,1,'READING_ANOMALY','GENERAL','AI','/api/demo/meter-01.jpg',0.8745,'智能电表 A 相电流读数明显低于 B/C 相','排查三相负荷分配，检查电流互感器接线','OPEN',NOW()-INTERVAL 5 DAY - INTERVAL 9 HOUR - INTERVAL 14 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 4 DAY,'%Y%m%d'),'-001'),8,NULL,'READING_ANOMALY','GENERAL','MANUAL',NULL,NULL,'直流屏浮充电压指示偏高 0.8V','核对整流模块输出设定，复测蓄电池组端电压','CLOSED',NOW()-INTERVAL 4 DAY - INTERVAL 13 HOUR - INTERVAL 58 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 3 DAY,'%Y%m%d'),'-001'),1,1,'RUST','GENERAL','MANUAL','/api/demo/rust-01.jpg',NULL,'变压器外壳局部锈蚀','除锈并补涂防锈漆','OPEN',NOW()-INTERVAL 3 DAY - INTERVAL 10 HOUR - INTERVAL 26 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 2 DAY,'%Y%m%d'),'-001'),9,NULL,'RUST','GENERAL','AI','/api/demo/rust-01.jpg',0.7931,'直流屏底部横梁焊点出现锈迹','除锈后补漆，检查室内湿度是否超标','OPEN',NOW()-INTERVAL 2 DAY - INTERVAL 15 HOUR - INTERVAL 9 MINUTE),
(CONCAT('DF-',DATE_FORMAT(NOW()-INTERVAL 1 DAY,'%Y%m%d'),'-001'),5,NULL,'READING_ANOMALY','GENERAL','AI','/api/demo/meter-01.jpg',0.8867,'智能电表 C 相电压指示偏低','校验电压互感器二次回路压降','OPEN',NOW()-INTERVAL 1 DAY - INTERVAL 8 HOUR - INTERVAL 44 MINUTE);

-- -------------------------------------------------------------
-- 5. 工单表
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_work_order`;
CREATE TABLE `pi_work_order` (
  `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_no`    VARCHAR(64)   NOT NULL COMMENT '工单编号',
  `defect_id`   BIGINT        DEFAULT NULL COMMENT '关联缺陷ID',
  `device_id`   BIGINT        DEFAULT NULL COMMENT '设备ID',
  `title`       VARCHAR(128)  NOT NULL COMMENT '工单标题',
  `content`     VARCHAR(1000) DEFAULT NULL COMMENT '工单内容',
  `assignee`    VARCHAR(64)   DEFAULT NULL COMMENT '处理人',
  `priority`    VARCHAR(16)   NOT NULL DEFAULT 'MIDDLE' COMMENT '优先级：LOW/MIDDLE/HIGH/URGENT',
  `status`      VARCHAR(32)   NOT NULL DEFAULT 'CREATED' COMMENT '状态：CREATED/ASSIGNED/HANDLING/ACCEPTING/CLOSED',
  `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `assign_time` DATETIME      DEFAULT NULL COMMENT '派发时间',
  `sla_due_time` DATETIME     DEFAULT NULL COMMENT '响应目标时间（按优先级计算）',
  `handle_time` DATETIME      DEFAULT NULL COMMENT '开始处理时间',
  `finish_time` DATETIME      DEFAULT NULL COMMENT '处理完成时间',
  `accept_time` DATETIME      DEFAULT NULL COMMENT '验收时间',
  `remark`      VARCHAR(500)  DEFAULT NULL COMMENT '处理结果说明',
  `cause_analysis` VARCHAR(1000) DEFAULT NULL COMMENT '故障原因分析',
  `spare_parts` VARCHAR(500)  DEFAULT NULL COMMENT '更换备件与材料',
  `acceptance_note` VARCHAR(500) DEFAULT NULL COMMENT '验收结论与遗留问题',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_defect` (`defect_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单表';

-- 工单演示数据：与缺陷 id 1/2/3/4/6/9/12 联动，含完整闭环样本，创建时间带分钟抖动
INSERT INTO `pi_work_order`
(`order_no`,`defect_id`,`device_id`,`title`,`content`,`assignee`,`priority`,`status`,`create_time`,`assign_time`,`finish_time`,`accept_time`) VALUES
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 26 DAY,'%Y%m%d'),'-001'),1,7,'教学楼1号变压器母排除锈','打磨低压侧母排锈蚀部位并补涂防锈漆','李维修','MIDDLE','CLOSED',NOW()-INTERVAL 26 DAY - INTERVAL 2 HOUR - INTERVAL 13 MINUTE,NOW()-INTERVAL 26 DAY,NOW()-INTERVAL 25 DAY,NOW()-INTERVAL 24 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 22 DAY,'%Y%m%d'),'-001'),2,9,'直流屏柜门铰链除锈润滑','铰链除锈并涂抹润滑防锈油','李维修','LOW','CLOSED',NOW()-INTERVAL 22 DAY - INTERVAL 4 HOUR - INTERVAL 47 MINUTE,NOW()-INTERVAL 22 DAY,NOW()-INTERVAL 21 DAY,NOW()-INTERVAL 21 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 18 DAY,'%Y%m%d'),'-001'),3,6,'智能电表B相读数波动排查','排查三相负荷分配与互感器接线','李维修','MIDDLE','CLOSED',NOW()-INTERVAL 18 DAY - INTERVAL 6 HOUR - INTERVAL 22 MINUTE,NOW()-INTERVAL 18 DAY,NOW()-INTERVAL 17 DAY,NOW()-INTERVAL 16 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 14 DAY,'%Y%m%d'),'-001'),4,3,'检修1号高压开关柜机械连锁','停电检修连锁机构，试验合格后投运','李维修','HIGH','CLOSED',NOW()-INTERVAL 14 DAY - INTERVAL 3 HOUR - INTERVAL 51 MINUTE,NOW()-INTERVAL 14 DAY,NOW()-INTERVAL 12 DAY,NOW()-INTERVAL 11 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 9 DAY,'%Y%m%d'),'-001'),6,8,'蓄电池柜渗油检查','检查油渍来源，必要时停运更换','李维修','HIGH','CLOSED',NOW()-INTERVAL 9 DAY - INTERVAL 7 HOUR - INTERVAL 8 MINUTE,NOW()-INTERVAL 9 DAY,NOW()-INTERVAL 8 DAY,NOW()-INTERVAL 8 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 5 DAY,'%Y%m%d'),'-001'),9,4,'处理2号高压开关柜接地刀闸位置异常','停电确认接地刀闸位置，检修机械连锁机构','李维修','URGENT','HANDLING',NOW()-INTERVAL 5 DAY - INTERVAL 5 HOUR - INTERVAL 36 MINUTE,NOW()-INTERVAL 5 DAY,NULL,NULL),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 3 DAY,'%Y%m%d'),'-001'),12,1,'变压器外壳除锈防腐','对外壳锈蚀部位除锈并补涂防锈漆','李维修','MIDDLE','ASSIGNED',NOW()-INTERVAL 3 DAY - INTERVAL 4 HOUR - INTERVAL 19 MINUTE,NOW()-INTERVAL 3 DAY,NULL,NULL);

-- 演示工单回填响应目标；实际创建时由后端按优先级写入。
UPDATE `pi_work_order`
SET `sla_due_time` = DATE_ADD(`create_time`, INTERVAL CASE `priority`
    WHEN 'URGENT' THEN 4 WHEN 'HIGH' THEN 8 WHEN 'MIDDLE' THEN 24 ELSE 48 END HOUR)
WHERE `sla_due_time` IS NULL;

-- -------------------------------------------------------------
-- 6. 两票表（工作票/操作票，GB 26860 / DL 408「严禁无票工作」）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_ticket`;
CREATE TABLE `pi_ticket` (
  `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `ticket_no`     VARCHAR(64)   NOT NULL COMMENT '票编号',
  `ticket_type`   VARCHAR(16)   NOT NULL COMMENT '类型：OPERATION 操作票 / WORK 工作票',
  `device_id`     BIGINT        DEFAULT NULL COMMENT '关联设备ID',
  `work_order_id` BIGINT        DEFAULT NULL COMMENT '关联工单ID',
  `title`         VARCHAR(128)  NOT NULL COMMENT '票面标题（操作/工作任务）',
  `content`       VARCHAR(1000) DEFAULT NULL COMMENT '工作内容与安全措施说明',
  `steps`         JSON          DEFAULT NULL COMMENT '操作步骤（JSON数组，操作票必填）',
  `five_check`    JSON          DEFAULT NULL COMMENT '五防规则校验结果（JSON数组）',
  `step_logs`     JSON          DEFAULT NULL COMMENT '逐项执行留痕（JSON数组：index/at/operator）',
  `status`        VARCHAR(16)   NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ISSUED/EXECUTING/FINISHED/CANCELLED',
  `issuer`        VARCHAR(64)   DEFAULT NULL COMMENT '签发人',
  `permitter`     VARCHAR(64)   DEFAULT NULL COMMENT '许可人',
  `operator_name` VARCHAR(64)   DEFAULT NULL COMMENT '操作人',
  `guardian`      VARCHAR(64)   DEFAULT NULL COMMENT '监护人（一人操作一人监护）',
  `planned_start` DATETIME      DEFAULT NULL COMMENT '计划停电/开工时间',
  `planned_end`   DATETIME      DEFAULT NULL COMMENT '计划送电/完工时间',
  `notice_text`   VARCHAR(500)  DEFAULT NULL COMMENT '停电通知文本（提前24小时发布）',
  `remark`        VARCHAR(500)  DEFAULT NULL COMMENT '备注',
  `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ticket_no` (`ticket_no`),
  KEY `idx_device` (`device_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='两票表（工作票/操作票）';

-- 两票演示数据：一张已完成操作票（五防全过）+ 一张待签发检修工作票（含停电通知）
INSERT INTO `pi_ticket`
(`ticket_no`,`ticket_type`,`device_id`,`work_order_id`,`title`,`content`,`steps`,`five_check`,`status`,`issuer`,`permitter`,`operator_name`,`guardian`,`planned_start`,`planned_end`,`notice_text`,`create_time`) VALUES
(CONCAT('TK-',DATE_FORMAT(NOW()-INTERVAL 14 DAY,'%Y%m%d'),'-001'),'OPERATION',3,4,'1号高压开关柜停电检修操作','拉开断路器→验电→合接地刀闸→悬挂标示牌，为机械连锁检修提供安全措施',
'["核对1号高压开关柜设备名称与编号无误","拉开1号高压开关柜断路器并确认分闸指示","在断路器两侧验明确无电压","合上接地刀闸并确认机械闭锁到位","装设遮栏并悬挂止步高压危险标示牌","检修完成后拉开接地刀闸","检查设备无遗留物后合上断路器恢复送电"]',
'[{"name":"防止误分、误合断路器","pass":true},{"name":"防止带负荷拉、合隔离开关","pass":true},{"name":"防止带电挂（合）接地线（接地刀闸）","pass":true},{"name":"防止带接地线（接地刀闸）合闸送电","pass":true},{"name":"防止误入带电间隔","pass":true}]',
'FINISHED','系统管理员','系统管理员','李维修','张巡检',NOW()-INTERVAL 14 DAY + INTERVAL 9 HOUR,NOW()-INTERVAL 14 DAY + INTERVAL 12 HOUR,'【停电通知】1号高压开关柜计划停电检修，影响范围：图书馆一层照明回路。',NOW()-INTERVAL 14 DAY - INTERVAL 1 DAY),
(CONCAT('TK-',DATE_FORMAT(NOW()-INTERVAL 2 DAY,'%Y%m%d'),'-001'),'WORK',4,6,'2号高压开关柜接地刀闸检修工作票','检修接地刀闸机械连锁机构，需停电作业，工作间断期间保持接地措施',
'["核对2号高压开关柜设备名称与编号无误","断开2号高压开关柜断路器并确认分闸","验明确无电压后合上接地刀闸","装设遮栏并悬挂标示牌，设专人监护","检修机械连锁机构并做分合闸试验","拆除临时接地措施，恢复送电前全面检查"]',
'[{"name":"防止误分、误合断路器","pass":true},{"name":"防止带负荷拉、合隔离开关","pass":true},{"name":"防止带电挂（合）接地线（接地刀闸）","pass":true},{"name":"防止带接地线（接地刀闸）合闸送电","pass":true},{"name":"防止误入带电间隔","pass":true}]',
'DRAFT',NULL,NULL,'李维修','张巡检',DATE_ADD(NOW(), INTERVAL 1 DAY),DATE_ADD(NOW(), INTERVAL 1 DAY) + INTERVAL 4 HOUR,'【停电通知】2号高压开关柜计划明日停电检修，请图书馆配电房提前做好负荷切换准备。',NOW()-INTERVAL 2 DAY);

-- -------------------------------------------------------------
-- 7. 人员资质与持久令牌（DEMO 资质仅演示，生产须禁用并录入真实核验记录）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_qualification`;
CREATE TABLE `pi_qualification` (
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

DROP TABLE IF EXISTS `pi_auth_token`;
CREATE TABLE `pi_auth_token` (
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

INSERT INTO `pi_qualification`
(`user_id`,`qualification_type`,`certificate_no`,`issuing_authority`,`valid_from`,`valid_until`,`verification_status`,`status`,`remark`) VALUES
(1,'HIGH_VOLTAGE','DEMO-HV-ADMIN','演示环境（非真实证书）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(1,'TICKET_ISSUER','DEMO-ISSUER-ADMIN','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(1,'TICKET_PERMITTER','DEMO-PERMIT-ADMIN','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'HIGH_VOLTAGE','DEMO-HV-INSPECTOR','演示环境（非真实证书）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'TICKET_PERMITTER','DEMO-PERMIT-INSPECTOR','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'GUARDIAN','DEMO-GUARDIAN-INSPECTOR','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(2,'WORK_LEADER','DEMO-LEADER-INSPECTOR','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(3,'HIGH_VOLTAGE','DEMO-HV-REPAIRER','演示环境（非真实证书）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用'),
(3,'OPERATOR','DEMO-OPERATOR-REPAIRER','演示环境（非真实批准名单）','2025-01-01','2027-12-31','DEMO','ACTIVE','仅本机演示，生产禁用');

-- -------------------------------------------------------------
-- 8. 真实遥测表（FIELD 现场直采 / IMPORT 经确认导入，SIMULATION 禁止写入）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_telemetry_reading`;
CREATE TABLE `pi_telemetry_reading` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT,
  `device_id`      BIGINT       DEFAULT NULL COMMENT '关联设备，可为空（房间测点）',
  `room_code`      VARCHAR(64)  DEFAULT NULL COMMENT '配电房编号',
  `metric`         VARCHAR(32)  NOT NULL COMMENT 'ACTIVE_POWER/TEMPERATURE/HUMIDITY/VOLTAGE/CURRENT/ENERGY',
  `metric_value`   DOUBLE       NOT NULL COMMENT '测点数值',
  `unit`           VARCHAR(16)  NOT NULL COMMENT '物理单位',
  `collected_at`   DATETIME     NOT NULL COMMENT '现场采集时间',
  `source`         VARCHAR(16)  NOT NULL COMMENT 'FIELD/IMPORT',
  `source_ref`     VARCHAR(128) NOT NULL COMMENT '网关/文件来源标识',
  `sequence_no`    VARCHAR(128) DEFAULT NULL COMMENT '来源序列号',
  `dedupe_key`     CHAR(64)     NOT NULL COMMENT 'SHA-256 幂等去重键',
  `quality`        VARCHAR(16)  NOT NULL DEFAULT 'GOOD' COMMENT 'GOOD/SUSPECT',
  `quality_reason` VARCHAR(500) DEFAULT NULL COMMENT '质量隔离原因',
  `raw_payload`    TEXT         DEFAULT NULL COMMENT '可选原始报文',
  `received_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '平台接收时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_telemetry_dedupe` (`dedupe_key`),
  KEY `idx_telemetry_device_metric` (`device_id`,`metric`,`collected_at`),
  KEY `idx_telemetry_room_metric` (`room_code`,`metric`,`collected_at`),
  KEY `idx_telemetry_source` (`source`,`source_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='真实遥测与数据质量表';

-- -------------------------------------------------------------
-- 8. 试点反馈与试用申请（用户验证闭环）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_feedback`;
CREATE TABLE `pi_feedback` (
  `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `type`         VARCHAR(32)   NOT NULL DEFAULT 'SUGGESTION' COMMENT 'APPLY 试用申请/SUGGESTION 建议/ISSUE 问题/PRAISE 好评',
  `org`          VARCHAR(128)  DEFAULT NULL COMMENT '使用单位/部门',
  `role`         VARCHAR(64)   DEFAULT NULL COMMENT '使用角色',
  `contact`      VARCHAR(64)   DEFAULT NULL COMMENT '联系方式',
  `satisfaction` INT           DEFAULT NULL COMMENT '满意度 1-5',
  `content`      VARCHAR(1000) DEFAULT NULL COMMENT '反馈内容',
  `create_time`  DATETIME      DEFAULT CURRENT_TIMESTAMP,
  `update_time`  DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='试点反馈与试用申请';

-- 不预置“某高校试用/好评”等虚构反馈。
-- 真实试点记录只能由实际使用方通过系统或经核验的试点材料产生。

-- -------------------------------------------------------------
-- 9. 登录限流与人机验证（数据库持久，多实例一致）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_login_attempt`;
CREATE TABLE `pi_login_attempt` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT,
  `scope_key`     VARCHAR(80)  NOT NULL COMMENT 'ACC:<sha256> 或 IP:<sha256>',
  `window_start`  DATETIME     NOT NULL COMMENT '当前统计窗口起点',
  `attempt_count` INT          NOT NULL DEFAULT 0,
  `blocked_until` DATETIME     DEFAULT NULL,
  `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_login_scope` (`scope_key`),
  KEY `idx_login_blocked` (`blocked_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录限流窗口计数';

DROP TABLE IF EXISTS `pi_login_captcha`;
CREATE TABLE `pi_login_captcha` (
  `id`          CHAR(36)     NOT NULL,
  `answer_hash` CHAR(64)     NOT NULL COMMENT 'SHA-256(captchaId|answer)',
  `expires_at`  DATETIME     NOT NULL,
  `used`        TINYINT(1)   NOT NULL DEFAULT 0,
  `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_captcha_expiry` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录/注册人机验证一次性挑战';

-- -------------------------------------------------------------
-- 10. 安全审计（只追加，含前向哈希链）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_audit_log`;
CREATE TABLE `pi_audit_log` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT,
  `trace_id`      CHAR(32)     NOT NULL COMMENT '请求追踪号',
  `user_id`       BIGINT       DEFAULT NULL,
  `username`      VARCHAR(64)  DEFAULT NULL,
  `role`          VARCHAR(32)  DEFAULT NULL,
  `event_type`    VARCHAR(16)  NOT NULL COMMENT 'LOGIN/LOGOUT/READ/WRITE/SECURITY',
  `action`        VARCHAR(600) NOT NULL,
  `http_method`   VARCHAR(16)  NOT NULL,
  `request_path`  VARCHAR(500) NOT NULL,
  `query_string`  VARCHAR(2000) DEFAULT NULL,
  `status_code`   INT          NOT NULL,
  `success`       TINYINT(1)   NOT NULL,
  `client_ip`     VARCHAR(64)  NOT NULL,
  `user_agent`    VARCHAR(500) DEFAULT NULL,
  `request_body`  TEXT         DEFAULT NULL COMMENT '已脱敏，不含密码/令牌',
  `duration_ms`   BIGINT       DEFAULT NULL,
  `prev_hash`     CHAR(64)     DEFAULT NULL COMMENT '上一条 entry_hash，创世为 GENESIS',
  `entry_hash`    CHAR(64)     DEFAULT NULL COMMENT '本条日志 SHA-256 链哈希',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_created` (`created_at`),
  KEY `idx_audit_user` (`user_id`,`created_at`),
  KEY `idx_audit_event` (`event_type`,`created_at`),
  KEY `idx_audit_trace` (`trace_id`),
  KEY `idx_audit_entry_hash` (`entry_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='安全审计日志（默认保留365天）';

-- -------------------------------------------------------------
-- 11. 合规需求登记（公开制度推导与真实用户要求严格分离）
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_compliance_requirement`;
CREATE TABLE `pi_compliance_requirement` (
  `id`                  BIGINT        NOT NULL AUTO_INCREMENT,
  `requirement_no`      VARCHAR(64)   NOT NULL,
  `title`               VARCHAR(200)  NOT NULL,
  `source_type`         VARCHAR(32)   NOT NULL COMMENT 'PUBLIC_REGULATION/PUBLIC_PROCUREMENT/REAL_USER',
  `source_ref`          VARCHAR(300)  DEFAULT NULL,
  `source_url`          VARCHAR(500)  DEFAULT NULL,
  `requirement`         VARCHAR(1500) NOT NULL,
  `system_response`     VARCHAR(1500) DEFAULT NULL,
  `status`              VARCHAR(32)   NOT NULL DEFAULT 'OPEN',
  `verification_status` VARCHAR(64)   NOT NULL DEFAULT 'PUBLIC_DERIVED_PENDING_USER_CONFIRMATION',
  `proposed_by`         VARCHAR(64)   DEFAULT NULL,
  `confirmed_by`        VARCHAR(64)   DEFAULT NULL,
  `confirmed_at`        DATETIME      DEFAULT NULL,
  `evidence_ref`        VARCHAR(300)  DEFAULT NULL COMMENT '书面证据/会议纪要/邮件归档号',
  `owner`               VARCHAR(64)   DEFAULT NULL,
  `due_date`            DATE          DEFAULT NULL,
  `create_time`         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_compliance_no` (`requirement_no`),
  KEY `idx_compliance_source` (`source_type`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='合规需求登记（含证据门槛）';

-- 公开法规推导项：均待本校实际使用方确认，不计作真实用户需求。
INSERT INTO `pi_compliance_requirement`
(`requirement_no`,`title`,`source_type`,`source_ref`,`source_url`,`requirement`,`system_response`,`status`,`verification_status`,`owner`) VALUES
('CR-PUB-001','网络日志留存不少于六个月','PUBLIC_REGULATION',
 '《中华人民共和国网络安全法》第二十三条（2025年修正）',
 'https://www.cac.gov.cn/2025-12/29/c_1768735112911946.htm',
 '采取监测、记录网络运行状态和网络安全事件的技术措施，并按规定留存相关网络日志不少于六个月。',
 '全量审计记录登录、退出、读写、越权、导入导出及操作结果；默认保留365天，仅管理员只读查询，敏感字段脱敏。',
 'SATISFIED','PUBLIC_DERIVED_PENDING_USER_CONFIRMATION','系统管理员'),
('CR-PUB-002','记录用户登录退出时间、账号与来源地址','PUBLIC_REGULATION',
 '《互联网安全保护技术措施规定》第七条、第十三条',
 'https://www.gov.cn/zhengce/2021-12/25/content_5712918.htm',
 '记录并留存用户登录和退出时间、账号、互联网地址或域名、系统维护日志，记录备份至少保存六十天。',
 '登录/退出、来源IP、账号、角色、请求路径、状态码与耗时均写入审计表；保留期高于六十天要求。',
 'SATISFIED','PUBLIC_DERIVED_PENDING_USER_CONFIRMATION','系统管理员'),
('CR-PUB-003','计量数据缺失、错误或不可用时应补采并保留溯源','PUBLIC_REGULATION',
 '《电力市场计量结算基本规则》第二十四条至第二十六条',
 'https://obor.nea.gov.cn/ewebeditor/uploadfile/20250807142657488.pdf',
 '计量数据应准确、完整、及时；发生缺失、错误或不可用时，应开展消缺、补采或按规则补全，不能静默用估算值替代。',
 '历史电量优先采用电表累计值，缺少累计值时才用功率积分；断点不插值，输出覆盖率、基线缺失、表计清零与可信标记；演示模型数据禁止进入计算。',
 'PARTIAL','PUBLIC_DERIVED_PENDING_USER_CONFIRMATION','运维负责人'),
('CR-PUB-004','私有巡检照片采用限时授权访问','PUBLIC_PROCUREMENT',
 '华为云 OBS 安全配置建议：使用临时 URL 分享私有对象',
 'https://support.huaweicloud.com/intl/zh-cn/bestpractice-obs/obs_05_2100.html',
 '私有桶对象不应长期公开；分享链接应设置有效期，过期自动失效，避免照片长期暴露。',
 '上传照片不再通过匿名静态目录访问，统一使用 HMAC-SHA256 限时签名 URL；签名绑定路径与过期时间，默认30分钟。',
 'SATISFIED','PUBLIC_DERIVED_PENDING_USER_CONFIRMATION','系统管理员');

-- -------------------------------------------------------------
-- 12. 站内通知与交接班双签
-- -------------------------------------------------------------
DROP TABLE IF EXISTS `pi_notification`;
CREATE TABLE `pi_notification` (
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

DROP TABLE IF EXISTS `pi_shift_handover`;
CREATE TABLE `pi_shift_handover` (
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

-- =============================================================
-- 校验
-- =============================================================
SELECT 'pi_user' AS table_name, COUNT(*) AS row_cnt FROM `pi_user`
UNION ALL SELECT 'pi_device', COUNT(*) FROM `pi_device`
UNION ALL SELECT 'pi_inspection_task', COUNT(*) FROM `pi_inspection_task`
UNION ALL SELECT 'pi_defect', COUNT(*) FROM `pi_defect`
UNION ALL SELECT 'pi_work_order', COUNT(*) FROM `pi_work_order`
UNION ALL SELECT 'pi_feedback', COUNT(*) FROM `pi_feedback`;
