package com.aireview.mapper;

import com.aireview.entity.ConversationMember;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface ConversationMemberMapper extends BaseMapper<ConversationMember> {
    @Update("UPDATE conversation_member SET last_read_message_id = #{messageId} "
        + "WHERE id = #{memberId} AND last_read_message_id < #{messageId}")
    int advanceRead(@Param("memberId") Long memberId, @Param("messageId") Long messageId);
}
