package com.aireview.index;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 向量检索缓存键生成。键由检索过滤条件与问题向量共同决定，
 * 内容版本变化或向量变化都会得到新键，旧结果自然失效。
 *
 * <p>键前缀固定为 {@code aireview:rag:{type}:{resourceId}:}，便于资料维度批量失效。
 */
final class VectorCacheKeys {
    private static final String PREFIX = "aireview:rag:";

    private VectorCacheKeys() {
    }

    static String key(VectorSearchFilter filter, float[] queryVector) {
        return PREFIX + filter.resourceType().name() + ":" + filter.resourceId() + ":"
            + filter.userId() + ":" + filter.contentVersion() + ":"
            + filter.topK() + ":" + hashVector(queryVector);
    }

    /** 资料级失效前缀：命中该资料的全部用户/版本/向量组合。 */
    static String resourcePrefix(ResourceType resourceType, long resourceId) {
        return PREFIX + resourceType.name() + ":" + resourceId + ":";
    }

    private static String hashVector(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            buffer.putFloat(value);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(buffer.array());
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
