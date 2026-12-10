package com.aireview.index;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 通用文本（大语言）模型客户端，遵循 OpenAI 兼容 chat completions 协议：
 * {@code POST {baseUrl}/chat/completions}。
 *
 * <p>地址、密钥与模型名均由配置注入，不写死任何厂商专属路径。适配 DeepSeek、
 * Kimi、GLM、通义千问（OpenAI 兼容模式）等绝大多数提供 OpenAI 兼容接口的厂商。
 * Base URL 按厂商要求填到根域名即可（如 DeepSeek 填 {@code https://api.deepseek.com}，
 * 通义百炼兼容模式填 {@code https://dashscope.aliyuncs.com/compatible-mode/v1}）。
 */
public class QwenTextModelClient {

    private static final String CHAT_PATH = "/chat/completions";
    private static final String MODELS_PATH = "/models";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int MODELS_READ_TIMEOUT_MS = 10_000;

    private final RestClient restClient;
    private final RestClient modelsRestClient;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final ObjectMapper objectMapper;

    public QwenTextModelClient(String baseUrl, String apiKey, String model, ObjectMapper objectMapper) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
        // 模型清单请求单独设置较短超时，避免远端无响应时一直挂住问答页；生成请求保持原有行为。
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(MODELS_READ_TIMEOUT_MS);
        this.modelsRestClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.apiKey = apiKey;
        this.model = model;
        this.objectMapper = objectMapper;
    }

    /**
     * 单次调用结果：回复正文 + 上游返回的 token 用量（上游未返回时均为 0）。
     *
     * <p>{@code usage} 是 OpenAI 兼容协议的标准字段，DeepSeek / 硅基流动 / 通义兼容模式都会回传，
     * 大屏的 Token 统计直接取这里的真实值，不做估算。
     */
    public record Result(String content, int promptTokens, int completionTokens) {
    }

    /**
     * 拉取远端模型服务实际可用的模型 id 列表（OpenAI 兼容 {@code GET {baseUrl}/models}）。
     *
     * <p>与本地 {@code MODEL.text.model} 配置无关：配置只提供地址与密钥，清单完全由远端返回。
     * 兼容 {@code data:[{id:...}]}、字符串数组与顶层数组三种响应，并按 {@code /models}
     * → {@code /v1/models}（或去掉 {@code /v1} 后的 {@code /models}）顺序探测厂商路径。
     *
     * @throws IndexingException 所有候选地址均不可用或响应无法解析时抛出
     */
    public List<String> listModels() {
        IndexingException lastFailure = null;
        for (URI uri : modelListUris()) {
            try {
                String raw = modelsRestClient.get()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
                return parseModelIds(raw);
            } catch (Exception exception) {
                lastFailure = new IndexingException(
                    "远端模型列表请求失败（" + uri + "）: " + exception.getMessage(), exception);
            }
        }
        throw lastFailure == null
            ? new IndexingException("远端模型列表请求失败")
            : lastFailure;
    }

    /** 按厂商习惯生成候选地址：优先与 chat/completions 同前缀的 /models。 */
    private List<URI> modelListUris() {
        List<URI> uris = new ArrayList<>();
        uris.add(URI.create(baseUrl + MODELS_PATH));
        if (baseUrl.endsWith("/v1")) {
            uris.add(URI.create(baseUrl.substring(0, baseUrl.length() - 3) + MODELS_PATH));
        } else {
            uris.add(URI.create(baseUrl + "/v1" + MODELS_PATH));
        }
        return uris;
    }

    private List<String> parseModelIds(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IndexingException("远端模型列表响应为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (Exception exception) {
            throw new IndexingException("远端模型列表响应不是合法 JSON", exception);
        }
        JsonNode data = root.isArray() ? root : root.path("data");
        if (!data.isArray()) {
            throw new IndexingException("远端模型列表响应缺少 data 数组");
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (JsonNode item : data) {
            String id = item.isTextual() ? item.asText() : item.path("id").asText(null);
            if (id != null && !id.isBlank()) {
                ids.add(id.trim());
            }
        }
        return List.copyOf(ids);
    }

    /**
     * 发送一条用户消息，返回模型回复与用量。
     *
     * @param content 用户消息内容
     * @throws IndexingException 网络、鉴权或响应结构异常时抛出
     */
    public Result chat(String content) {
        return chat(null, content);
    }

    /**
     * 发送一条带可选系统提示词的用户消息，返回模型回复与用量。
     *
     * @param systemPrompt 系统提示词；为 {@code null} 或空时不发送 system 消息
     * @param content      用户消息内容
     * @throws IndexingException 网络、鉴权或响应结构异常时抛出
     */
    public Result chat(String systemPrompt, String content) {
        return chat(systemPrompt, List.of(new Message("user", content)));
    }

    /**
     * 发送一轮完整对话（可含多条历史消息），返回模型回复与用量。
     * 用于把会话上下文按 OpenAI 兼容的 messages 数组交给模型。
     */
    public Result chat(String systemPrompt, List<Message> messages) {
        ObjectNode body = buildMessagesBody(systemPrompt, messages);

        JsonNode response;
        try {
            String raw = restClient.post()
                .uri(CHAT_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body.toString())
                .retrieve()
                .body(String.class);
            response = objectMapper.readTree(raw);
        } catch (Exception exception) {
            throw new IndexingException("文本模型调用失败: " + exception.getMessage(), exception);
        }

        JsonNode choices = response.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IndexingException("文本模型响应缺少 choices");
        }
        JsonNode contentNode = choices.get(0).path("message").path("content");
        if (!contentNode.isTextual()) {
            throw new IndexingException("文本模型响应缺少 message.content");
        }
        JsonNode usage = response.path("usage");
        return new Result(contentNode.asText(),
            usage.path("prompt_tokens").asInt(0),
            usage.path("completion_tokens").asInt(0));
    }

    /** 构造 OpenAI 兼容的 messages 请求体，流式与非流式共用。 */
    private ObjectNode buildMessagesBody(String systemPrompt, List<Message> messages) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        ArrayNode messageNodes = body.putArray("messages");
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            ObjectNode systemMessage = messageNodes.addObject();
            systemMessage.put("role", "system");
            systemMessage.put("content", systemPrompt);
        }
        for (Message message : messages) {
            ObjectNode node = messageNodes.addObject();
            node.put("role", message.role());
            node.put("content", message.content());
        }
        return body;
    }

    /**
     * 流式对话：按 OpenAI 兼容 SSE 协议逐段回调 {@code onDelta}，返回完整正文与用量。
     *
     * <p>上游每块形如 {@code data: {"choices":[{"delta":{"content":"..."}}]}}，以
     * {@code data: [DONE]} 结束；若上游回传 {@code usage}，取其中的真实 token 数记账，
     * 否则记 0（不估算）。非流式接口 {@link #chat(String, List)} 行为不变。
     */
    public Result chatStream(String systemPrompt, List<Message> messages, Consumer<String> onDelta) {
        ObjectNode body = buildMessagesBody(systemPrompt, messages);
        body.put("stream", true);
        body.set("stream_options", objectMapper.createObjectNode().put("include_usage", true));

        StringBuilder content = new StringBuilder();
        int[] promptTokens = {0};
        int[] completionTokens = {0};
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Flow.Subscriber<String> subscriber = new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(String line) {
                try {
                    String text = line.trim();
                    if (!text.startsWith("data:")) return;
                    String payload = text.substring(5).trim();
                    if (payload.isEmpty() || "[DONE]".equals(payload)) return;
                    JsonNode node = objectMapper.readTree(payload);
                    JsonNode delta = node.path("choices").path(0).path("delta").path("content");
                    if (delta.isTextual()) {
                        String piece = delta.asText();
                        if (!piece.isEmpty()) {
                            content.append(piece);
                            onDelta.accept(piece);
                        }
                    }
                    JsonNode usage = node.path("usage");
                    if (!usage.isMissingNode()) {
                        promptTokens[0] = usage.path("prompt_tokens").asInt(0);
                        completionTokens[0] = usage.path("completion_tokens").asInt(0);
                    }
                } catch (Exception exception) {
                    failure.compareAndSet(null, exception);
                }
            }

            @Override
            public void onError(Throwable throwable) {
                failure.compareAndSet(null, throwable);
            }

            @Override
            public void onComplete() {
                // send() 会等到订阅结束再返回，这里无需额外同步
            }
        };

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + CHAT_PATH))
                .timeout(Duration.ofMinutes(5))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
            HttpClient.newHttpClient().send(request,
                HttpResponse.BodyHandlers.fromLineSubscriber(subscriber));
            if (failure.get() != null) {
                throw new IndexingException("文本模型流式响应解析失败: " + failure.get().getMessage(),
                    failure.get());
            }
            if (content.length() == 0) {
                throw new IndexingException("文本模型流式响应没有内容");
            }
            return new Result(content.toString(), promptTokens[0], completionTokens[0]);
        } catch (IndexingException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IndexingException("文本模型流式调用失败: " + exception.getMessage(), exception);
        }
    }

    /** 一条对话消息：role 为 user / assistant / system。 */
    public record Message(String role, String content) {
    }
}
