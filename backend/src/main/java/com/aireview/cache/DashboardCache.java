// 本类所在的包：缓存组件
package com.aireview.cache;

// Jackson 泛型反序列化类型引用：从 JSON 字符串还原具体类型
import com.fasterxml.jackson.core.type.TypeReference;
// Jackson 对象映射器：序列化 / 反序列化 JSON
import com.fasterxml.jackson.databind.ObjectMapper;
// 序列化特性：用于关闭“日期按时间戳写出”
import com.fasterxml.jackson.databind.SerializationFeature;
// JsonMapper 构建器：以 builder 方式装配 ObjectMapper
import com.fasterxml.jackson.databind.json.JsonMapper;
// Java 8 时间模块：让 Jackson 认识 LocalDateTime 等类型
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
// 时长对象：缓存 TTL
import java.time.Duration;
// 供应商函数式接口：缓存未命中时的回源加载器
import java.util.function.Supplier;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// 读取配置项：缓存 TTL 秒数
import org.springframework.beans.factory.annotation.Value;
// Redis 字符串模板：大屏缓存的存取载体
import org.springframework.data.redis.core.StringRedisTemplate;
// Spring 组件注解：注册为 Bean
import org.springframework.stereotype.Component;

/**
 * 仪表盘--后端：请求先读 Redis，未命中再回源 MySQL 并把结果写回。
 * 缓存--后端：使用 Redis 缓存仪表盘数据。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>版本号失效</b>：key 里带一个全局版本号，Token 记账后对版本号自增，
 *       旧版本 key 自然失效且由 TTL 回收，避免 SCAN/DEL 这类全量扫描；</li>
 *   <li><b>Redis 不可用不影响功能</b>：任何 Redis 异常都退化为直接查库，只记日志；</li>
 *   <li><b>TTL 兜底</b>：缓存默认 15 秒过期，即使漏了主动失效也不会长期读到旧数据。</li>
 * </ul>
 *
 * <p>注意：这里刻意使用独立的 {@link ObjectMapper}，不用容器里那个——全局 mapper 把
 * LocalDateTime 序列化成 {@code yyyy-MM-dd HH:mm:ss}，而反序列化只认 ISO 格式，
 * 直接复用会导致「写得进、读不出」，缓存永远不命中。
 */
@Component
public class DashboardCache {
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(DashboardCache.class);
    // key 前缀：统一加版本号区分代际
    private static final String PREFIX = "dashboard:v1";
    // 版本号 key：自增后使所有旧缓存失效
    private static final String VERSION_KEY = PREFIX + ":version";

    /** 统一 ISO-8601 时间格式，保证写入与读回一致。 */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
        // 注册 JavaTimeModule，识别 LocalDateTime
        .addModule(new JavaTimeModule())
        // 关闭“日期写为时间戳”，改为 ISO 字符串
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build();

    // Redis 字符串操作入口
    private final StringRedisTemplate redis;
    // 缓存过期时长
    private final Duration ttl;

    // 构造器：注入 Redis 与 TTL 秒数配置
    public DashboardCache(StringRedisTemplate redis,
        @Value("${ai-review.dashboard.cache-ttl-seconds:15}") long ttlSeconds) {
        this.redis = redis;
        // TTL 至少 1 秒，避免配置为 0 或负数导致立即可过期
        this.ttl = Duration.ofSeconds(Math.max(ttlSeconds, 1));
    }

    /**
     * 读缓存；未命中或 Redis 异常时执行 {@code loader} 回源，并尽力写回缓存。
     */
    public <T> T getOrLoad(String suffix, TypeReference<T> type, Supplier<T> loader) {
        // 拼出带版本号的完整 key；Redis 不可用时为 null（表示跳过缓存）
        String key = key(suffix);
        // key 可用才尝试读缓存
        if (key != null) {
            try {
                // 从 Redis 读字符串
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    // 命中：反序列化后直接返回
                    return MAPPER.readValue(cached, type);
                }
            } catch (Exception exception) {
                // 读取异常（如反序列化失败/连接失败）只记日志，走回源兜底
                log.warn("大屏缓存读取失败，回源数据库 key={}: {}", key, exception.getMessage());
            }
        }

        // 未命中或 Redis 异常：执行加载器回源数据库
        T value = loader.get();

        // key 可用时尽力把结果写回缓存（失败不影响返回）
        if (key != null) {
            try {
                // 序列化并写入，带 TTL
                redis.opsForValue().set(key, MAPPER.writeValueAsString(value), ttl);
            } catch (Exception exception) {
                // 写入失败只记日志
                log.warn("大屏缓存写入失败 key={}: {}", key, exception.getMessage());
            }
        }
        return value;
    }

    /** Token 记账后调用：版本号自增，所有旧缓存立即失效。 */
    public void invalidate() {
        try {
            // 版本号自增：旧版本 key 不再被 key() 命中，自然被 TTL 回收
            redis.opsForValue().increment(VERSION_KEY);
        } catch (Exception exception) {
            // 失效失败只记日志，下次 TTL 兜底过期
            log.warn("大屏缓存失效失败: {}", exception.getMessage());
        }
    }

    /** Redis 不可用时返回 null，调用方跳过缓存直接查库。 */
    private String key(String suffix) {
        try {
            // 读当前版本号；不存在时按 0 处理
            String version = redis.opsForValue().get(VERSION_KEY);
            return PREFIX + ":" + (version == null ? "0" : version) + ":" + suffix;
        } catch (Exception exception) {
            // 版本号读取失败：跳过缓存（返回 null）
            log.warn("大屏缓存版本号读取失败，本次跳过缓存: {}", exception.getMessage());
            return null;
        }
    }
}
