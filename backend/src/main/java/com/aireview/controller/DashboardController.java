// 本类所在的包：Controller 层
// 仪表盘--后端：用户排名、Token 用量和存储统计接口。
package com.aireview.controller;

// 统一响应包装类：把数据包成 Result
import com.aireview.common.Result;
// 大屏 DTO 集合
import com.aireview.dto.DashboardVO;
// 角色鉴权注解：限定仅管理员可访问
import com.aireview.security.RequireRole;
// 大屏服务接口
import com.aireview.service.DashboardService;
// 列表集合类型
import java.util.List;
// GET 请求映射
import org.springframework.web.bind.annotation.GetMapping;
// 路径变量参数
import org.springframework.web.bind.annotation.PathVariable;
// 类级请求路径前缀
import org.springframework.web.bind.annotation.RequestMapping;
// 查询字符串参数
import org.springframework.web.bind.annotation.RequestParam;
// REST 控制器注解
import org.springframework.web.bind.annotation.RestController;

/**
 * 数字大屏数据接口（仅管理员）。
 *
 * <p>大屏只读：Token 用量来自 {@code token_usage} 明细，存储占用由附件/文档/笔记实时汇总。
 * 前端按可配置的刷新间隔轮询；服务层内部用短 TTL 缓存 + 版本号失效兼顾性能与新鲜度。
 */
@RestController
// 所有接口统一前缀 /api/admin/dashboard
@RequestMapping("/api/admin/dashboard")
public class DashboardController {
    // 大屏服务
    private final DashboardService dashboardService;

    // 构造器注入大屏服务
    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** 顶部汇总卡片。 */
    @GetMapping("/overview")
    // 仅管理员角色可访问
    @RequireRole("ROLE_ADMIN")
    public Result<DashboardVO.Overview> overview() {
        // 返回服务层计算的顶部汇总
        return Result.ok(dashboardService.overview());
    }

    /** 用户排行 / 筛选。 */
    @GetMapping("/users")
    @RequireRole("ROLE_ADMIN")
    public Result<List<DashboardVO.UserRow>> users(
        // 关键字（可选）
        @RequestParam(required = false) String keyword,
        // 排序字段（默认 token）
        @RequestParam(required = false, defaultValue = "token") String sort,
        // 排序方向（默认 desc）
        @RequestParam(required = false, defaultValue = "desc") String order) {
        // 返回用户列表
        return Result.ok(dashboardService.users(keyword, sort, order));
    }

    /** Token 消耗趋势：day / week / month，可只看某个用户。 */
    @GetMapping("/trend")
    @RequireRole("ROLE_ADMIN")
    public Result<DashboardVO.Trend> trend(
        // 粒度（默认 day）
        @RequestParam(required = false, defaultValue = "day") String granularity,
        // 范围（可选）
        @RequestParam(required = false) Integer range,
        // 指定用户（可选，为空表示全站）
        @RequestParam(required = false) Long userId) {
        // 返回趋势数据
        return Result.ok(dashboardService.trend(granularity, range, userId));
    }

    /** 单用户详情：额度、场景分布、最近调用。 */
    @GetMapping("/users/{id}")
    @RequireRole("ROLE_ADMIN")
    public Result<DashboardVO.UserDetail> userDetail(
        // 路径中的用户 id
        @PathVariable Long id) {
        // 返回该用户详情
        return Result.ok(dashboardService.userDetail(id));
    }
}
