package com.aireview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

/** 会话成员。lastReadMessageId 用于计算未读数：会话中 id 更大的消息即未读。 */
@Data
@TableName("conversation_member")
public class ConversationMember {
    @TableId(type = IdType.AUTO)
    private Long id;

    private Long conversationId;

    private Long userId;

    private Long lastReadMessageId;

    private LocalDateTime createdAt;
}
