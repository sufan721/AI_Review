package com.aireview.mapper;

import com.aireview.entity.Conversation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface ConversationMapper extends BaseMapper<Conversation> {

    /** 有新消息时把会话 updated_at 置为当前时间，使其排到列表顶部。 */
    @Update("UPDATE conversation SET updated_at = NOW() WHERE id = #{id}")
    int touch(@Param("id") Long id);
}
