package com.aireview.security;

import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 角色/权限查询：统一走会话状态缓存，避免每请求分两次查库。
 * 权限变更通过 {@link #invalidate(Long)} 主动失效，即时生效。
 */
@Service
public class PermissionService {
    private static final String ADMIN_ROLE = "ROLE_ADMIN";

    private final SessionStateService sessionStates;

    public PermissionService(SessionStateService sessionStates) {
        this.sessionStates = sessionStates;
    }

    public Set<String> roles(Long userId) {
        return new HashSet<>(sessionStates.load(userId).roles());
    }

    public Set<String> permissions(Long userId) {
        return new HashSet<>(sessionStates.load(userId).permissions());
    }

    public boolean hasRole(Long userId, String role) {
        return roles(userId).contains(role);
    }

    /** 管理员默认放行全部权限，避免为每个新权限都维护一次管理员授权。 */
    public boolean hasPermission(Long userId, String permission) {
        SessionState state = sessionStates.load(userId);
        return state.roles().contains(ADMIN_ROLE) || state.permissions().contains(permission);
    }

    /** 授权变更（授予/撤销管理员、改角色）后主动失效，旧请求下次即重新读取。 */
    public void invalidate(Long userId) {
        sessionStates.invalidate(userId);
    }
}
