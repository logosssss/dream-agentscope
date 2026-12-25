-- 定时推送支持 AGENT 模式：保存提示词，到点调 companion 生成个性化内容后再主动推送（第一版仅单聊绑定用户）。
ALTER TABLE bot_push_schedule
  ADD COLUMN mode VARCHAR(16) NOT NULL DEFAULT 'FIXED' COMMENT 'FIXED / AGENT' AFTER content;

ALTER TABLE bot_push_schedule
  ADD COLUMN prompt TEXT NULL COMMENT 'AGENT 模式提示词' AFTER mode;
