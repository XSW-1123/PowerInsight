-- =============================================================
-- 2026-10-31 安全治理、真实历史能耗与合规需求登记
-- 适用于已初始化数据库的增量升级；脚本可重复执行。
-- =============================================================

-- 1. 登录失败计数（账号键为 SHA-256，禁止保存明文账号）
CREATE TABLE IF NOT EXISTS `pi_login_attempt` (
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

-- 2. 全量安全审计（只追加；业务接口不提供修改/删除）
CREATE TABLE IF NOT EXISTS `pi_audit_log` (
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
  `request_body`  TEXT         DEFAULT NULL COMMENT '已脱敏的请求正文，不含密码/令牌',
  `duration_ms`   BIGINT       DEFAULT NULL,
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_created` (`created_at`),
  KEY `idx_audit_user` (`user_id`,`created_at`),
  KEY `idx_audit_event` (`event_type`,`created_at`),
  KEY `idx_audit_trace` (`trace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='安全审计日志（默认保留365天）';

-- 3. 合规需求登记：公开制度推导与真实用户要求严格分离
CREATE TABLE IF NOT EXISTS `pi_compliance_requirement` (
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
INSERT IGNORE INTO `pi_compliance_requirement`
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

-- 注意：不预置任何 REAL_USER 记录。真实使用方提出需求后，须由管理员录入
-- 提出人、确认人、书面证据编号，系统才会计入“真实用户需求”。