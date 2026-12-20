// 本类所在的包：DTO 层
package com.aireview.dto;

// 本地日期时间：登录时间字段
import java.time.LocalDateTime;

/**
 * 登录日志列表项。
 *
 * <p>由 {@code LoginLogService} 从 {@code sys_login_log} 实体映射而来，
 * 字段与实体一一对应，前端表格按时间 / 用户名 / 方式 / 结果 / IP / 说明展示。
 */
public record LoginLogVO(
    /** 日志主键。 */
    Long id,
    /** 尝试登录的用户名。 */
    String username,
    /** 登录方式。 */
    String loginType,
    /** 是否登录成功。 */
    Boolean success,
    /** 客户端 IP。 */
    String clientIp,
    /** 客户端 User-Agent。 */
    String userAgent,
    /** 成功提示或失败原因。 */
    String message,
    /** 登录发生时间。 */
    LocalDateTime createdAt
) {
}
