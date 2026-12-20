// 本类所在的包：实体层
package com.aireview.entity;

// MyBatis-Plus 主键策略枚举
import com.baomidou.mybatisplus.annotation.IdType;
// MyBatis-Plus 主键注解
import com.baomidou.mybatisplus.annotation.TableId;
// MyBatis-Plus 表名注解
import com.baomidou.mybatisplus.annotation.TableName;
// 本地日期时间：登录发生时间
import java.time.LocalDateTime;
// Lombok：自动生成 getter/setter
import lombok.Data;

/**
 * 登录审计日志，只写不读（读取仅用于日志中心后台查询），用于排查登录问题。
 *
 * <p>由 {@code LoginLogService} 在密码登录 / SSO 登录的每个分支写入，
 * 与 {@code sys_operation_log}（操作审计）互补，共用一个 traceId 关联运行日志。
 */
@Data
// 映射数据库表 sys_login_log
@TableName("sys_login_log")
public class LoginLog {
    // 主键，数据库自增
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 尝试登录的用户名。 */
    private String username;

    /** 登录方式，如 password / sso。 */
    private String loginType;

    /** 是否登录成功。 */
    private Boolean success;

    /** 客户端 IP。 */
    private String clientIp;

    /** 客户端 User-Agent。 */
    private String userAgent;

    /** 说明：成功提示或失败原因，不进对外响应。 */
    private String message;

    /** 登录发生时间。 */
    private LocalDateTime createdAt;
}
