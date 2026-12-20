// 消息--后端：私信会话、未读状态、历史消息与发送接口。
package com.aireview.controller;

import com.aireview.common.Result;
import com.aireview.dto.ConversationVO;
import com.aireview.dto.CreateConversationRequest;
import com.aireview.dto.MessageVO;
import com.aireview.dto.SendMessageRequest;
import com.aireview.service.DirectMessageService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 人↔人实时聊天：会话与消息。 */
@RestController
@RequestMapping("/api/conversations")
public class DirectMessageController {
    private final DirectMessageService directMessageService;

    public DirectMessageController(DirectMessageService directMessageService) {
        this.directMessageService = directMessageService;
    }

    @GetMapping
    public Result<List<ConversationVO>> list() {
        return Result.ok(directMessageService.list());
    }

    @PostMapping
    public Result<ConversationVO> create(@Valid @RequestBody CreateConversationRequest request) {
        return Result.ok(directMessageService.create(request.userId()));
    }

    @GetMapping("/{id}/messages")
    public Result<List<MessageVO>> messages(@PathVariable Long id) {
        return Result.ok(directMessageService.messages(id));
    }

    @PostMapping("/{id}/messages")
    public Result<MessageVO> send(@PathVariable Long id, @Valid @RequestBody SendMessageRequest request) {
        return Result.ok(directMessageService.send(id, request.content()));
    }
}
