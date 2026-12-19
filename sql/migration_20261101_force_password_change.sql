-- 管理员重置密码后，首次登录必须修改临时密码。
USE `power_insight`;

ALTER TABLE `pi_user`
  ADD COLUMN `must_change_password` TINYINT(1) NOT NULL DEFAULT 0
    COMMENT '管理员重置后强制改密' AFTER `password_changed_at`;