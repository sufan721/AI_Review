package com.aireview.index;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * TTS 客户端，遵循 SiliconFlow / OpenAI 兼容语音合成协议：
 * {@code POST {baseUrl}/audio/speech}，返回 MP3 音频字节流。
 */
public class SiliconFlowSpeechClient {

    private static final String SPEECH_PATH = "/audio/speech";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 60_000;

    private final RestClient restClient;
    private final String apiKey;
    private final String model;
    private final String voice;
    private final ObjectMapper objectMapper;

    public SiliconFlowSpeechClient(String baseUrl, String apiKey, String model, String voice,
        ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        requestFactory.setReadTimeout(READ_TIMEOUT_MS);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.apiKey = apiKey;
        this.model = model;
        this.voice = voice;
        this.objectMapper = objectMapper;
    }

    /** 合成文本并返回 MP3 字节；空响应视为上游失败。 */
    public byte[] synthesize(String text) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("model", model);
        request.put("input", text);
        request.put("voice", voice);
        request.put("response_format", "mp3");
        try {
            byte[] audio = restClient.post()
                .uri(SPEECH_PATH)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.valueOf("audio/mpeg"), MediaType.APPLICATION_OCTET_STREAM)
                .body(request)
                .retrieve()
                .body(byte[].class);
            if (audio == null || audio.length == 0) {
                throw new IndexingException("TTS 模型返回了空音频");
            }
            return audio;
        } catch (IndexingException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IndexingException("TTS 语音合成调用失败: " + exception.getMessage(), exception);
        }
    }
}
