package com.aireview.service;

import com.aireview.dto.AskMessageRequest;
import com.aireview.dto.AskQuestionRequest;
import com.aireview.dto.AskRagRequest;
import com.aireview.dto.AskResultVO;
import com.aireview.dto.ChatMessagePageVO;
import com.aireview.dto.ChatSessionVO;
import com.aireview.dto.CreateChatSessionRequest;
import com.aireview.dto.UpdateChatSessionRequest;
import java.util.List;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 问答会话与提问。所有登录用户均可使用，会话按 user_id 隔离。 */
public interface ChatService {

    /** 会话列表；keyword 非空时按标题或消息正文模糊搜索。 */
    List<ChatSessionVO> list(String keyword);

    ChatSessionVO create(CreateChatSessionRequest request);

    /** 改名和/或更新范围；为 null 的字段不改动。 */
    ChatSessionVO update(Long sessionId, UpdateChatSessionRequest request);

    ChatMessagePageVO messages(Long sessionId);

    void delete(Long sessionId);

    /** 统一提问入口：有范围走 RAG，无范围走普通聊天。 */
    AskResultVO ask(Long sessionId, AskMessageRequest request);

    /**
     * 流式提问：用户消息先落库并立即推送，AI 正文逐段推送，结束后再落库并推送 done。
     * userId 显式传入：异步线程拿不到请求线程的 UserContext。
     */
    void askStream(Long sessionId, AskMessageRequest request, Long userId, SseEmitter emitter);

    /** 兼容旧接口：普通聊天提问。 */
    AskResultVO askChat(Long sessionId, AskQuestionRequest request);

    /** 兼容旧接口：RAG 提问。 */
    AskResultVO askRag(Long sessionId, AskRagRequest request);

    /** 增加上下文：调大提问时带入的历史轮数。 */
    ChatSessionVO increaseContext(Long sessionId);

    /** 压缩上下文：把历史对话交给模型摘要，保留少量最近原文。 */
    ChatSessionVO compressContext(Long sessionId, String modelId);
}
