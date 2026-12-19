package com.aireview.logging;

import com.aireview.util.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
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
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    static final String TRACE_ID_HEADER = "X-Trace-Id";
    // MDC 的 key，需与 logback 格式中的 %X{traceId} 保持一致
    static final String TRACE_ID_MDC_KEY = "traceId";

    private static final int MAX_TRACE_ID_LENGTH = 64;
    private static final int MAX_IP_LENGTH = 128;
    private static final int MAX_URI_LENGTH = 2048;

    /** 只允许安全的 traceId 字符集：字母、数字、点、下划线、连字符。 */
    private static final Pattern VALID_TRACE_ID = Pattern.compile("^[a-zA-Z0-9._-]+$");
    /** 去掉控制字符（含换行/制表符），防止通过请求头进行日志注入。 */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");

    private static final String ANONYMOUS = "anonymous";
    private static final String UNKNOWN_IP = "unknown";

    /** 只处理 {@code /api/**}，其余请求（静态资源、actuator 等）直接放行。 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
        FilterChain filterChain) throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        // ① 入口：把 traceId 放进 MDC（线程随身本子），之后本线程所有日志自动带上它
        MDC.put(TRACE_ID_MDC_KEY, traceId);
        long start = System.currentTimeMillis();
        boolean chainFailed = false;
        try {
            response.setHeader(TRACE_ID_HEADER, traceId);
            filterChain.doFilter(request, response);
        } catch (ServletException | IOException exception) {
            chainFailed = true;
            // 不吞异常，继续向上抛，交给容器 / GlobalExceptionHandler 处理
            throw exception;
        } finally {
            long durationMs = System.currentTimeMillis() - start;
            logRequest(traceId, request, response, durationMs, chainFailed);
            // ② 出口：finally 保证无论成功还是抛异常都会执行清理；
            //    线程由线程池复用，不移除 MDC 会让下一个请求串到上一个请求的 traceId
            MDC.remove(TRACE_ID_MDC_KEY);
        }
    }

    private void logRequest(String traceId, HttpServletRequest request, HttpServletResponse response,
        long durationMs, boolean chainFailed) {
        int status = response.getStatus();
        // 请求链抛异常但响应码尚未被置为 5xx 时（例如直接抛 ServletException/IOException），
        // 视为服务端错误按 500 记录，避免把未处理异常记成 INFO。
        if (chainFailed && status < 500) {
            status = 500;
        }
        String message = String.format(
            "request_completed traceId=%s method=%s uri=%s status=%d durationMs=%d clientIp=%s userId=%s",
            traceId, request.getMethod(), sanitize(request.getRequestURI(), MAX_URI_LENGTH), status,
            durationMs, resolveClientIp(request), resolveUserId(request));
        if (status >= 500) {
            // 5xx 只记录请求摘要，完整堆栈由 GlobalExceptionHandler 输出，避免重复
            log.error(message);
        } else if (status >= 400) {
            log.warn(message);
        } else {
            log.info(message);
        }
    }

    /** 缺失、非法或超长的 X-Trace-Id 一律重新生成 UUID。 */
    private static String resolveTraceId(HttpServletRequest request) {
        String header = request.getHeader(TRACE_ID_HEADER);
        if (header != null && header.length() <= MAX_TRACE_ID_LENGTH && VALID_TRACE_ID.matcher(header).matches()) {
            return header;
        }
        return UUID.randomUUID().toString();
    }

    /** 优先取拦截器写入的 attribute，其次回退到 UserContext；都没有则记为 anonymous。 */
    private static String resolveUserId(HttpServletRequest request) {
        Object attribute = request.getAttribute(UserContext.ATTRIBUTE_USER_ID);
        Long userId = attribute instanceof Long value ? value : UserContext.get();
        return userId == null ? ANONYMOUS : userId.toString();
    }

    /** 客户端 IP：X-Forwarded-For → X-Real-IP → RemoteAddr，只取第一个并做清洗/限长。 */
    private static String resolveClientIp(HttpServletRequest request) {
        String candidate = firstForwarded(request.getHeader("X-Forwarded-For"));
        if (isBlank(candidate)) {
            candidate = request.getHeader("X-Real-IP");
        }
        if (isBlank(candidate)) {
            candidate = request.getRemoteAddr();
        }
        String cleaned = sanitize(candidate, MAX_IP_LENGTH);
        return cleaned.isEmpty() ? UNKNOWN_IP : cleaned;
    }

    /** X-Forwarded-For 可能是逗号分隔的代理链，只取第一个。 */
    private static String firstForwarded(String header) {
        if (header == null) {
            return null;
        }
        int comma = header.indexOf(',');
        return (comma < 0 ? header : header.substring(0, comma)).trim();
    }

    private static String sanitize(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String cleaned = CONTROL_CHARS.matcher(value).replaceAll("").trim();
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength);
        }
        return cleaned;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
