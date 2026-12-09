package com.aireview.security;

/**
 * 会话状态缓存的底层存储契约。生产走 Redis，测试/轻量部署走内存。
 * 所有实现必须对后端异常容错：读失败返回 null（视为未命中），写失败静默降级，
 * 保证缓存层不可用时认证链路仍可直接查库工作。
 */
public interface SessionCache {

    /** 命中返回状态快照（含空值 missing）；未命中或异常返回 null。 */
    SessionState get(Long userId);

    /** 写入状态快照，ttl 由调用方计算（含抖动），单位秒。 */
    void put(Long userId, SessionState state, long ttlSeconds);

    /** 主动失效：改密码/禁用/授权变更时清除，使权限与版本变更即时生效。 */
    void invalidate(Long userId);

    /** 单飞锁：抢到返回 true；未抢到返回 false；异常降级返回 true（放行查库）。 */
    boolean tryLock(Long userId, long ttlSeconds);

    void releaseLock(Long userId);
}
