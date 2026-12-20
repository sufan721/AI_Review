package com.aireview.security;

import com.aireview.entity.User;
import com.aireview.mapper.UserMapper;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 认证会话状态的统一读取入口，解决三个缓存问题：
 *
 * <ul>
 *   <li>缓存命中：一次读取拿到版本号/状态/角色/权限，替代每请求 2~3 次查库；</li>
 *   <li>击穿：缓存过期瞬间用 setIfAbsent 单飞锁，只放一个请求回源查库，其余短暂等待后重试；</li>
 *   <li>穿透：用户不存在也缓存空值（missing），短 TTL，避免反复查库；</li>
 *   <li>雪崩：TTL 叠加随机抖动，避免大量 key 同时过期。</li>
 * </ul>
 *
 * <p>缓存层异常时全部降级为直连查库，认证链路不会因 Redis 故障而不可用。
 */
@Service
public class SessionStateService {
    private static final Logger log = LoggerFactory.getLogger(SessionStateService.class);
    private static final String ROLE_ADMIN = "ROLE_ADMIN";
    private static final long LOCK_TTL_SECONDS = 5;
    private static final int SPIN_MAX = 10;
    private static final long SPIN_SLEEP_MS = 15;

    private final SessionCache cache;
    private final UserMapper userMapper;
    private final long cacheTtlSeconds;
    private final int jitterSeconds;
    private final long missingTtlSeconds;

    public SessionStateService(SessionCache cache, UserMapper userMapper,
        @Value("${ai-review.session.cache-ttl-seconds:300}") long cacheTtlSeconds,
        @Value("${ai-review.session.cache-jitter-seconds:60}") int jitterSeconds,
        @Value("${ai-review.session.missing-ttl-seconds:30}") long missingTtlSeconds) {
        this.cache = cache;
        this.userMapper = userMapper;
        this.cacheTtlSeconds = cacheTtlSeconds;
        this.jitterSeconds = jitterSeconds;
        this.missingTtlSeconds = missingTtlSeconds;
    }

    /** 内存数据库--1、内存数据库--5：读取会话热点缓存，未命中走单飞回源。 */
    public SessionState load(Long userId) {
        if (userId == null) {
            return SessionState.missing(null);
        }
        SessionState hit = cache.get(userId);
        if (hit != null) {
            return hit;
        }

        // 单飞：抢到锁的请求回源查库并回填，其余请求短暂自旋等待缓存
        if (cache.tryLock(userId, LOCK_TTL_SECONDS)) {
            try {
                // 双重检查：等待锁期间可能已被其他线程回填
                SessionState again = cache.get(userId);
                if (again != null) {
                    return again;
                }
                String generation = cache.generation(userId);
                if (generation == null) {
                    return loadFromDb(userId);
                }
                SessionState fresh = loadFromDb(userId);
                return cache.putIfCurrent(userId, generation, fresh, ttlFor(fresh))
                    ? fresh : loadFromDb(userId);
            } finally {
                cache.releaseLock(userId);
            }
        }

        // 未抢到锁：短暂等待持有者回填，避免惊群
        for (int i = 0; i < SPIN_MAX; i++) {
            sleep(SPIN_SLEEP_MS);
            SessionState waited = cache.get(userId);
            if (waited != null) {
                return waited;
            }
        }
        // 兜底：等待超时直接查库（不回填，避免与持锁者重复写）
        log.debug("单飞等待超时，降级直连查库 userId={}", userId);
        return loadFromDb(userId);
    }

    /** 主动失效：改密码/禁用/授权变更后调用，使变更即时生效。 */
    public void invalidate(Long userId) {
        if (userId != null) {
            cache.invalidate(userId);
        }
    }

    /**
     * 内存数据库--4：事务提交后失效，缓存可用时用代次令牌阻止旧查询回填。
     * 无事务上下文时立即失效。
     */
    public void invalidateAfterCommit(Long userId) {
        if (userId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.invalidate(userId);
                }
            });
        } else {
            cache.invalidate(userId);
        }
    }

    private SessionState loadFromDb(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            return SessionState.missing(userId);
        }
        Set<String> roles = new HashSet<>(nullToEmpty(userMapper.selectRoleCodes(userId)));
        Set<String> permissions = new HashSet<>(nullToEmpty(userMapper.selectPermCodes(userId)));
        return new SessionState(userId, user.getTokenVersion(), user.getStatus(), roles, permissions, false);
    }

    /** TTL 抖动：正常值 base + [0, jitter)，空值用短 TTL，同样加抖动。 */
    private long ttlFor(SessionState state) {
        long base = state.missing() ? missingTtlSeconds : cacheTtlSeconds;
        int jitter = jitterSeconds > 0 ? ThreadLocalRandom.current().nextInt(jitterSeconds) : 0;
        return base + jitter;
    }

    private static java.util.List<String> nullToEmpty(java.util.List<String> list) {
        return list == null ? java.util.List.of() : list;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
