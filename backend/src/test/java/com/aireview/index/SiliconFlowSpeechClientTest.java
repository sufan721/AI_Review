package com.aireview.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SiliconFlowSpeechClientTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/audio/speech", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] audio = new byte[] { 0x49, 0x44, 0x33 };
            exchange.getResponseHeaders().set("Content-Type", "audio/mpeg");
            exchange.sendResponseHeaders(200, audio.length);
            exchange.getResponseBody().write(audio);
            exchange.close();
        });
        server.start();
        baseUrl = "http://localhost:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsSpeechRequestAndReturnsAudioBytes() {
        SiliconFlowSpeechClient client = new SiliconFlowSpeechClient(baseUrl, "key",
            "FunAudioLLM/CosyVoice2-0.5B", "FunAudioLLM/CosyVoice2-0.5B:alex", new ObjectMapper());

        byte[] audio = client.synthesize("你好");

        assertThat(audio).containsExactly(0x49, 0x44, 0x33);
        assertThat(requestBody.get())
            .contains("\"model\":\"FunAudioLLM/CosyVoice2-0.5B\"")
            .contains("\"voice\":\"FunAudioLLM/CosyVoice2-0.5B:alex\"")
            .contains("\"response_format\":\"mp3\"")
            .contains("\"input\":\"你好\"");
    }

    @Test
    void treatsUpstreamErrorAsIndexingException() {
        server.removeContext("/audio/speech");
        server.createContext("/audio/speech", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        SiliconFlowSpeechClient client = new SiliconFlowSpeechClient(baseUrl, "key", "model", "voice",
            new ObjectMapper());

        assertThatThrownBy(() -> client.synthesize("测试"))
            .isInstanceOf(IndexingException.class)
            .hasMessageContaining("TTS 语音合成调用失败");
    }
}
