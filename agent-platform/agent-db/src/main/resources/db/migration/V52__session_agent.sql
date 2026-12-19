-- 会话归属到 Agent：同一用户在不同 Agent 下的会话列表互不混入。
-- 老数据都是搭子的会话，用默认值回填 companion-v1。
ALTER TABLE agent_session_meta
  ADD COLUMN agent_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL DEFAULT 'companion-v1' COMMENT '会话所属 Agent' AFTER user_id,
  ADD KEY idx_owner_agent_active (tenant_id, user_id, agent_id, last_active_at);
