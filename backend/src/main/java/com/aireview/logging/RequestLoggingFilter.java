// 本类所在的包：日志相关组件
package com.aireview.logging;

// 当前登录用户上下文：读取用户 id
import com.aireview.util.UserContext;
// Servlet 过滤器链
import jakarta.servlet.FilterChain;
// Servlet 异常
import jakarta.servlet.ServletException;
// HTTP 请求对象
import jakarta.servlet.http.HttpServletRequest;
// HTTP 响应对象
import jakarta.servlet.http.HttpServletResponse;
// IO 异常
import java.io.IOException;
// UUID：生成 traceId
import java.util.UUID;
// 正则：校验与清洗 traceId / 控制字符
import java.util.regex.Pattern;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// MDC：线程级日志上下文
import org.slf4j.MDC;
// Spring 排序接口
import org.springframework.core.Ordered;
// Spring 排序注解
import org.springframework.core.annotation.Order;
// Spring 组件注解
import org.springframework.stereotype.Component;
// 每个请求只执行一次的过滤器基类
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 请求日志过滤器：为每个 {@code /api/**} 请求生成/透传 traceId，并在请求结束时输出一条
 * 结构化日志（方法、路径、状态码、耗时、客户端 IP、用户 ID）。
 *
 * <p>traceId 写入 MDC，使下游（拦截器、Service、全局异常处理）的日志都带出同一条 traceId；
 * 响应头固定返回 {@code X-Trace-Id}，便于前端/调用方对照排查。
 *
 * <p>本过滤器不解析 JWT，也不参与认证；只读取 {@code UserContext}（或拦截器写入的
 * request attribute）做只读记录。日志只包含方法、路径、状态码、耗时、IP、用户 ID，
 * 不记录 query、请求体、Authorization、Cookie 等敏感内容。
 */
@Component
// 最高优先级，最先拦截请求、最后收尾
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    // traceId 响应头名称
    static final String TRACE_ID_HEADER = "X-Trace-Id";
    // MDC 的 key，需与 logback 格式中的 %X{traceId} 保持一致
    static final String TRACE_ID_MDC_KEY = "traceId";

    // traceId 最大长度
    private static final int MAX_TRACE_ID_LENGTH = 64;
    // IP 最大长度
    private static final int MAX_IP_LENGTH = 128;
    // URI 最大长度
    private static final int MAX_URI_LENGTH = 2048;

    /** 只允许安全的 traceId 字符集：字母、数字、点、下划线、连字符。 */
    private static final Pattern VALID_TRACE_ID = Pattern.compile("^[a-zA-Z0-9._-]+$");
    /** 去掉控制字符（含换行/制表符），防止通过请求头进行日志注入。 */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");

    // 匿名用户占位
    private static final String ANONYMOUS = "anonymous";
    // 未知 IP 占位
    private static final String UNKNOWN_IP = "unknown";

    /** 只处理 {@code /api/**}，其余请求（静态资源、actuator 等）直接放行。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // uri 为空或不是 /api/ 前缀时跳过本过滤器
        return uri == null || !uri.startsWith("/api/");
    }

    // 日志技术--3、项目搭建与数据持久化--8：用过滤器生成 traceId 并记录请求。
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
        FilterChain filterChain) throws ServletException, IOException {
        // 解析或生成 traceId
        String traceId = resolveTraceId(request);
        // ① 入口：把 traceId 放进 MDC（线程随身本子），之后本线程所有日志自动带上它
        MDC.put(TRACE_ID_MDC_KEY, traceId);
        // 记录开始时间用于计算耗时
        long start = System.currentTimeMillis();
        // 标记过滤链是否抛异常（用于状态码兜底）
        boolean chainFailed = false;
        try {
            // 把 traceId 写入响应头，方便调用方对照
            response.setHeader(TRACE_ID_HEADER, traceId);
            // 继续执行过滤链
            filterChain.doFilter(request, response);
        } catch (ServletException | IOException exception) {
            chainFailed = true;
            // 不吞异常，继续向上抛，交给容器 / GlobalExceptionHandler 处理
            throw exception;
        } finally {
            // 计算耗时
            long durationMs = System.currentTimeMillis() - start;
            // 输出结构化请求日志
            logRequest(traceId, request, response, durationMs, chainFailed);
            // ② 出口：finally 保证无论成功还是抛异常都会执行清理；
            //    线程由线程池复用，不移除 MDC 会让下一个请求串到上一个请求的 traceId
            MDC.remove(TRACE_ID_MDC_KEY);
        }
    }

    // 输出一条请求完成日志，按状态码选择日志级别
    private void logRequest(String traceId, HttpServletRequest request, HttpServletResponse response,
        long durationMs, boolean chainFailed) {
        // 取当前响应状态码
        int status = response.getStatus();
        // 请求链抛异常但响应码尚未被置为 5xx 时（例如直接抛 ServletException/IOException），
        // 视为服务端错误按 500 记录，避免把未处理异常记成 INFO。
        if (chainFailed && status < 500) {
            status = 500;
        }
        // 组装结构化日志：traceId、方法、路径、状态码、耗时、IP、用户
        String message = String.format(
            "request_completed traceId=%s method=%s uri=%s status=%d durationMs=%d clientIp=%s userId=%s",
            traceId, request.getMethod(), sanitize(request.getRequestURI(), MAX_URI_LENGTH), status,
            durationMs, resolveClientIp(request), resolveUserId(request));
        if (status >= 500) {
            // 5xx 只记录请求摘要，完整堆栈由 GlobalExceptionHandler 输出，避免重复
            log.error(message);
        } else if (status >= 400) {
            // 4xx 客户端错误用 warn
            log.warn(message);
        } else {
            // 正常请求用 info
            log.info(message);
        }
    }

    /** 缺失、非法或超长的 X-Trace-Id 一律重新生成 UUID。 */
    private static String resolveTraceId(HttpServletRequest request) {
        // 读上游传入的 traceId 请求头
        String header = request.getHeader(TRACE_ID_HEADER);
        // 长度合规且只含安全字符时才透传，否则重新生成
        if (header != null && header.length() <= MAX_TRACE_ID_LENGTH && VALID_TRACE_ID.matcher(header).matches()) {
            return header;
        }
        return UUID.randomUUID().toString();
    }

    /** 优先取拦截器写入的 attribute，其次回退到 UserContext；都没有则记为 anonymous。 */
    private static String resolveUserId(HttpServletRequest request) {
        // 先读请求属性里的用户 id（拦截器写入）
        Object attribute = request.getAttribute(UserContext.ATTRIBUTE_USER_ID);
        // 是 Long 就用它，否则回退到 UserContext
        Long userId = attribute instanceof Long value ? value : UserContext.get();
        // 都没有则记为匿名
        return userId == null ? ANONYMOUS : userId.toString();
    }

    /** 客户端 IP：X-Forwarded-For → X-Real-IP → RemoteAddr，只取第一个并做清洗/限长。 */
    private static String resolveClientIp(HttpServletRequest request) {
        // 优先 X-Forwarded-For 首段
        String candidate = firstForwarded(request.getHeader("X-Forwarded-For"));
        if (isBlank(candidate)) {
            candidate = request.getHeader("X-Real-IP");
        }
        if (isBlank(candidate)) {
            candidate = request.getRemoteAddr();
        }
        // 清洗并限长
        String cleaned = sanitize(candidate, MAX_IP_LENGTH);
        // 空则返回 unknown
        return cleaned.isEmpty() ? UNKNOWN_IP : cleaned;
    }

    /** X-Forwarded-For 可能是逗号分隔的代理链，只取第一个。 */
    private static String firstForwarded(String header) {
        if (header == null) {
            return null;
        }
        // 取第一个逗号之前的部分并去空白
        int comma = header.indexOf(',');
        return (comma < 0 ? header : header.substring(0, comma)).trim();
    }

    // 字符串清洗：去控制字符、去空白并限长
    private static String sanitize(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        // 去掉控制字符（防日志注入）并去首尾空白
        String cleaned = CONTROL_CHARS.matcher(value).replaceAll("").trim();
        // 超长截断
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength);
        }
        return cleaned;
    }

    // 判断字符串是否为空或全空白
    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
