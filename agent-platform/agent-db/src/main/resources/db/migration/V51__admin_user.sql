-- 管理端管理员账号与会话。替代"只有机器令牌"的状态：浏览器必须登录后才认。
-- 会话只存令牌摘要，明文令牌只在登录响应里出现一次，不落库。
CREATE TABLE admin_user (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  username             VARCHAR(64)     COLLATE utf8mb4_bin NOT NULL COMMENT '登录名',
  password_hash        VARCHAR(256)    NOT NULL COMMENT 'pbkdf2$迭代$盐$哈希。不存明文',
  display_name         VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '显示名',
  role                 VARCHAR(32)     NOT NULL DEFAULT 'ADMIN' COMMENT 'SUPER_ADMIN / ADMIN / VIEWER',
  enabled              TINYINT(1)      NOT NULL DEFAULT 1 COMMENT '1 可登录',
  must_change_password TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '1 首次登录后要求改密',
  last_login_at        DATETIME(3)     NULL COMMENT '上次登录成功时间',
  created_at           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                       ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_admin_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='管理端：管理员账号';

CREATE TABLE admin_session (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  token_hash CHAR(64)        COLLATE utf8mb4_bin NOT NULL COMMENT '令牌的 SHA-256 十六进制。不存明文',
  user_id    BIGINT UNSIGNED NOT NULL COMMENT 'admin_user.id',
  client_ip  VARCHAR(45)     NULL COMMENT '登录来源地址',
  expires_at DATETIME(3)     NOT NULL COMMENT '过期时间',
  revoked    TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '1 已登出或已作废',
  created_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_admin_session_token (token_hash),
  KEY idx_admin_session_user (user_id, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='管理端：登录会话';
