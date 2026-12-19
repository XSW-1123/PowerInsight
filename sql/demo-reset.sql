-- =============================================================
-- 演示数据一键复位（demo-reset.sql）
-- 用途：回归/压测/演示后，将缺陷、工单、巡检任务三张业务表
--       恢复到种子演示状态（日期按当前时间动态生成 + 时分秒抖动）。
-- 用法：mysql -uroot -p power_insight < sql/demo-reset.sql
-- 注意：会清空三张表的全部现有数据，仅用于演示环境。
--       文件必须保存为 UTF-8 编码。
-- =============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE TABLE `pi_work_order`;
TRUNCATE TABLE `pi_defect`;
TRUNCATE TABLE `pi_inspection_task`;
SET FOREIGN_KEY_CHECKS = 1;

-- 巡检任务种子（与 schema.sql 一致）
INSERT INTO `pi_inspection_task`
(`task_no`,`device_id`,`plan_date`,`assignee`,`status`,`checklist`,`start_time`,`end_time`,`remark`) VALUES
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 10 DAY,'%Y%m%d'),'-001'),1,DATE(NOW()-INTERVAL 10 DAY),'张巡检','FINISHED','["检查温升","检查声音","检查连接部位","记录读数"]',NOW()-INTERVAL 10 DAY - INTERVAL 15 HOUR,NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR - INTERVAL 35 MINUTE,'一切正常'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 10 DAY,'%Y%m%d'),'-002'),4,DATE(NOW()-INTERVAL 10 DAY),'张巡检','FINISHED','["接地刀闸位置","机构箱检查","外观检查"]',NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR - INTERVAL 20 MINUTE,NOW()-INTERVAL 10 DAY - INTERVAL 14 HOUR,'发现接地刀闸位置异常'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 6 DAY,'%Y%m%d'),'-001'),2,DATE(NOW()-INTERVAL 6 DAY),'张巡检','FINISHED','["红外测温","检查B相温升","检查通风"]',NOW()-INTERVAL 6 DAY - INTERVAL 9 HOUR - INTERVAL 40 MINUTE,NOW()-INTERVAL 6 DAY - INTERVAL 9 HOUR - INTERVAL 5 MINUTE,'B 相温升略高，持续关注'),
(CONCAT('IT-',DATE_FORMAT(NOW()-INTERVAL 1 DAY,'%Y%m%d'),'-001'),7,DATE(NOW()-INTERVAL 1 DAY),'张巡检','RUNNING','["读取有功/无功","检查三相电流平衡"]',NOW()-INTERVAL 1 DAY - INTERVAL 10 HOUR,NULL,'正在现场记录读数');

-- 缺陷种子（日期动态生成 + 时分秒抖动，避免「同一秒批量产生」的穿帮感）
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

-- 工单种子（与缺陷 id 1/2/3/4/6/9/12 联动，含完整闭环样本，创建时间带分钟抖动）
INSERT INTO `pi_work_order`
(`order_no`,`defect_id`,`device_id`,`title`,`content`,`assignee`,`priority`,`status`,`create_time`,`assign_time`,`finish_time`,`accept_time`) VALUES
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 26 DAY,'%Y%m%d'),'-001'),1,7,'教学楼1号变压器母排除锈','打磨低压侧母排锈蚀部位并补涂防锈漆','李维修','MIDDLE','CLOSED',NOW()-INTERVAL 26 DAY - INTERVAL 2 HOUR - INTERVAL 13 MINUTE,NOW()-INTERVAL 26 DAY,NOW()-INTERVAL 25 DAY,NOW()-INTERVAL 24 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 22 DAY,'%Y%m%d'),'-001'),2,9,'直流屏柜门铰链除锈润滑','铰链除锈并涂抹润滑防锈油','李维修','LOW','CLOSED',NOW()-INTERVAL 22 DAY - INTERVAL 4 HOUR - INTERVAL 47 MINUTE,NOW()-INTERVAL 22 DAY,NOW()-INTERVAL 21 DAY,NOW()-INTERVAL 21 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 18 DAY,'%Y%m%d'),'-001'),3,6,'智能电表B相读数波动排查','排查三相负荷分配与互感器接线','李维修','MIDDLE','CLOSED',NOW()-INTERVAL 18 DAY - INTERVAL 6 HOUR - INTERVAL 22 MINUTE,NOW()-INTERVAL 18 DAY,NOW()-INTERVAL 17 DAY,NOW()-INTERVAL 16 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 14 DAY,'%Y%m%d'),'-001'),4,3,'检修1号高压开关柜机械连锁','停电检修连锁机构，试验合格后投运','李维修','HIGH','CLOSED',NOW()-INTERVAL 14 DAY - INTERVAL 3 HOUR - INTERVAL 51 MINUTE,NOW()-INTERVAL 14 DAY,NOW()-INTERVAL 12 DAY,NOW()-INTERVAL 11 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 9 DAY,'%Y%m%d'),'-001'),6,8,'蓄电池柜渗油检查','检查油渍来源，必要时停运更换','李维修','HIGH','CLOSED',NOW()-INTERVAL 9 DAY - INTERVAL 7 HOUR - INTERVAL 8 MINUTE,NOW()-INTERVAL 9 DAY,NOW()-INTERVAL 8 DAY,NOW()-INTERVAL 8 DAY),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 5 DAY,'%Y%m%d'),'-001'),9,4,'处理2号高压开关柜接地刀闸位置异常','停电确认接地刀闸位置，检修机械连锁机构','李维修','URGENT','HANDLING',NOW()-INTERVAL 5 DAY - INTERVAL 5 HOUR - INTERVAL 36 MINUTE,NOW()-INTERVAL 5 DAY,NULL,NULL),
(CONCAT('WO-',DATE_FORMAT(NOW()-INTERVAL 3 DAY,'%Y%m%d'),'-001'),12,1,'变压器外壳除锈防腐','对外壳锈蚀部位除锈并补涂防锈漆','李维修','MIDDLE','ASSIGNED',NOW()-INTERVAL 3 DAY - INTERVAL 4 HOUR - INTERVAL 19 MINUTE,NOW()-INTERVAL 3 DAY,NULL,NULL);

SELECT 'pi_inspection_task' AS table_name, COUNT(*) AS row_cnt FROM `pi_inspection_task`
UNION ALL SELECT 'pi_defect', COUNT(*) FROM `pi_defect`
UNION ALL SELECT 'pi_work_order', COUNT(*) FROM `pi_work_order`;
