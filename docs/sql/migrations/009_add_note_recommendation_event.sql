-- 009: 笔记实时推荐的行为采集与特征计算
--
-- 记录用户对「笔记灵感 / 实时推荐」的操作：曝光、查看、添加、换一批。
-- 只保存建议片段与目标小节，不保存整篇笔记正文；供后续按用户聚合插入偏好，
-- 把行为反馈喂回下一次推荐（特征实时计算）。
-- 用法：mysql -uroot -p memo < docs/sql/migrations/009_add_note_recommendation_event.sql
-- 幂等：重复执行不会报错，也不会改动已有行。

CREATE TABLE IF NOT EXISTS `note_recommendation_event` (
  `id`              BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`         BIGINT       NOT NULL COMMENT '触发用户',
  `note_id`         BIGINT       DEFAULT NULL COMMENT '正在编辑的笔记；新建未保存时为 NULL',
  `section`         VARCHAR(255) NOT NULL DEFAULT '' COMMENT '建议目标小节；空串表示笔记末尾',
  `suggestion_text` VARCHAR(500) NOT NULL DEFAULT '' COMMENT '建议片段（行为对应的建议标识）',
  `action`          VARCHAR(16)  NOT NULL COMMENT 'SHOWN 曝光 / VIEWED 查看 / INSERTED 添加 / REFRESH 换一批',
  `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_rec_event_user_action` (`user_id`, `action`, `created_at`),
  KEY `idx_rec_event_user_time` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='推荐行为事件';
