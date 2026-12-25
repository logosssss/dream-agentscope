-- 管理端定时固定文本推送（主动触达）：Dream-SaaS 保存 cron/目标/文本，管理进程到点调 Koishi 推送入口。
CREATE TABLE bot_push_schedule (
  id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  schedule_id   VARCHAR(64)   COLLATE utf8mb4_bin NOT NULL COMMENT '推送计划标识',
  bot_id        VARCHAR(64)   COLLATE utf8mb4_bin NOT NULL,
  tenant_id     VARCHAR(64)   COLLATE utf8mb4_bin NOT NULL,
  target_type   VARCHAR(16)   NOT NULL COMMENT 'single / group',
  target_id     VARCHAR(128)  COLLATE utf8mb4_bin NOT NULL COMMENT 'externalUserId 或 externalGroupId',
  content       TEXT          NOT NULL COMMENT '固定推送文本',
  cron_expr     VARCHAR(128)  NOT NULL,
  timezone      VARCHAR(64)   NOT NULL DEFAULT 'Asia/Shanghai',
  enabled       TINYINT(1)    NOT NULL DEFAULT 1,
  next_fire_at  DATETIME(3)   NOT NULL COMMENT 'UTC',
  last_fire_at  DATETIME(3)   NULL COMMENT 'UTC',
  last_status   VARCHAR(16)   NULL COMMENT 'SUCCEEDED / FAILED',
  last_error    VARCHAR(128)  NULL,
  created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_bot_push_schedule_id (schedule_id),
  KEY idx_bot_push_due (enabled, next_fire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='定时固定文本主动推送计划';
