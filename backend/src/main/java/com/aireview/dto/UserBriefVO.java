package com.aireview.dto;

/** 用户简要信息（用于搜索与聊天联系人展示）。 */
public record UserBriefVO(Long id, String username, String nickname, String avatarUrl) {

    public String displayName() {
        return nickname != null && !nickname.isBlank() ? nickname : username;
    }
}
