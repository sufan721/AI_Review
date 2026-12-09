package com.aireview.dto;

import com.aireview.index.QwenTextModelClient.Message;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 知识库问答请求。history 为可选的历史对话上下文。 */
public record KnowledgeBaseAskRequest(
    @NotBlank(message = "问题不能为空")
    @Size(max = 2000, message = "问题不能超过 2000 个字符")
    String question,
    String modelId,
    List<Message> history,
    String contextSummary
) {
    public KnowledgeBaseAskRequest(String question) {
        this(question, null);
    }

    public KnowledgeBaseAskRequest(String question, String modelId) {
        this(question, modelId, List.of(), null);
    }
}
