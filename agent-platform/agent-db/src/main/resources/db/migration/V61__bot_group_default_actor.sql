-- 群白名单默认归因用户：AGENT 群生成定时任务未指定归因用户时回退到这里；额度/用量记在该绑定用户。
ALTER TABLE bot_group
  ADD COLUMN default_actor_external_user_id VARCHAR(128) COLLATE utf8mb4_bin NULL
    COMMENT '群生成默认归因用户 externalUserId（已绑定该 Bot）' AFTER name;
