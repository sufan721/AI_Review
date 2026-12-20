package com.aireview.security;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 内存会话缓存：单机/测试用，惰性过期。语义与 Redis 实现一致。 */
public class InMemorySessionCache implements SessionCache {
    private record Entry(SessionState state, long expireAtMillis) {
        boolean expired(long now) {
            return now >= expireAtMillis;
        }
    }

    private final ConcurrentHashMap<Long, Entry> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, String> generations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> locks = new ConcurrentHashMap<>();

    @Override
    public SessionState get(Long userId) {
        Entry entry = cache.get(userId);
        if (entry == null) {
            return null;
        }
        if (entry.expired(System.currentTimeMillis())) {
            cache.remove(userId, entry);
            return null;
        }
        return entry.state();
    }

    @Override
    public synchronized String generation(Long userId) {
        return generations.computeIfAbsent(userId, ignored -> UUID.randomUUID().toString());
    }

    @Override
    public synchronized boolean putIfCurrent(Long userId, String generation, SessionState state, long ttlSeconds) {
        if (generation == null || !generation.equals(generations.get(userId))) {
            return false;
        }
        cache.put(userId, new Entry(state, System.currentTimeMillis() + Duration.ofSeconds(ttlSeconds).toMillis()));
        return true;
    }

    @Override
    public synchronized void invalidate(Long userId) {
        generations.put(userId, UUID.randomUUID().toString());
        cache.remove(userId);
    }

    /** 清空全部会话缓存。仅供集成测试在用例间隔离状态，生产走 Redis 实现不使用。 */
    public synchronized void clear() {
        cache.clear();
        generations.clear();
        locks.clear();
    }

    @Override
    public boolean tryLock(Long userId, long ttlSeconds) {
        long now = System.currentTimeMillis();
        long expireAt = now + Duration.ofSeconds(ttlSeconds).toMillis();
        Long winner = locks.putIfAbsent(userId, expireAt);
        if (winner == null) {
            return true;
        }
        if (winner <= now) {
            return locks.replace(userId, winner, expireAt);
        }
        return false;
    }

    @Override
    public void releaseLock(Long userId) {
        locks.remove(userId);
    }
}
