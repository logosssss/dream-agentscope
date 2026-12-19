-- 知识检索详情：每次 knowledge_search 调用一行，随 /rag 实时展示并在历史会话回放。
CREATE TABLE kb_retrieval_trace (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  run_id       VARCHAR(128)    COLLATE utf8mb4_bin NOT NULL COMMENT '这一轮的运行标识',
  session_id   VARCHAR(128)    COLLATE utf8mb4_bin NOT NULL COMMENT '会话',
  tenant_id    VARCHAR(64)     COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '租户。空串表示没有租户',
  user_id      VARCHAR(128)    COLLATE utf8mb4_bin NOT NULL COMMENT '提问用户',
  agent_id     VARCHAR(64)     COLLATE utf8mb4_bin NOT NULL COMMENT '调用方 Agent',
  call_no      INT UNSIGNED    NOT NULL COMMENT '本轮内第几次知识检索，从 1 起',
  query_text   VARCHAR(1024)   NOT NULL COMMENT '检索查询词',
  degraded     TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '向量路不可用、降级纯全文',
  elapsed_ms   BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '本次检索耗时毫秒',
  hit_count    INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT '最终命中数',
  hits_json    JSON            NOT NULL COMMENT '命中列表：标题/切块/路径/向量相似度/rerank 分数',
  created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_run (run_id),
  KEY idx_owner_session (tenant_id, user_id, session_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='接入层：知识检索详情';
