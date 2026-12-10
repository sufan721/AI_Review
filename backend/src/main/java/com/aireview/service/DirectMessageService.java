package com.aireview.service;

import com.aireview.dto.ConversationVO;
import com.aireview.dto.MessageVO;
import java.util.List;

/** 人↔人实时聊天：会话、消息与未读。 */
public interface DirectMessageService {

    /** 当前用户的会话列表（含对方信息、最新消息预览、未读数），按更新时间倒序。 */
    List<ConversationVO> list();

    /** 发起/复用与指定用户的一对一会话。 */
    ConversationVO create(Long peerId);

    /** 拉取会话消息历史，并把该会话标记为已读。 */
    List<MessageVO> messages(Long conversationId);

    /** 发送消息，并实时推送给会话内其他成员。 */
    MessageVO send(Long conversationId, String content);
}
