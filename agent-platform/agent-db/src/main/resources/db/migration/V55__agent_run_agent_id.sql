-- 运行记录归属到 Agent：companion-v1 / rag-v1 / echo-v1 等。
-- 老运行默认归到主产品 companion-v1（与 V52 会话归属的默认一致）。
ALTER TABLE agent_run
    ADD COLUMN agent_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL DEFAULT 'companion-v1'
        COMMENT '这次运行所属 Agent' AFTER session_id,
    ADD KEY idx_agent_id (agent_id);
