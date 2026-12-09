package com.aireview.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aireview.dto.ChatModelOption;
import com.aireview.dto.ModelConfig;
import com.aireview.service.InstanceSettingService;
import com.aireview.service.impl.TokenUsageRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 模型清单来源与「选中模型真正生效」的回归测试。 */
class ModelClientProviderTest {

    private static final String REMOTE_MODELS =
        "{\"data\":[{\"id\":\"qwen-plus\"},{\"id\":\"deepseek-chat\"},"
            + "{\"id\":\"deepseek-reasoner\"}]}";

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger modelHits = new AtomicInteger();
    private final AtomicReference<String> chatBody = new AtomicReference<>();
    private InstanceSettingService settings;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/models", exchange -> {
            modelHits.incrementAndGet();
            respond(exchange, REMOTE_MODELS);
        });
        server.createContext("/chat/completions", exchange -> {
            chatBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void listsRemoteModelsWithConfiguredDefaultFirstAndCachesResult() {
        configure(baseUrl, "sk-test", "deepseek-chat");
        ModelClientProvider provider = provider();

        assertThat(provider.listChatModels()).extracting(ChatModelOption::id)
            .containsExactly("deepseek-chat", "qwen-plus", "deepseek-reasoner");
        assertThat(modelHits.get()).isEqualTo(1);

        provider.listChatModels();
        assertThat(modelHits.get()).isEqualTo(1);

        provider.listChatModels(true);
        assertThat(modelHits.get()).isEqualTo(2);
    }

    @Test
    void usesSelectedRemoteModelForChatAndKeepsLegacyDefaultId() {
        configure(baseUrl, "sk-test", "deepseek-chat");
        ModelClientProvider provider = provider();

        assertThat(provider.chat("你好", ModelClientProvider.SCENE_CHAT, "qwen-plus")).isEqualTo("ok");
        assertThat(chatBody.get()).contains("\"model\":\"qwen-plus\"");

        provider.chat("你好", ModelClientProvider.SCENE_CHAT, "default");
        assertThat(chatBody.get()).contains("\"model\":\"deepseek-chat\"");

        provider.chat("你好");
        assertThat(chatBody.get()).contains("\"model\":\"deepseek-chat\"");
    }

    @Test
    void fallsBackToRemoteFirstModelWhenConfiguredNameIsBlank() {
        configure(baseUrl, "sk-test", "");
        ModelClientProvider provider = provider();

        assertThat(provider.chat("你好")).isEqualTo("ok");
        assertThat(chatBody.get()).contains("\"model\":\"qwen-plus\"");
    }

    @Test
    void failsClearlyWhenTextModelAccountIsNotConfigured() {
        configure("", "", "deepseek-chat");
        ModelClientProvider provider = provider();

        assertThatThrownBy(provider::listChatModels)
            .isInstanceOf(IndexingException.class)
            .hasMessageContaining("未配置 Base URL");
        assertThat(modelHits.get()).isZero();
    }

    private void configure(String url, String apiKey, String model) {
        settings = mock(InstanceSettingService.class);
        when(settings.getModel()).thenReturn(new ModelConfig(null,
            new ModelConfig.ModelTarget(true, url, apiKey, model)));
    }

    private ModelClientProvider provider() {
        return new ModelClientProvider(settings, mock(TokenUsageRecorder.class), mapper);
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
