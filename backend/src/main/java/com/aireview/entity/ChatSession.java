package com.aireview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

/** 问答会话：chat=普通聊天，rag=知识库问答。按 user_id 隔离，所有登录用户均可创建。 */
@Data
@TableName("chat_session")
public class ChatSession {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** chat / rag */
    private String mode;
    private String title;
    /** RAG 范围快照（JSON 字符串），仅 rag 模式使用。 */
    private String selectedScope;
    /** 首条用户消息的发送时间；尚未提问时为空，用于列表展示与自动生成标题。 */
    private LocalDateTime firstMessageAt;
    /** 提问时带入的最近对话轮数（一问一答算一轮）；0 表示不带历史。 */
    private Integer contextTurns;
    /** 更早对话被压缩后的摘要，作为背景随每次提问带入。 */
    private String contextSummary;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
