-- Issue #16: 为用户密码增加 BCrypt 加密标记
-- 注意：执行前请备份数据库，并在部署新代码前执行一次

ALTER TABLE `user`
    ADD COLUMN `is_encrypted` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '密码是否已使用 BCrypt 加密' AFTER `password`;

-- 现有创建/重置密码流程可能已经写入 BCrypt 哈希，先将其标记为已加密；
-- 其余默认值 0 表示旧明文密码，可在首次成功登录时自动升级。
UPDATE `user`
SET `is_encrypted` = 1
WHERE `password` REGEXP '^\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53}$';
