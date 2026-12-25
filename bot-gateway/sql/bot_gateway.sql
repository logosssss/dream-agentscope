-- Koishi bot-gateway 独立 MySQL schema：只存通道可靠投递状态，不存 Dream-SaaS 业务数据。
CREATE DATABASE IF NOT EXISTS bot_gateway
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE bot_gateway;

CREATE TABLE dream_bot_inbound (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  bot_id           VARCHAR(64)  NOT NULL,
  platform         VARCHAR(32)  NOT NULL,
  self_id          VARCHAR(128) NOT NULL,
  external_msg_id  VARCHAR(512) NOT NULL,
  external_user_id VARCHAR(128) NOT NULL,
  external_chat_id VARCHAR(128) NOT NULL,
  chat_type        VARCHAR(16)  NOT NULL COMMENT 'single / group',
  mentioned        TINYINT(1)   NOT NULL DEFAULT 0,
  content          TEXT         NOT NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PROCESSING/DONE/DEAD',
  attempts         INT          NOT NULL DEFAULT 0,
  next_attempt_at  DATETIME(3)  NULL,
  error_code       VARCHAR(64)  NULL,
  created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_gateway_inbound (bot_id, external_msg_id),
  KEY idx_gateway_inbound_due (status, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE dream_bot_outbound (
  id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  inbound_id               BIGINT UNSIGNED NULL,
  source_key               VARCHAR(128) NULL COMMENT '主动推送批次键（push-<uuid>）；被动回复为 NULL',
  bot_id                   VARCHAR(64)  NOT NULL,
  platform                 VARCHAR(32)  NOT NULL,
  self_id                  VARCHAR(128) NOT NULL,
  channel_id               VARCHAR(128) NOT NULL,
  chat_type                VARCHAR(16)  NOT NULL DEFAULT 'single' COMMENT 'single / group',
  reply_to_external_msg_id VARCHAR(512) NULL,
  part_no                  INT          NOT NULL DEFAULT 1,
  content                  TEXT         NOT NULL,
  status                   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PROCESSING/SENT/DEAD',
  attempts                 INT          NOT NULL DEFAULT 0,
  next_attempt_at          DATETIME(3)  NULL,
  error_code               VARCHAR(64)  NULL,
  sent_at                  DATETIME(3)  NULL,
  created_at               DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at               DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_gateway_outbound_part (inbound_id, part_no),
  UNIQUE KEY uk_gateway_outbound_source (source_key, part_no),
  KEY idx_gateway_outbound_due (status, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
