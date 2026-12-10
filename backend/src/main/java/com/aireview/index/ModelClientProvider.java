package com.aireview.index;

import com.aireview.dto.ChatModelOption;
import com.aireview.dto.ModelConfig;
import com.aireview.dto.SttModel;
import com.aireview.dto.TtsModel;
import com.aireview.service.InstanceSettingService;
import com.aireview.service.impl.TokenUsageRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * 模型客户端提供者：每次调用都从 {@link InstanceSettingService} 读取最新的大模型配置，
 * 动态构造嵌入/文本客户端，从而让管理后台保存的配置立即生效，无需重启。
 *
 * <p>同时负责两件事：
 * <ul>
 *   <li>连通性测试：嵌入模型嵌一个词、文本模型回一条消息；</li>
 *   <li>Token 记账：文本模型调用成功后按场景记一条用量，供数字大屏统计。</li>
 * </ul>
 */
@Component
public class ModelClientProvider {

    /** 旧客户端传的固定 id；等价于「未选择」，回退到配置里的默认模型。 */
    private static final String LEGACY_DEFAULT_MODEL_ID = "default";
    private static final long MODEL_CACHE_TTL_MS = 60_000L;

    /** 普通聊天。 */
    public static final String SCENE_CHAT = "CHAT";
    /** 知识库问答（RAG）。 */
    public static final String SCENE_RAG = "RAG";
    /** 管理后台连通性测试。 */
    public static final String SCENE_TEST = "TEST";

    private final InstanceSettingService instanceSettingService;
    private final TokenUsageRecorder tokenUsageRecorder;
    private final ObjectMapper objectMapper;
    /** 远端模型清单缓存：key 为 baseUrl + apiKey 的摘要，不保存明文密钥。 */
    private final ConcurrentHashMap<String, ModelCacheEntry> modelCache = new ConcurrentHashMap<>();

    public ModelClientProvider(InstanceSettingService instanceSettingService,
        TokenUsageRecorder tokenUsageRecorder, ObjectMapper objectMapper) {
        this.instanceSettingService = instanceSettingService;
        this.tokenUsageRecorder = tokenUsageRecorder;
        this.objectMapper = objectMapper;
    }

    /**
     * 拉取文本模型服务端实际可用的模型清单（脱敏），供问答页下拉使用。
     *
     * <p>本地 {@code MODEL.text} 只提供 baseUrl / apiKey / 默认模型名，清单本身始终来自远端
     * {@code GET /models}。结果按配置做 60 秒缓存，避免每次打开下拉都打远端；
     * {@code refresh=true} 用于用户主动点击「刷新模型」。
     */
    public List<ChatModelOption> listChatModels() {
        return listChatModels(false);
    }

    public List<ChatModelOption> listChatModels(boolean refresh) {
        ModelConfig.ModelTarget target = instanceSettingService.getModel().text();
        assertAccountConfigured(target, "文本模型");
        String key = modelCacheKey(target.baseUrl(), target.apiKey());
        long now = System.currentTimeMillis();
        if (!refresh) {
            ModelCacheEntry cached = modelCache.get(key);
            if (cached != null && now - cached.fetchedAt() < MODEL_CACHE_TTL_MS) {
                return cached.options();
            }
        }
        List<String> ids;
        try {
            ids = new QwenTextModelClient(target.baseUrl(), target.apiKey(), "", objectMapper)
                .listModels();
        } catch (IndexingException exception) {
            throw new IndexingException("获取远端模型列表失败：" + exception.getMessage());
        }
        // 配置里的默认模型若仍在远端清单中，排到首位，保证前端默认高亮与实际调用一致。
        List<String> ordered = new ArrayList<>(ids);
        String configured = target.model() == null ? "" : target.model().trim();
        if (!configured.isEmpty() && ordered.removeIf(configured::equals)) {
            ordered.add(0, configured);
        }
        List<ChatModelOption> options = ChatModelOption.fromRemoteIds(ordered);
        modelCache.put(key, new ModelCacheEntry(options, now));
        return options;
    }

    private static String modelCacheKey(String baseUrl, String apiKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((baseUrl + "|" + apiKey).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 不可用", exception);
        }
    }

    private record ModelCacheEntry(List<ChatModelOption> options, long fetchedAt) {
    }

    /** 按当前配置对文本列表做嵌入。 */
    public List<float[]> embed(List<String> texts) {
        ModelConfig.ModelTarget target = instanceSettingService.getModel().embedding();
        assertConfigured(target, "嵌入式模型");
        return new QianwenEmbeddingClient(target.baseUrl(), target.apiKey(), target.model(), objectMapper)
            .embed(texts);
    }

    /** 按当前配置调用文本模型生成回复，默认计入「普通聊天」。 */
    public String chat(String content) {
        return chat(content, SCENE_CHAT);
    }

    /**
     * 按指定场景调用文本模型并记账，使用配置里的默认模型。
     * scene 取 {@link #SCENE_CHAT} / {@link #SCENE_RAG} / {@link #SCENE_TEST}。
     */
    public String chat(String content, String scene) {
        return chat(content, scene, null);
    }

    /**
     * 按可选模型 id 调用文本模型，并按指定场景记账。
     * modelId 为空或在可选列表中找不到时，回退到 MODEL.text 的默认配置。
     */
    public String chat(String content, String scene, String modelId) {
        ModelConfig.ModelTarget target = resolveTextTarget(modelId);
        QwenTextModelClient.Result result = new QwenTextModelClient(target.baseUrl(), target.apiKey(),
            target.model(), objectMapper).chat(content);
        tokenUsageRecorder.record(scene, target.model(), result.promptTokens(), result.completionTokens());
        return result.content();
    }

    /**
     * 带历史上下文的多轮对话：system + 若干 user/assistant 消息，默认计入「普通聊天」。
     */
    public String chatWithMessages(String systemPrompt, List<QwenTextModelClient.Message> messages,
        String modelId) {
        return chatWithMessages(systemPrompt, messages, SCENE_CHAT, modelId);
    }

    /**
     * 带历史上下文的多轮对话，并按指定场景记账。
     * 选中的远端模型 id 由 {@link #resolveTextTarget(String)} 覆盖到请求体，
     * token 用量取上游返回的 usage，供数字大屏统计。
     */
    public String chatWithMessages(String systemPrompt, List<QwenTextModelClient.Message> messages,
        String scene, String modelId) {
        ModelConfig.ModelTarget target = resolveTextTarget(modelId);
        QwenTextModelClient.Result result = new QwenTextModelClient(target.baseUrl(), target.apiKey(),
            target.model(), objectMapper).chat(systemPrompt, messages);
        tokenUsageRecorder.record(scene, target.model(), result.promptTokens(), result.completionTokens());
        return result.content();
    }

    /**
     * 流式多轮对话：每生成一段就回调 {@code onDelta}，结束后按场景记账并返回完整正文。
     * 模型选择、地址与密钥解析规则与非流式 {@link #chatWithMessages(String, List, String, String)}
     * 完全一致，保证下拉选中的远端模型在流式问答里同样生效。
     */
    public QwenTextModelClient.Result chatWithMessagesStream(String systemPrompt,
        List<QwenTextModelClient.Message> messages, String scene, String modelId,
        Consumer<String> onDelta) {
        ModelConfig.ModelTarget target = resolveTextTarget(modelId);
        QwenTextModelClient.Result result = new QwenTextModelClient(target.baseUrl(), target.apiKey(),
            target.model(), objectMapper).chatStream(systemPrompt, messages, onDelta);
        tokenUsageRecorder.record(scene, target.model(), result.promptTokens(), result.completionTokens());
        return result;
    }

    /**
     * 压缩上下文：把一段历史对话交给模型概括为一段简洁摘要，供后续提问作为背景带入。
     */
    public String compressContext(List<QwenTextModelClient.Message> messages, String modelId) {
        String systemPrompt =
            "你是对话摘要助手。把下面的历史对话压缩成一段简洁的中文摘要，保留关键结论、"
                + "用户偏好与未决事项；不要回答问题，不要添加对话中没有的信息，只输出摘要正文。";
        return chatWithMessages(systemPrompt, messages, modelId);
    }

    /** 按当前配置调用文本模型生成回复（带可选系统提示词），默认计入「普通聊天」。 */
    public String chatWithSystem(String systemPrompt, String content) {
        return chatWithSystem(systemPrompt, content, SCENE_CHAT);
    }

    /** 按指定场景调用文本模型（带系统提示词）并记账，使用配置里的默认模型。 */
    public String chatWithSystem(String systemPrompt, String content, String scene) {
        return chatWithSystem(systemPrompt, content, scene, null);
    }

    /**
     * 按可选模型 id 调用文本模型（带系统提示词），并按指定场景记账。
     * modelId 为空或在可选列表中找不到时，回退到 MODEL.text 的默认配置。
     */
    public String chatWithSystem(String systemPrompt, String content, String scene, String modelId) {
        ModelConfig.ModelTarget target = resolveTextTarget(modelId);
        QwenTextModelClient.Result result = new QwenTextModelClient(target.baseUrl(), target.apiKey(),
            target.model(), objectMapper).chat(systemPrompt, content);
        tokenUsageRecorder.record(scene, target.model(), result.promptTokens(), result.completionTokens());
        return result.content();
    }

    /**
     * 会话标题摘要：用文本模型把首条提问概括为一句简短标题，不回答问题本身。
     */
    public String summarizeTitle(String question, String modelId) {
        String systemPrompt =
            "你是会话标题生成器。你的唯一任务：为「用户输入」生成一个能概括其主题的简短中文标题。\n"
                + "严格要求：\n"
                + "1. 标题不超过 20 个汉字，提炼核心主题，可以是短语，不要原样截取长句；\n"
                + "2. 只输出标题本身，不加引号、编号、句尾标点、前缀或任何解释；\n"
                + "3. 不要回答用户的问题，不要复述本任务要求；\n"
                + "4. 必须使用中文。";
        return chatWithSystem(systemPrompt, "用户输入：" + question, SCENE_CHAT, modelId);
    }

    /**
     * 增强提示词：用文本模型把用户输入改写为更清晰、具体的提示词，保持原意、不编造事实。
     */
    public String enhancePrompt(String question, String modelId) {
        String systemPrompt =
            "你是提示词优化助手。你的唯一任务：把「用户输入」改写为一条清晰、具体、可直接使用的中文提示词。\n"
                + "严格要求：\n"
                + "1. 保留用户原始意图与关键约束，不编造原文没有的事实或细节；\n"
                + "2. 补足必要的任务动作（说明、列举、比较、分析等）与回答要求，使其可独立使用；\n"
                + "3. 不要回答问题本身，不要解释改写过程，不要复述本任务要求；\n"
                + "4. 只输出改写后的提示词文本，不加引号、编号、标题或任何前缀。";
        return chatWithSystem(systemPrompt, "用户输入：" + question, SCENE_CHAT, modelId);
    }

    /**
     * 解析目标文本模型：问答页下拉选中的是远端 {@code /models} 返回的模型 id，
     * 这里用同一份地址与密钥、把选中的 id 作为请求体里的 model，实现真正切换模型。
     * 未选择或旧客户端的 {@code "default"} 回退到配置里的默认模型名。
     */
    private ModelConfig.ModelTarget resolveTextTarget(String modelId) {
        ModelConfig.ModelTarget target = instanceSettingService.getModel().text();
        assertAccountConfigured(target, "文本模型");
        String selected = modelId == null ? "" : modelId.trim();
        if (selected.isEmpty() || LEGACY_DEFAULT_MODEL_ID.equals(selected)) {
            selected = target.model() == null ? "" : target.model().trim();
            if (selected.isEmpty()) {
                // 完全依赖远端清单：本地没填默认模型名时取列表首项，列表不可用时再报错。
                List<ChatModelOption> remote = safeListChatModels();
                if (!remote.isEmpty()) {
                    selected = remote.get(0).id();
                }
            }
        }
        if (selected.isEmpty()) {
            throw new IndexingException("文本模型未配置模型名称");
        }
        return new ModelConfig.ModelTarget(
            target.enabled(), target.baseUrl(), target.apiKey(), selected);
    }

    /** 清单接口故障不应阻塞已经能正常工作的问答。 */
    private List<ChatModelOption> safeListChatModels() {
        try {
            return listChatModels();
        } catch (IndexingException exception) {
            return List.of();
        }
    }

    /** 语音转文字：默认复用嵌入模型账号与 SenseVoiceSmall，也可选择独立 STT 模型。 */
    public String transcribe(byte[] audio, String filename, String contentType) {
        return transcribe(audio, filename, contentType, null);
    }

    public String transcribe(byte[] audio, String filename, String contentType, String modelId) {
        SttModel target = resolveSttTarget(modelId);
        return new SiliconFlowTranscriptionClient(target.baseUrl(), target.apiKey(), target.model(), objectMapper)
            .transcribe(audio, filename, contentType);
    }

    /** TTS 测试：默认复用嵌入模型账号与 CosyVoice2，也可选择独立 TTS 模型。 */
    public byte[] synthesizeSpeech(String text, String modelId) {
        TtsModel target = resolveTtsTarget(modelId);
        return synthesizeSpeech(target, text);
    }

    /** 按给定（可能尚未保存的）TTS 配置合成语音，供管理后台试听。 */
    public byte[] synthesizeSpeech(TtsModel model, String text) {
        if (model == null) {
            throw new IndexingException("TTS 模型未配置");
        }
        TtsModel target = model.normalize();
        assertConfigured(new ModelConfig.ModelTarget(true, target.baseUrl(), target.apiKey(),
            target.model()), "TTS 模型");
        String voice = target.voice() == null || target.voice().isBlank()
            ? target.model() + ":alex" : target.voice();
        return new SiliconFlowSpeechClient(target.baseUrl(), target.apiKey(), target.model(), voice, objectMapper)
            .synthesize(text);
    }

    private SttModel resolveSttTarget(String modelId) {
        if (modelId != null && !modelId.isBlank()) {
            for (SttModel candidate : instanceSettingService.getSttModels()) {
                if (candidate.enabled() && modelId.equals(candidate.id())) {
                    SttModel normalized = candidate.normalize();
                    assertConfigured(new ModelConfig.ModelTarget(true, normalized.baseUrl(),
                        normalized.apiKey(), normalized.model()), "STT 模型");
                    return normalized;
                }
            }
        }
        // 未指定模型时使用设置里第一条启用的 STT 配置，未配置才回退到嵌入模型账号
        for (SttModel candidate : instanceSettingService.getSttModels()) {
            if (candidate.enabled()) {
                SttModel normalized = candidate.normalize();
                assertConfigured(new ModelConfig.ModelTarget(true, normalized.baseUrl(),
                    normalized.apiKey(), normalized.model()), "STT 模型");
                return normalized;
            }
        }
        ModelConfig.ModelTarget account = instanceSettingService.getModel().embedding();
        assertConfigured(account, "STT 默认模型（复用嵌入模型账号）");
        return new SttModel("sensevoice-small", "SenseVoice Small", account.baseUrl(), account.apiKey(),
            "FunAudioLLM/SenseVoiceSmall", true);
    }

    private TtsModel resolveTtsTarget(String modelId) {
        if (modelId != null && !modelId.isBlank()) {
            for (TtsModel candidate : instanceSettingService.getTtsModels()) {
                if (candidate.enabled() && modelId.equals(candidate.id())) {
                    return candidate.normalize();
                }
            }
        }
        // 未指定模型时使用设置里第一条启用的 TTS 配置，未配置才回退到嵌入模型账号
        for (TtsModel candidate : instanceSettingService.getTtsModels()) {
            if (candidate.enabled()) {
                return candidate.normalize();
            }
        }
        ModelConfig.ModelTarget account = instanceSettingService.getModel().embedding();
        assertConfigured(account, "TTS 默认模型（复用嵌入模型账号）");
        return new TtsModel("cosyvoice2", "CosyVoice2", account.baseUrl(), account.apiKey(),
            "FunAudioLLM/CosyVoice2-0.5B", "FunAudioLLM/CosyVoice2-0.5B:alex", true);
    }

    /** 嵌入式模型连通性测试：嵌入一个固定词，成功即视为联通。 */
    public void testEmbedding() {
        ModelConfig.ModelTarget target = instanceSettingService.getModel().embedding();
        assertConfigured(target, "嵌入式模型");
        new QianwenEmbeddingClient(target.baseUrl(), target.apiKey(), target.model(), objectMapper)
            .embed(List.of("连通性测试"));
    }

    /** 文本模型连通性测试：发送一条固定消息，成功返回即视为联通。 */
    public void testText() {
        ModelConfig.ModelTarget target = instanceSettingService.getModel().text();
        assertConfigured(target, "文本模型");
        QwenTextModelClient.Result result = new QwenTextModelClient(target.baseUrl(), target.apiKey(),
            target.model(), objectMapper).chat("请回复两个字：联通");
        tokenUsageRecorder.record(SCENE_TEST, target.model(), result.promptTokens(),
            result.completionTokens());
    }

    private void assertAccountConfigured(ModelConfig.ModelTarget target, String label) {
        if (target == null || target.baseUrl() == null || target.baseUrl().isBlank()) {
            throw new IndexingException(label + "未配置 Base URL");
        }
        if (target.apiKey() == null || target.apiKey().isBlank()) {
            throw new IndexingException(label + "未配置 API Key");
        }
    }

    private void assertConfigured(ModelConfig.ModelTarget target, String label) {
        assertAccountConfigured(target, label);
        if (target.model() == null || target.model().isBlank()) {
            throw new IndexingException(label + "未配置模型名称");
        }
    }
}
