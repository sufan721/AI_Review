package com.aireview.controller;

import com.aireview.common.Result;
import com.aireview.dto.AskMessageRequest;
import com.aireview.dto.AskQuestionRequest;
import com.aireview.dto.AskResultVO;
import com.aireview.dto.ChatMessagePageVO;
import com.aireview.dto.ChatSessionVO;
import com.aireview.dto.CreateChatSessionRequest;
import com.aireview.dto.UpdateChatSessionRequest;
import com.aireview.service.ChatService;
import com.aireview.util.UserContext;
import com.aireview.logging.OperationLog;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** AI对话--后端、知识库问答--后端：普通聊天与知识库问答共用会话接口。 */
@RestController
@RequestMapping("/api/chat/sessions")
public class ChatController {
    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping
    public Result<List<ChatSessionVO>> list(@RequestParam(required = false) String keyword) {
        return Result.ok(chatService.list(keyword));
    }

    @PostMapping
    @OperationLog(module = "问答", action = "新建会话")
    public Result<ChatSessionVO> create(@Valid @RequestBody CreateChatSessionRequest request) {
        return Result.ok(chatService.create(request));
    }

    @PatchMapping("/{id}")
    @OperationLog(module = "问答", action = "重命名会话")
    public Result<ChatSessionVO> update(@PathVariable Long id,
        @RequestBody UpdateChatSessionRequest request) {
        return Result.ok(chatService.update(id, request));
    }

    @GetMapping("/{id}/messages")
    public Result<ChatMessagePageVO> messages(@PathVariable Long id) {
        return Result.ok(chatService.messages(id));
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "问答", action = "删除会话")
    public Result<Void> delete(@PathVariable Long id) {
        chatService.delete(id);
        return Result.ok(null);
    }

    /** 统一提问：请求体带 selectedScope 走 RAG，不带则普通聊天。 */
    @PostMapping("/{id}/messages")
    @OperationLog(module = "问答", action = "提问")
    public Result<AskResultVO> ask(@PathVariable Long id,
        @Valid @RequestBody AskMessageRequest request) {
        return Result.ok(chatService.ask(id, request));
    }

    /**
     * 流式提问：SSE 依次推送 user（用户消息）、citations（引用）、delta（正文片段）、
     * done（完整消息与会话）或 error。用户消息即时上屏，AI 正文一段段渲染。
     */
    @PostMapping(value = "/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @OperationLog(module = "问答", action = "提问（流式）")
    public SseEmitter askStream(@PathVariable Long id,
        @Valid @RequestBody AskMessageRequest request) {
        Long userId = UserContext.require();
        SseEmitter emitter = new SseEmitter(5 * 60 * 1000L);
        chatService.askStream(id, request, userId, emitter);
        return emitter;
    }

    /** 兼容旧客户端：普通聊天提问。 */
    @PostMapping("/{id}/ask-chat")
    @OperationLog(module = "问答", action = "普通聊天")
    public Result<AskResultVO> askChat(@PathVariable Long id,
        @Valid @RequestBody AskQuestionRequest request) {
        return Result.ok(chatService.askChat(id, request));
    }

    /** 增加上下文：调大提问时带入的历史对话轮数。 */
    @PostMapping("/{id}/context/increase")
    public Result<ChatSessionVO> increaseContext(@PathVariable Long id) {
        return Result.ok(chatService.increaseContext(id));
    }

    /** 压缩上下文：把历史对话交给模型摘要。可选 modelId 指定文本模型。 */
    @PostMapping("/{id}/context/compress")
    @OperationLog(module = "问答", action = "压缩上下文")
    public Result<ChatSessionVO> compressContext(@PathVariable Long id,
        @RequestBody(required = false) CompressContextRequest request) {
        String modelId = request == null ? null : request.modelId();
        return Result.ok(chatService.compressContext(id, modelId));
    }

    public record CompressContextRequest(String modelId) {
    }
}
