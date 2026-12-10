-- 人↔人实时聊天：会话 / 会话成员 / 消息
-- 与 AI 问答的 chat_session / chat_message 完全独立。

CREATE TABLE IF NOT EXISTS `conversation` (
  `id`         BIGINT      NOT NULL AUTO_INCREMENT,
  `type`       VARCHAR(16) NOT NULL DEFAULT 'DIRECT' COMMENT '会话类型：DIRECT=一对一',
  `direct_key` VARCHAR(64) DEFAULT NULL COMMENT '一对一专用键：minId_maxId，唯一',
  `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation_direct_key` (`direct_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天会话';

CREATE TABLE IF NOT EXISTS `conversation_member` (
  `id`                   BIGINT   NOT NULL AUTO_INCREMENT,
  `conversation_id`      BIGINT   NOT NULL COMMENT '所属会话',
  `user_id`              BIGINT   NOT NULL COMMENT '成员用户',
  `last_read_message_id` BIGINT   NOT NULL DEFAULT 0 COMMENT '最后已读消息 id；未读数 = 该会话中 id 更大的消息数',
  `created_at`           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation_member` (`conversation_id`, `user_id`),
  KEY `idx_member_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会话成员';

CREATE TABLE IF NOT EXISTS `conversation_message` (
  `id`              BIGINT   NOT NULL AUTO_INCREMENT,
  `conversation_id` BIGINT   NOT NULL COMMENT '所属会话',
  `sender_id`       BIGINT   NOT NULL COMMENT '发送者',
  `content`         TEXT     NOT NULL COMMENT '消息正文',
  `created_at`      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_message_conversation` (`conversation_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天消息';
