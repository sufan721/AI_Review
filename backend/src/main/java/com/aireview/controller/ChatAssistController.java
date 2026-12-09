package com.aireview.controller;

import com.aireview.common.BusinessException;
import com.aireview.common.Result;
import com.aireview.common.ResultCode;
import com.aireview.dto.ChatModelOption;
import com.aireview.index.IndexingException;
import com.aireview.index.ModelClientProvider;
import com.aireview.util.UserContext;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 问答辅助接口：远端 chat 模型列表（脱敏）、提示词增强与语音转写。所有登录用户可用。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatAssistController {

    private final ModelClientProvider modelClientProvider;

    public ChatAssistController(ModelClientProvider modelClientProvider) {
        this.modelClientProvider = modelClientProvider;
    }

    /**
     * 问答页 chat 模型列表：实时调用文本模型服务端的 {@code GET /models}，
     * 不再读 instance_setting.MODEL 里手填的模型名；返回值刻意不含 apiKey、baseUrl。
     * {@code refresh=true} 由用户点击「刷新模型」触发，跳过服务端缓存。
     */
    @GetMapping("/models")
    public Result<List<ChatModelOption>> models(
        @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        UserContext.require();
        try {
            return Result.ok(modelClientProvider.listChatModels(refresh));
        } catch (IndexingException exception) {
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, exception.getMessage());
        }
    }

    /** 增强提示词：按当前 chat 模型把用户输入改写为更清晰具体的提示词。 */
    @PostMapping("/enhance-prompt")
    public Result<EnhancePromptVO> enhancePrompt(@RequestBody EnhancePromptRequest request) {
        UserContext.require();
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "问题不能为空");
        }
        try {
            return Result.ok(new EnhancePromptVO(
                modelClientProvider.enhancePrompt(question, request.modelId())));
        } catch (IndexingException exception) {
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE,
                "AI 服务暂时不可用，请稍后重试");
        }
    }

    /** 语音转文字：接收浏览器录音，返回可直接填入输入框的文字。 */
    @PostMapping("/transcribe")
    public Result<TranscriptionVO> transcribe(@RequestParam("file") MultipartFile file,
        @RequestParam(value = "modelId", required = false) String modelId) {
        UserContext.require();
        if (file.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "录音文件为空");
        }
        if (file.getSize() > MAX_AUDIO_BYTES) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "录音文件不能超过 10MB");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            filename = "audio.webm";
        }
        try {
            return Result.ok(new TranscriptionVO(
                modelClientProvider.transcribe(file.getBytes(), filename, file.getContentType(), modelId)));
        } catch (IndexingException exception) {
            throw new BusinessException(ResultCode.UPSTREAM_UNAVAILABLE, "语音识别服务暂时不可用，请稍后重试");
        } catch (IOException exception) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "录音文件读取失败");
        }
    }

    private static final long MAX_AUDIO_BYTES = 10L * 1024 * 1024;

    public record EnhancePromptRequest(@NotBlank String question, String modelId) {}

    public record EnhancePromptVO(String enhanced) {}

    public record TranscriptionVO(String text) {}
}
