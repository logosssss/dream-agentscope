-- 管理端主动推送流水：手动/定时/重试每次调 Koishi 推送入口都记一行；实际出站状态按 push_key 查 Koishi。
CREATE TABLE bot_push_log (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  push_key      VARCHAR(128)  COLLATE utf8mb4_bin NULL COMMENT 'Koishi outbox source_key',
  bot_id        VARCHAR(64)   COLLATE utf8mb4_bin NOT NULL,
  tenant_id     VARCHAR(64)   COLLATE utf8mb4_bin NULL,
  target_type   VARCHAR(16)   NOT NULL COMMENT 'single / group',
  target_id     VARCHAR(128)  COLLATE utf8mb4_bin NOT NULL,
  content       TEXT          NOT NULL,
  source        VARCHAR(16)   NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL / SCHEDULE / RETRY',
  schedule_id   VARCHAR(64)   COLLATE utf8mb4_bin NULL,
  accepted      TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '1=Koishi 已接收并写入 outbox',
  status        VARCHAR(16)   NOT NULL DEFAULT 'FAILED' COMMENT 'ACCEPTED / FAILED',
  error_message VARCHAR(255)  NULL,
  created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_bot_push_log_created (created_at),
  KEY idx_bot_push_log_push_key (push_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='主动推送调用流水（Dream-SaaS 侧）';
