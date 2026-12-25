-- AGENT 模式支持群聊：群级会话/记忆走群 principal，额度/用量归因到指定已绑定用户。
ALTER TABLE bot_push_schedule
  ADD COLUMN actor_external_user_id VARCHAR(128) COLLATE utf8mb4_bin NULL
    COMMENT 'AGENT 群推送归因用户 externalUserId（单聊可空，自动用目标用户）' AFTER prompt;
