package com.aireview.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/** 可选 STT（语音转文本）模型；完整配置存于 instance_setting.STT_MODELS。 */
public record SttModel(
    String id,
    String name,
    String baseUrl,
    String apiKey,
    String model,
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

    public static List<SttModel> fromJson(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(value);
            if (!node.isArray()) {
                return List.of();
            }
            List<SttModel> result = new ArrayList<>();
            for (JsonNode item : node) {
                String id = text(item, "id");
                String name = text(item, "name");
                if (id == null || name == null) {
                    continue;
                }
                result.add(new SttModel(id, name, text(item, "baseUrl"), text(item, "apiKey"),
                    text(item, "model"), item.path("enabled").isBoolean() && item.path("enabled").asBoolean()));
            }
            return result;
        } catch (Exception exception) {
            return List.of();
        }
    }

    private static String text(JsonNode node, String field) {
        return node.has(field) && node.get(field).isTextual() ? node.get(field).asText() : null;
    }

    public SttModel normalize() {
        String normalizedId = id == null || id.isBlank()
            ? (model == null ? "" : model.trim()) : id.trim();
        String normalizedName = name == null || name.isBlank() ? normalizedId : name.trim();
        return new SttModel(normalizedId, normalizedName,
            baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", ""),
            apiKey == null ? "" : apiKey.trim(),
            model == null ? "" : model.trim(), enabled);
    }

    public static String toJson(List<SttModel> models) {
        try {
            return MAPPER.writeValueAsString(models);
        } catch (Exception exception) {
            return "[]";
        }
    }
}
