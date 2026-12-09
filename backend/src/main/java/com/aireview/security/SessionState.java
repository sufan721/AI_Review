package com.aireview.security;

import java.util.Set;

/**
 * 认证所需的会话状态快照：把「用户是否有效 + 版本号 + 角色 + 权限」聚合成一次读取，
 * 避免每个请求分三次查库。作为不可变值对象缓存。
 */
public record SessionState(
    Long userId,
    Integer tokenVersion,
    Integer status,
    Set<String> roles,
    Set<String> permissions,
    boolean missing
) {
    /** 用户不存在/已禁用时的空值，用于防穿透（空值也会缓存，短 TTL）。 */
    public static SessionState missing(Long userId) {
        return new SessionState(userId, null, null, Set.of(), Set.of(), true);
    }

    public boolean valid() {
        return !missing && Integer.valueOf(1).equals(status);
    }

    public SessionState withTokenVersion(Integer version) {
        return new SessionState(userId, version, status, roles, permissions, missing);
    }
}
