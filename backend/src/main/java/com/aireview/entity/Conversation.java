package com.aireview.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

/** 人↔人聊天会话。type=DIRECT 表示一对一；directKey 存「较小id_较大id」用于快速定位。 */
@Data
@TableName("conversation")
public class Conversation {
    @TableId(type = IdType.AUTO)
    private Long id;

    /** DIRECT */
    private String type;

    private String directKey;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
