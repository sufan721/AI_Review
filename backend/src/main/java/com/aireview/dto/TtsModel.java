package com.aireview.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/**
 * 可选 TTS（文本转语音）模型。完整配置存于 instance_setting.TTS_MODELS，
 * 问答页只读取不含 baseUrl/apiKey 的脱敏视图。
 */
public record TtsModel(
    String id,
    String name,
    String baseUrl,
    String apiKey,
    String model,
    String voice,
    boolean enabled) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record Option(String id, String name, boolean enabled) {}

    public Option toOption() {
        return new Option(id, name, enabled);
    }

    public static boolean isValidJson(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        try {
            return MAPPER.readTree(value).isArray();
        } catch (Exception exception) {
            return false;
        }
    }

    public static List<TtsModel> fromJson(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(value);
            if (!node.isArray()) {
                return List.of();
            }
            List<TtsModel> result = new ArrayList<>();
            for (JsonNode item : node) {
                String id = text(item, "id");
                String name = text(item, "name");
                if (id == null || name == null) {
                    continue;
                }
                result.add(new TtsModel(id, name, text(item, "baseUrl"), text(item, "apiKey"),
                    text(item, "model"), text(item, "voice"),
                    item.path("enabled").isBoolean() && item.path("enabled").asBoolean()));
            }
            return result;
        } catch (Exception exception) {
            return List.of();
        }
    }

    private static String text(JsonNode node, String field) {
        return node.has(field) && node.get(field).isTextual() ? node.get(field).asText() : null;
    }

    public TtsModel normalize() {
        String normalizedId = id == null || id.isBlank()
            ? (model == null ? "" : model.trim()) : id.trim();
        String normalizedName = name == null || name.isBlank() ? normalizedId : name.trim();
        return new TtsModel(normalizedId, normalizedName,
            baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", ""),
            apiKey == null ? "" : apiKey.trim(),
            model == null ? "" : model.trim(),
            voice == null ? "" : voice.trim(), enabled);
    }

    public static String toJson(List<TtsModel> models) {
        try {
            return MAPPER.writeValueAsString(models);
        } catch (Exception exception) {
            return "[]";
        }
    }
}
