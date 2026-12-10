package com.aireview.service;

/** IM 事件发布通道，隔离 Redis 具体实现，便于测试与替换。 */
public interface ImMessagePublisher {
    void publish(Long userId, Object event);
}
