package com.aireview.service;

import com.aireview.dto.KnowledgeBaseAskRequest;
import com.aireview.dto.KnowledgeBaseAskResponse;
import com.aireview.dto.KnowledgeBaseCitation;
import com.aireview.index.QwenTextModelClient.Message;
import java.util.List;

/** 知识库问答（RAG）：基于知识库内已索引资料检索并生成回答。 */
public interface KnowledgeBaseAskService {
    KnowledgeBaseAskResponse ask(Long knowledgeBaseId, KnowledgeBaseAskRequest request);

    /**
     * 只做鉴权、检索和提示词拼装，不调用文本模型。流式问答先拿上下文再流式生成，
     * 这样首屏能立刻把引用和用户消息发给前端，正文一段段推送。
     */
    Context prepare(Long knowledgeBaseId, KnowledgeBaseAskRequest request);

    /** 检索后的上下文：消息、系统提示、引用；无命中时 noHitAnswer 非空且无需再调模型。 */
    record Context(List<Message> messages, String systemPrompt,
        List<KnowledgeBaseCitation> citations, String noHitAnswer) {
    }
}
