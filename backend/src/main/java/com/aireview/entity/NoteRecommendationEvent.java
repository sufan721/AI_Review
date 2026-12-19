package com.aireview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

/**
 * 笔记实时推荐的行为事件：记录推荐被曝光、查看、添加、换一批等用户反馈。
 *
 * <p>只保存建议片段与目标小节，不保存整篇笔记正文；由
 * {@code NoteRecommendationFeedbackService} 写入并聚合为用户的插入偏好（特征实时计算）。
 */
@Data
@TableName("note_recommendation_event")
public class NoteRecommendationEvent {
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 触发时正在编辑的笔记；新建未保存时为 null。 */
    private Long noteId;

    /** 建议目标小节标题；空串表示「笔记末尾」。 */
    private String section;

    /** 建议片段本身（行为对应的建议标识），截断存储。 */
    private String suggestionText;

    /** SHOWN 曝光 / VIEWED 查看详情 / INSERTED 添加 / REFRESH 换一批。 */
    private String action;

    private LocalDateTime createdAt;
}
