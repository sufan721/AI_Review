// 本类所在的包：日志相关组件
package com.aireview.logging;

// 业务异常：解析失败状态码时识别
import com.aireview.common.BusinessException;
// 用户实体：按 id 查用户名快照
import com.aireview.entity.User;
// 用户 Mapper
import com.aireview.mapper.UserMapper;
// 操作日志服务：真正落库
import com.aireview.service.OperationLogService;
// 当前登录用户上下文
import com.aireview.util.UserContext;
// Jackson 对象映射器：参数序列化
import com.fasterxml.jackson.databind.ObjectMapper;
// Servlet 请求 / 响应接口：用于跳过这些参数
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
// HTTP 请求对象
import jakarta.servlet.http.HttpServletRequest;
// 本地日期时间：日志创建时间
import java.time.LocalDateTime;
// 可扩容列表
import java.util.ArrayList;
// 列表集合类型
import java.util.List;
// Map 集合类型
import java.util.Map;
// Set 集合类型：敏感字段名集合
import java.util.Set;
// 正则：脱敏与清洗
import java.util.regex.Pattern;
// AOP 切入点对象
import org.aspectj.lang.ProceedingJoinPoint;
// Around 通知注解
import org.aspectj.lang.annotation.Around;
// 切面注解
import org.aspectj.lang.annotation.Aspect;
// 日志门面
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// MDC：取 traceId
import org.slf4j.MDC;
// Spring 排序接口
import org.springframework.core.Ordered;
// Spring 排序注解
import org.springframework.core.annotation.Order;
// Spring 组件注解
import org.springframework.stereotype.Component;
// 参数校验结果对象：跳过序列化
import org.springframework.validation.BindingResult;
// 请求上下文持有器：取当前 HTTP 请求
import org.springframework.web.context.request.RequestContextHolder;
// Servlet 请求属性包装
import org.springframework.web.context.request.ServletRequestAttributes;
// 方法参数类型不匹配异常
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
// 文件上传对象：只记录文件名与大小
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
// 最低优先级，确保在控制器调用链最外层执行
@Order(Ordered.LOWEST_PRECEDENCE)
public class OperationLogAspect {
    // 日志对象
    private static final Logger log = LoggerFactory.getLogger(OperationLogAspect.class);

    // 各字段长度上限，防止超长内容撑爆日志列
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

    // JSON 中 "敏感key":"value" 形式的整体匹配
    private static final Pattern SENSITIVE_JSON = Pattern.compile(
        "(?i)\"([a-z0-9_]*(?:password|token|secret|apikey|captcha|authorization|cookie)[a-z0-9_]*)\"\\s*:\\s*\"[^\"]*\"");
    // 控制字符（防日志注入）
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]");

    // 操作日志服务（落库）
    private final OperationLogService operationLogService;
    // 用户 Mapper（查用户名快照）
    private final UserMapper userMapper;
    // JSON 序列化器
    private final ObjectMapper objectMapper;

    // 构造器注入依赖
    public OperationLogAspect(OperationLogService operationLogService, UserMapper userMapper,
        ObjectMapper objectMapper) {
        this.operationLogService = operationLogService;
        this.userMapper = userMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 环绕通知：拦截标注了 {@code @OperationLog} 的方法。
     *
     * <p>流程：记录开始时间 → 执行目标方法 → 无论成功还是抛异常都调用
     * {@link #record} 落一条日志。异常在记录完成后原样抛出，交给全局异常处理器
     * 统一响应，切面本身不吞掉也不改写异常。
     *
     * @param joinPoint    切入点，提供目标方法的参数
     * @param operationLog 方法上的 {@link OperationLog} 注解，携带模块与动作
     * @return 目标方法的原始返回值
     * @throws Throwable 目标方法抛出的异常（原样上抛）
     */
    // 日志技术--1、日志技术--5：通过 AOP 环绕通知采集操作日志。
    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        // 记录目标方法开始时间戳
        long startedAt = System.currentTimeMillis();
        try {
            // 执行目标方法
            Object result = joinPoint.proceed();
            // 成功：记录日志（failure 为 null）
            record(joinPoint, operationLog, startedAt, null);
            return result;
        } catch (Throwable failure) {
            // 失败：记录日志后原样上抛
            record(joinPoint, operationLog, startedAt, failure);
            throw failure;
        }
    }

    /**
     * 组装并落库一条操作日志。
     *
     * <p>从请求上下文、{@link UserContext}、{@code MDC} 中收集操作人、HTTP 方法 / 路径、
     * 客户端 IP、User-Agent、traceId 与耗时；请求参数统一脱敏并截断，失败时记录
     * 状态码与异常摘要。整个方法被 try/catch 包住：写入失败只打一条 warn，
     * 绝不影响业务请求。
     *
     * @param joinPoint    切入点，用于取方法参数
     * @param operationLog 注解，提供模块 / 动作
     * @param startedAt    目标方法开始执行的毫秒时间戳，用于计算耗时
     * @param failure      目标方法抛出的异常；null 表示执行成功
     */
    private void record(ProceedingJoinPoint joinPoint, OperationLog operationLog, long startedAt,
        Throwable failure) {
        try {
            // 取当前 HTTP 请求（非 Web 线程可能为 null）
            HttpServletRequest request = currentRequest();
            // 取当前登录用户 id（匿名可能为 null）
            Long userId = UserContext.get();
            // 组装操作日志实体
            com.aireview.entity.OperationLog entry = new com.aireview.entity.OperationLog();
            entry.setUserId(userId);
            // 查并保存用户名快照（改名不影响历史日志）
            entry.setUsername(resolveUsername(userId));
            // 模块 / 动作截断到 64
            entry.setModule(truncate(operationLog.module(), 64));
            entry.setAction(truncate(operationLog.action(), 64));
            // HTTP 方法与路径（无请求时为 ""）
            entry.setHttpMethod(request == null ? "" : request.getMethod());
            entry.setUri(request == null ? "" : truncate(sanitize(request.getRequestURI()), MAX_URI_LENGTH));
            // 参数序列化（含脱敏与截断）
            entry.setParams(serializeArgs(joinPoint.getArgs()));
            // 成功 / 失败标记
            entry.setSuccess(failure == null);
            // 结果状态码
            entry.setStatusCode(statusCode(failure));
            // 失败原因摘要（成功为 null）
            entry.setErrorMessage(failure == null ? null : truncate(sanitize(messageOf(failure)), MAX_ERROR_LENGTH));
            // 客户端 IP 与 User-Agent
            entry.setClientIp(request == null ? null : resolveClientIp(request));
            entry.setUserAgent(request == null ? null : truncate(sanitize(request.getHeader("User-Agent")),
                MAX_USER_AGENT_LENGTH));
            // 耗时 = 当前时间 - 开始时间
            entry.setDurationMs(System.currentTimeMillis() - startedAt);
            // 从 MDC 取出本次请求的 traceId（由 RequestLoggingFilter 写入），
            // 使操作日志与运行日志同一条链路，排查时可按 traceId 两边对照
            entry.setTraceId(truncate(MDC.get(RequestLoggingFilter.TRACE_ID_MDC_KEY), MAX_TRACE_ID_LENGTH));
            // 创建时间
            entry.setCreatedAt(LocalDateTime.now());
            // 落库
            operationLogService.record(entry);
        } catch (Exception loggingFailure) {
            // 审计失败不能影响业务，只记一条 warn，完整堆栈留给排查
            log.warn("写入操作日志失败 module={} action={}: {}", operationLog.module(),
                operationLog.action(), loggingFailure.getMessage());
        }
    }

    /** 从 Spring 请求上下文取当前 HTTP 请求；非 Web 线程（如定时任务）返回 null。 */
    private static HttpServletRequest currentRequest() {
        // 请求属性是 ServletRequestAttributes 时取其 request
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }

    /**
     * 按 userId 查询用户名并保存为快照。
     *
     * <p>用户后续改名不会影响历史日志（日志里存的是当时的用户名）。查不到用户或
     * 查询异常时返回 null，日志仍会写入，只是 username 字段为空。
     */
    private String resolveUsername(Long userId) {
        if (userId == null) {
            return null;
        }
        try {
            // 查用户并取用户名截断
            User user = userMapper.selectById(userId);
            return user == null ? null : truncate(user.getUsername(), 64);
        } catch (Exception exception) {
            // 查询异常返回 null，不影响日志写入
            return null;
        }
    }

    /**
     * 参数序列化：跳过 Servlet 对象、校验结果与文件流，文件只留文件名与大小。
     *
     * <p>序列化成 JSON 后再统一脱敏、截断到 {@link #MAX_PARAMS_LENGTH}，
     * 避免把整个请求体原样塞进日志字段。序列化失败时返回占位字符串而不抛异常。
     */
    private String serializeArgs(Object[] args) {
        List<Object> collected = new ArrayList<>();
        for (Object arg : args) {
            // 跳过 null、Servlet 请求/响应、参数校验结果
            if (arg == null || arg instanceof ServletRequest || arg instanceof ServletResponse
                || arg instanceof BindingResult) {
                continue;
            }
            // 单个文件：只记录文件名与大小
            if (arg instanceof MultipartFile file) {
                collected.add(Map.of("fileName", safe(file.getOriginalFilename()), "size", file.getSize()));
                continue;
            }
            // 文件数组：逐个记录文件名与大小
            if (arg instanceof MultipartFile[] files) {
                for (MultipartFile file : files) {
                    collected.add(Map.of("fileName", safe(file.getOriginalFilename()), "size", file.getSize()));
                }
                continue;
            }
            // 其它参数原样收集
            collected.add(arg);
        }
        if (collected.isEmpty()) {
            return null;
        }
        try {
            // 单参数直接序列化该参数，多参数包成数组
            Object payload = collected.size() == 1 ? collected.get(0) : collected;
            // 序列化后脱敏并截断
            return truncate(maskSensitive(objectMapper.writeValueAsString(payload)), MAX_PARAMS_LENGTH);
        } catch (Exception exception) {
            // 序列化失败给占位串
            return "[参数序列化失败]";
        }
    }

    /**
     * JSON 中的敏感字段值替换为 {@code ***}，例如 {@code {"password":"***"}}。
     *
     * <p>两层处理：先用正则匹配 JSON 里 {@code "key":"value"} 形式的敏感字段整体替换；
     * 再遍历 {@link #SENSITIVE_KEYS} 对非 JSON 文本里 {@code key=value} / {@code key: value}
     * 形式做兜底脱敏，保证各种参数形态都不会把明文口令 / Token 写进日志。
     */
    static String maskSensitive(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        // 第一层：替换 JSON 中的 "敏感key":"value"
        String masked = SENSITIVE_JSON.matcher(json).replaceAll(match ->
            "\"" + match.group(1) + "\":\"***\"");
        // 兜底：非 JSON 文本里出现 key=value / key: value 形式时同样脱敏
        for (String key : SENSITIVE_KEYS) {
            masked = masked.replaceAll("(?i)(" + Pattern.quote(key) + "\\s*[=:]\\s*)([^\\s,;\"'}]+)",
                "$1***");
        }
        return masked;
    }

    /** 计算操作结果对应的状态码：成功 200，业务异常取自身 code，参数类异常 400，其余 500。 */
    private static int statusCode(Throwable failure) {
        if (failure == null) {
            return 200;
        }
        // 业务异常用其自带错误码
        if (failure instanceof BusinessException business) {
            return business.getCode();
        }
        // 参数类型不匹配 / 非法参数按 400
        if (failure instanceof MethodArgumentTypeMismatchException) {
            return 400;
        }
        if (failure instanceof IllegalArgumentException) {
            return 400;
        }
        // 其余按 500
        return 500;
    }

    /** 提取失败原因摘要：参数校验异常优先取字段级错误消息，无消息时退回异常类名。 */
    private static String messageOf(Throwable failure) {
        // 参数校验异常取字段级错误信息
        if (failure instanceof org.springframework.web.bind.MethodArgumentNotValidException invalid) {
            var fieldError = invalid.getBindingResult().getFieldError();
            return fieldError == null ? "参数校验失败" : fieldError.getDefaultMessage();
        }
        String message = failure.getMessage();
        // 无消息时退回异常类名
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    /**
     * 解析客户端真实 IP：依次取 {@code X-Forwarded-For} 首段、{@code X-Real-IP}，
     * 最后退回 {@code getRemoteAddr()}；结果脱敏截断，全空时返回 {@code "unknown"}。
     */
    private static String resolveClientIp(HttpServletRequest request) {
        // X-Forwarded-For 首段
        String candidate = firstForwarded(request.getHeader("X-Forwarded-For"));
        if (isBlank(candidate)) {
            candidate = request.getHeader("X-Real-IP");
        }
        if (isBlank(candidate)) {
            candidate = request.getRemoteAddr();
        }
        // 清洗截断
        String cleaned = truncate(sanitize(candidate), MAX_IP_LENGTH);
        return cleaned.isEmpty() ? "unknown" : cleaned;
    }

    /** 取 X-Forwarded-For 的第一个 IP（最靠近客户端的那个），去掉逗号后面的代理链。 */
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

    /** 按最大长度截断字符串，超长时末尾加省略号，避免超长内容撑爆日志字段。 */
    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength - 1) + "…";
    }

    /** null 安全转空字符串，用于文件名等可能为空的字段。 */
    private static String safe(String value) {
        return value == null ? "" : value;
    }

    /** 判断字符串是否为 null 或全空白。 */
    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
