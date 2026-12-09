-- 007: 问答会话上下文相关列（既有实例升级）
--
-- schema.sql 已包含这三列，全新库无需执行本脚本。
-- 未执行时 GET /api/chat/sessions 会报
--   Unknown column 'first_message_at' in 'field list' → 500「服务器内部错误」。
--
-- 用法：mysql -uroot -p memo < docs/sql/migrations/007_add_chat_session_context.sql
-- 幂等：逐列判断，已存在的列不会重复添加，可安全重复执行。
-- 注意：执行时必须指定库名（脚本依赖 DATABASE()）；列顺序与 schema.sql 保持一致。

SET @has_first_message_at := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'chat_session' AND column_name = 'first_message_at');
SET @ddl := IF(@has_first_message_at > 0, 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `first_message_at` DATETIME DEFAULT NULL COMMENT ''首条用户消息的发送时间；为空表示尚未提问'' AFTER `selected_scope`');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_context_turns := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'chat_session' AND column_name = 'context_turns');
SET @ddl := IF(@has_context_turns > 0, 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `context_turns` INT NOT NULL DEFAULT 3 COMMENT ''提问时带入的最近对话轮数'' AFTER `first_message_at`');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_context_summary := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'chat_session' AND column_name = 'context_summary');
SET @ddl := IF(@has_context_summary > 0, 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `context_summary` TEXT DEFAULT NULL COMMENT ''压缩后的历史对话摘要'' AFTER `context_turns`');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
