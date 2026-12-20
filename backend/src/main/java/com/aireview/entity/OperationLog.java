// 本类所在的包：实体层
package com.aireview.entity;

// MyBatis-Plus 主键策略枚举
import com.baomidou.mybatisplus.annotation.IdType;
// MyBatis-Plus 主键注解
import com.baomidou.mybatisplus.annotation.TableId;
// MyBatis-Plus 表名注解
import com.baomidou.mybatisplus.annotation.TableName;
// 本地日期时间：操作发生时间
import java.time.LocalDateTime;
// Lombok：自动生成 getter/setter
import lombok.Data;

/**
 * 操作审计日志：记录谁在什么时间做了什么操作、结果如何。
 *
 * <p>由 {@code OperationLogAspect} 在标注了 {@code @OperationLog} 的接口执行完后写入，
 * 与 {@code sys_login_log}（登录审计）互补。参数已脱敏并截断，不保存明文口令 / Token。
 */
@Data
// 映射数据库表 sys_operation_log
@TableName("sys_operation_log")
public class OperationLog {
    // 主键，数据库自增
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 操作人 ID，匿名或系统操作为空。 */
    private Long userId;

    /** 操作人用户名快照，避免用户改名后历史日志对不上。 */
    private String username;

    /** 业务模块，如「笔记」「成员管理」。 */
    private String module;

    /** 操作动作，如「新建笔记」「删除成员」。 */
    private String action;

    /** HTTP 方法，如 POST / PUT / DELETE。 */
    private String httpMethod;

    /** 请求路径，如 /api/notes。 */
    private String uri;

    /** 请求参数（脱敏、截断后的 JSON）。 */
    private String params;

    /** true 成功 / false 失败。 */
    private Boolean success;

    /** 操作结果状态码：成功 200，失败为业务码 / 400 / 500。 */
    private Integer statusCode;

    /** 失败原因摘要（已脱敏截断），成功时为空。 */
    private String errorMessage;

    /** 客户端 IP（解析自 X-Forwarded-For / X-Real-IP / RemoteAddr）。 */
    private String clientIp;

    /** 客户端 User-Agent，用于排查环境问题。 */
    private String userAgent;

    /** 接口执行耗时（毫秒）。 */
    private Long durationMs;

    /** 与运行日志同一条链路的 traceId。 */
    private String traceId;

    /** 操作发生时间。 */
    private LocalDateTime createdAt;
}
