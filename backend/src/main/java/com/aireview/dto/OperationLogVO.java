// 本类所在的包：DTO 层
package com.aireview.dto;

// 本地日期时间：操作时间字段
import java.time.LocalDateTime;

/**
 * 操作日志列表项。参数已经脱敏并截断，可直接展示。
 *
 * <p>由 {@code OperationLogService} 从 {@code sys_operation_log} 实体映射而来，
 * 字段与实体一一对应，前端按需展开展示请求方法 / 路径、脱敏参数、失败原因与 traceId。
 */
public record OperationLogVO(
    /** 日志主键。 */
    Long id,
    /** 操作人 ID，匿名 / 系统操作为空。 */
    Long userId,
    /** 操作人用户名快照。 */
    String username,
    /** 业务模块，如「笔记」。 */
    String module,
    /** 操作动作，如「新建笔记」。 */
    String action,
    /** HTTP 方法。 */
    String httpMethod,
    /** 请求路径。 */
    String uri,
    /** 请求参数（脱敏、截断后的 JSON）。 */
    String params,
    /** 是否成功。 */
    Boolean success,
    /** 状态码。 */
    Integer statusCode,
    /** 失败原因摘要。 */
    String errorMessage,
    /** 客户端 IP。 */
    String clientIp,
    /** 客户端 User-Agent。 */
    String userAgent,
    /** 执行耗时（毫秒）。 */
    Long durationMs,
    /** 与运行日志同链路的 traceId。 */
    String traceId,
    /** 操作发生时间。 */
    LocalDateTime createdAt
) {
}
