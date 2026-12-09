package com.aireview.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

/** 远端模型清单（GET /models）解析与厂商路径兼容。 */
class QwenTextModelClientTest {

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger modelHits = new AtomicInteger();
    private final AtomicInteger v1ModelHits = new AtomicInteger();
    private final AtomicInteger modelsStatus = new AtomicInteger(200);
    private final AtomicInteger v1ModelsStatus = new AtomicInteger(200);
    private final AtomicReference<String> modelsBody = new AtomicReference<>("{\"data\":[]}");
    private final AtomicReference<String> v1ModelsBody = new AtomicReference<>("{\"data\":[]}");
    private final AtomicReference<String> authHeader = new AtomicReference<>();
    private final AtomicReference<String> chatBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/models", exchange -> {
            modelHits.incrementAndGet();
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, modelsStatus.get(), modelsBody.get());
        });
        server.createContext("/v1/models", exchange -> {
            v1ModelHits.incrementAndGet();
            respond(exchange, v1ModelsStatus.get(), v1ModelsBody.get());
        });
        server.createContext("/chat/completions", exchange -> {
            chatBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void listsModelsFromRemoteApiWithBearerToken() {
        modelsBody.set("{\"object\":\"list\",\"data\":["
            + "{\"id\":\"deepseek-chat\"},{\"id\":\"deepseek-reasoner\"},{},{\"id\":\" \"}]}");
        QwenTextModelClient client = client("deepseek-chat");

        assertThat(client.listModels()).containsExactly("deepseek-chat", "deepseek-reasoner");
        assertThat(authHeader.get()).isEqualTo("Bearer sk-test");
        assertThat(modelHits.get()).isEqualTo(1);
        assertThat(v1ModelHits.get()).isZero();
    }

    @Test
    void acceptsStringArrayAndDeduplicatesIds() {
        modelsBody.set("[\"qwen-plus\",\"qwen-plus\",\" \",\"glm-4\"]");

        assertThat(client("qwen-plus").listModels()).containsExactly("qwen-plus", "glm-4");
    }

    @Test
    void fallsBackToV1ModelsWhenRootModelsPathFails() {
        modelsStatus.set(404);
        modelsBody.set("{\"error\":\"not found\"}");
        v1ModelsBody.set("{\"data\":[{\"id\":\"gpt-4o\"}]}");

        assertThat(client("gpt-4o").listModels()).containsExactly("gpt-4o");
        assertThat(v1ModelHits.get()).isEqualTo(1);
    }

    @Test
    void throwsWhenAllModelListCandidatesFail() {
        modelsStatus.set(500);
        v1ModelsStatus.set(500);
        QwenTextModelClient client = client("deepseek-chat");

        assertThatThrownBy(client::listModels)
            .isInstanceOf(IndexingException.class)
            .hasMessageContaining("远端模型列表请求失败");
    }

    @Test
    void chatRequestUsesGivenModelName() {
        QwenTextModelClient client = client("qwen-plus");

        QwenTextModelClient.Result result = client.chat("你好");
        assertThat(result.content()).isEqualTo("ok");
        assertThat(result.promptTokens()).isZero();
        assertThat(result.completionTokens()).isZero();
        assertThat(chatBody.get()).contains("\"model\":\"qwen-plus\"");
    }

    private QwenTextModelClient client(String model) {
        return new QwenTextModelClient(baseUrl, "sk-test", model, mapper);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
