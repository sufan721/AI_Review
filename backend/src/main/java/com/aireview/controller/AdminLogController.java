// 本类所在的包：Controller 层
// 日志--后端：运行日志、登录日志和操作日志查询接口。
package com.aireview.controller;

// 分页结果包装类
import com.aireview.common.PageResult;
// 统一响应包装类
import com.aireview.common.Result;
// 登录日志展示对象
import com.aireview.dto.LoginLogVO;
// 操作日志展示对象
import com.aireview.dto.OperationLogVO;
// 运行日志分页结果
import com.aireview.logging.LogPage;
// 运行日志查询服务
import com.aireview.logging.LogQueryService;
// 角色鉴权注解：仅管理员可访问
import com.aireview.security.RequireRole;
// 登录日志服务
import com.aireview.service.LoginLogService;
// 操作日志服务
import com.aireview.service.OperationLogService;
// GET 请求映射
import org.springframework.web.bind.annotation.GetMapping;
// 类级请求路径前缀
import org.springframework.web.bind.annotation.RequestMapping;
// 查询字符串参数
import org.springframework.web.bind.annotation.RequestParam;
// REST 控制器注解
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员日志中心接口，三类日志各有独立来源：
 *
 * <ul>
 *   <li>{@code GET /api/admin/logs}：运行日志，直接读 Logback 文件，不建表、不接受任意路径；</li>
 *   <li>{@code GET /api/admin/logs/logins}：登录日志，读 {@code sys_login_log}；</li>
 *   <li>{@code GET /api/admin/logs/operations}：操作日志，读 {@code sys_operation_log}。</li>
 * </ul>
 *
 * 仅 {@code ROLE_ADMIN} 可访问。
 */
@RestController
// 所有接口统一前缀 /api/admin/logs
@RequestMapping("/api/admin/logs")
public class AdminLogController {

    // 运行日志查询服务
    private final LogQueryService logQueryService;
    // 登录日志服务
    private final LoginLogService loginLogService;
    // 操作日志服务
    private final OperationLogService operationLogService;

    // 构造器注入三个服务
    public AdminLogController(LogQueryService logQueryService, LoginLogService loginLogService,
        OperationLogService operationLogService) {
        this.logQueryService = logQueryService;
        this.loginLogService = loginLogService;
        this.operationLogService = operationLogService;
    }

    /**
     * 运行日志：直接读 Logback 文件（不建表、不接受任意路径），按级别、关键字与 traceId 筛选。
     *
     * @param page    页码，从 1 开始，缺省 1
     * @param size    每页条数，缺省 20，服务端会钳制上限
     * @param level   日志级别（INFO / WARN / ERROR / DEBUG / TRACE），可空
     * @param keyword 关键字，对消息与原始行做大小写不敏感匹配，可空
     * @param traceId 精确匹配某条链路的 traceId，可空
     * @return 按时间倒序的分页日志结果
     */
    @GetMapping
    @RequireRole("ROLE_ADMIN")
    public Result<LogPage> logs(
        // 页码，缺省 1
        @RequestParam(defaultValue = "1") int page,
        // 每页条数，缺省 20
        @RequestParam(defaultValue = "20") int size,
        // 日志级别（可空）
        @RequestParam(required = false) String level,
        // 关键字（可空）
        @RequestParam(required = false) String keyword,
        // traceId（可空）
        @RequestParam(required = false) String traceId) {
        // 返回运行日志分页结果
        return Result.ok(logQueryService.query(page, size, level, keyword, traceId));
    }

    /**
     * 登录日志：读 {@code sys_login_log}，按用户名、登录方式、成功与否筛选。
     *
     * @param page      页码，从 1 开始，缺省 1
     * @param size      每页条数，缺省 20，上限 100
     * @param username  用户名模糊匹配，可空
     * @param loginType 登录方式精确匹配（如 password / sso），可空
     * @param success   是否只查成功 / 失败，可空表示全部
     * @param keyword   关键字，对说明与客户端 IP 模糊匹配，可空
     * @return 登录日志分页结果
     */
    @GetMapping("/logins")
    @RequireRole("ROLE_ADMIN")
    public Result<PageResult<LoginLogVO>> logins(
        // 页码
        @RequestParam(defaultValue = "1") int page,
        // 每页条数
        @RequestParam(defaultValue = "20") int size,
        // 用户名
        @RequestParam(required = false) String username,
        // 登录方式
        @RequestParam(required = false) String loginType,
        // 是否成功
        @RequestParam(required = false) Boolean success,
        // 关键字
        @RequestParam(required = false) String keyword) {
        // 返回登录日志分页结果
        return Result.ok(loginLogService.page(page, size, username, loginType, success, keyword));
    }

    /**
     * 操作日志：读 {@code sys_operation_log}，按模块、操作人、成功与否筛选。
     *
     * @param page     页码，从 1 开始，缺省 1
     * @param size     每页条数，缺省 20，上限 100
     * @param module   业务模块精确匹配（如「笔记」），可空
     * @param username 操作人用户名模糊匹配，可空
     * @param success  是否只查成功 / 失败，可空表示全部
     * @param keyword  关键字，对 URI 与动作模糊匹配，可空
     * @return 操作日志分页结果
     */
    @GetMapping("/operations")
    @RequireRole("ROLE_ADMIN")
    public Result<PageResult<OperationLogVO>> operations(
        // 页码
        @RequestParam(defaultValue = "1") int page,
        // 每页条数
        @RequestParam(defaultValue = "20") int size,
        // 模块
        @RequestParam(required = false) String module,
        // 用户名
        @RequestParam(required = false) String username,
        // 是否成功
        @RequestParam(required = false) Boolean success,
        // 关键字
        @RequestParam(required = false) String keyword) {
        // 返回操作日志分页结果
        return Result.ok(operationLogService.page(page, size, module, username, success, keyword));
    }
}
