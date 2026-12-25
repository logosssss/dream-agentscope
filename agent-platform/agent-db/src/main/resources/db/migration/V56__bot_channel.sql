-- 微信/企业微信/QQ Bot 业务接入：注册、绑定码、外部用户绑定、群白名单。
-- 通道协议与可靠投递（去重/outbox/重试）由 bot-gateway 的 Koishi 插件在独立 MySQL schema 管理。
CREATE TABLE bot_registry (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  bot_id      VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL COMMENT 'Bot 标识',
  tenant_id   VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL COMMENT '所属租户',
  channel     VARCHAR(32)  NOT NULL COMMENT 'wecom / wechat / qq',
  name        VARCHAR(128) NOT NULL COMMENT '展示名称',
  enabled     TINYINT(1)   NOT NULL DEFAULT 1,
  secret_ref  VARCHAR(128) NULL COMMENT '适配器→用户进程 HMAC 密钥的环境变量/系统属性引用名，不存明文',
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_bot_id (bot_id),
  KEY idx_bot_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Bot 注册表（平台密钥不进此表）';

CREATE TABLE bot_bind_code (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  code_hash   CHAR(64)     COLLATE utf8mb4_bin NOT NULL COMMENT '绑定码 SHA-256',
  tenant_id   VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  user_id     VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
  expires_at  DATETIME(3)  NOT NULL,
  used_at     DATETIME(3)  NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_bind_code_hash (code_hash),
  KEY idx_bind_code_user (tenant_id, user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='一次性 Bot 绑定码';

CREATE TABLE bot_user_binding (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  tenant_id        VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  channel          VARCHAR(32)  NOT NULL,
  bot_id           VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  external_user_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
  user_id          VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_bot_external_user (bot_id, external_user_id),
  KEY idx_binding_user (tenant_id, user_id),
  KEY idx_binding_bot (tenant_id, bot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Bot 外部用户 → 平台用户绑定';

CREATE TABLE bot_group (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  tenant_id         VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  channel           VARCHAR(32)  NOT NULL,
  bot_id            VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  external_group_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
  name              VARCHAR(128) NULL,
  enabled           TINYINT(1)   NOT NULL DEFAULT 0,
  created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_bot_group (bot_id, external_group_id),
  KEY idx_bot_group_tenant (tenant_id, bot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Bot 群白名单';
