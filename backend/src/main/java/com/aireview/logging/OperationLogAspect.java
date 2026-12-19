package com.aireview.logging;

import com.aireview.common.BusinessException;
import com.aireview.entity.User;
import com.aireview.mapper.UserMapper;
import com.aireview.service.OperationLogService;
import com.aireview.util.UserContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartFile;

/**
 * 操作日志切面：拦截 {@link OperationLog} 标注的接口，记录操作人、模块、动作、参数、
 * 结果、耗时、客户端 IP 与 traceId。
 *
 * <p>约束：
 * <ul>
 *   <li>日志写入失败绝不影响业务请求（只打 warn）；</li>
 *   <li>请求参数统一脱敏（password / token / apiKey / captcha 等一律替换为 {@code ***}）并截断；</li>
 *   <li>失败原因只保留异常摘要，完整堆栈仍由全局异常处理写运行日志；</li>
 *   <li>与运行日志共用 traceId，排查时可两边对照。</li>
 * </ul>
 */
@Aspect
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class OperationLogAspect {
    private static final Logger log = LoggerFactory.getLogger(OperationLogAspect.class);

    private static final int MAX_URI_LENGTH = 512;
    private static final int MAX_PARAMS_LENGTH = 2000;
    private static final int MAX_ERROR_LENGTH = 500;
    private static final int MAX_IP_LENGTH = 64;
    private static final int MAX_USER_AGENT_LENGTH = 512;
    private static final int MAX_TRACE_ID_LENGTH = 64;

    /** 敏感字段名（JSON key），命中后值统一替换为 ***。 */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
        "password", "newpassword", "oldpassword", "confirmpassword", "passwordhash",
        "token", "accesstoken", "refreshtoken", "authorization", "cookie", "secret",
        "apikey", "captcha", "captchacode", "captchakey", "pat", "jwt");

    private static final Pattern SENSITIVE_JSON = Pattern.compile(
        "(?i)\"([a-z0-9_]*(?:password|token|secret|apikey|captcha|authorization|cookie)[a-z0-9_]*)\"\\s*:\\s*\"[^\"]*\"");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");

    private final OperationLogService operationLogService;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    public OperationLogAspect(OperationLogService operationLogService, UserMapper userMapper,
        ObjectMapper objectMapper) {
        this.operationLogService = operationLogService;
        this.userMapper = userMapper;
        this.objectMapper = objectMapper;
    }

    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long startedAt = System.currentTimeMillis();
        try {
            Object result = joinPoint.proceed();
            record(joinPoint, operationLog, startedAt, null);
            return result;
        } catch (Throwable failure) {
            record(joinPoint, operationLog, startedAt, failure);
            throw failure;
        }
    }

    private void record(ProceedingJoinPoint joinPoint, OperationLog operationLog, long startedAt,
        Throwable failure) {
        try {
            HttpServletRequest request = currentRequest();
            Long userId = UserContext.get();
            com.aireview.entity.OperationLog entry = new com.aireview.entity.OperationLog();
            entry.setUserId(userId);
            entry.setUsername(resolveUsername(userId));
            entry.setModule(truncate(operationLog.module(), 64));
            entry.setAction(truncate(operationLog.action(), 64));
            entry.setHttpMethod(request == null ? "" : request.getMethod());
            entry.setUri(request == null ? "" : truncate(sanitize(request.getRequestURI()), MAX_URI_LENGTH));
            entry.setParams(serializeArgs(joinPoint.getArgs()));
            entry.setSuccess(failure == null);
            entry.setStatusCode(statusCode(failure));
            entry.setErrorMessage(failure == null ? null : truncate(sanitize(messageOf(failure)), MAX_ERROR_LENGTH));
            entry.setClientIp(request == null ? null : resolveClientIp(request));
            entry.setUserAgent(request == null ? null : truncate(sanitize(request.getHeader("User-Agent")),
                MAX_USER_AGENT_LENGTH));
            entry.setDurationMs(System.currentTimeMillis() - startedAt);
            // 从 MDC 取出本次请求的 traceId（由 RequestLoggingFilter 写入），
            // 使操作日志与运行日志同一条链路，排查时可按 traceId 两边对照
            entry.setTraceId(truncate(MDC.get(RequestLoggingFilter.TRACE_ID_MDC_KEY), MAX_TRACE_ID_LENGTH));
            entry.setCreatedAt(LocalDateTime.now());
            operationLogService.record(entry);
        } catch (Exception loggingFailure) {
            // 审计失败不能影响业务，只记一条 warn，完整堆栈留给排查
            log.warn("写入操作日志失败 module={} action={}: {}", operationLog.module(),
                operationLog.action(), loggingFailure.getMessage());
        }
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    private String resolveUsername(Long userId) {
        if (userId == null) {
            return null;
        }
        try {
            User user = userMapper.selectById(userId);
            return user == null ? null : truncate(user.getUsername(), 64);
        } catch (Exception exception) {
            return null;
        }
    }

    /** 参数序列化：跳过 Servlet 对象、校验结果与文件流，文件只留文件名与大小。 */
    private String serializeArgs(Object[] args) {
        List<Object> collected = new ArrayList<>();
        for (Object arg : args) {
            if (arg == null || arg instanceof ServletRequest || arg instanceof ServletResponse
                || arg instanceof BindingResult) {
                continue;
            }
            if (arg instanceof MultipartFile file) {
                collected.add(Map.of("fileName", safe(file.getOriginalFilename()), "size", file.getSize()));
                continue;
            }
            if (arg instanceof MultipartFile[] files) {
                for (MultipartFile file : files) {
                    collected.add(Map.of("fileName", safe(file.getOriginalFilename()), "size", file.getSize()));
                }
                continue;
            }
            collected.add(arg);
        }
        if (collected.isEmpty()) {
            return null;
        }
        try {
            Object payload = collected.size() == 1 ? collected.get(0) : collected;
            return truncate(maskSensitive(objectMapper.writeValueAsString(payload)), MAX_PARAMS_LENGTH);
        } catch (Exception exception) {
            return "[参数序列化失败]";
        }
    }

    /** JSON 中的敏感字段值替换为 ***，例如 {"password":"***"}。 */
    static String maskSensitive(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        String masked = SENSITIVE_JSON.matcher(json).replaceAll(match ->
            "\"" + match.group(1) + "\":\"***\"");
        // 兜底：非 JSON 文本里出现 key=value / key: value 形式时同样脱敏
        for (String key : SENSITIVE_KEYS) {
            masked = masked.replaceAll("(?i)(" + Pattern.quote(key) + "\\s*[=:]\\s*)([^\\s,;\"'}]+)",
                "$1***");
        }
        return masked;
    }

    private static int statusCode(Throwable failure) {
        if (failure == null) {
            return 200;
        }
        if (failure instanceof BusinessException business) {
            return business.getCode();
        }
        if (failure instanceof MethodArgumentTypeMismatchException) {
            return 400;
        }
        if (failure instanceof IllegalArgumentException) {
            return 400;
        }
        return 500;
    }

    private static String messageOf(Throwable failure) {
        if (failure instanceof org.springframework.web.bind.MethodArgumentNotValidException invalid) {
            var fieldError = invalid.getBindingResult().getFieldError();
            return fieldError == null ? "参数校验失败" : fieldError.getDefaultMessage();
        }
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String candidate = firstForwarded(request.getHeader("X-Forwarded-For"));
        if (isBlank(candidate)) {
            candidate = request.getHeader("X-Real-IP");
        }
        if (isBlank(candidate)) {
            candidate = request.getRemoteAddr();
        }
        String cleaned = truncate(sanitize(candidate), MAX_IP_LENGTH);
        return cleaned.isEmpty() ? "unknown" : cleaned;
    }

    private static String firstForwarded(String header) {
        if (header == null) {
            return null;
        }
        int comma = header.indexOf(',');
        return (comma < 0 ? header : header.substring(0, comma)).trim();
    }

    /** 去掉控制字符（含换行/制表符），防止请求头/路径注入日志。 */
    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return CONTROL_CHARS.matcher(value).replaceAll("");
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength - 1) + "…";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
