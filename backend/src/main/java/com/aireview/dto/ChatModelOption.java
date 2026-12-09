package com.aireview.dto;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * 问答页可见的 chat 模型（脱敏，不含 baseUrl / apiKey）。
 *
 * <p>清单由文本模型服务端的 {@code GET /models} 实时返回，本地配置只提供地址与密钥，
 * 不再从 instance_setting.MODEL 派生选项、也不维护任何本地模型清单。
 */
public record ChatModelOption(String id, String name, boolean enabled) {

    /** 远端模型 id 同时作为展示名；id 即后续提问时回传的 modelId。 */
    public static ChatModelOption fromRemoteId(String id) {
        return new ChatModelOption(id, id, true);
    }

    /** 过滤空白项并保持远端返回顺序去重。 */
    public static List<ChatModelOption> fromRemoteIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.isBlank()) {
                unique.add(id.trim());
            }
        }
        return unique.stream().map(ChatModelOption::fromRemoteId).toList();
    }
}
