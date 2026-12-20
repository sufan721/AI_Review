// 本类所在的包：Controller 层
package com.aireview.controller;

// 统一响应包装类
import com.aireview.common.Result;
// 大屏 DTO 集合
import com.aireview.dto.DashboardVO;
// 大屏服务接口
import com.aireview.service.DashboardService;
// GET 请求映射
import org.springframework.web.bind.annotation.GetMapping;
// 类级请求路径前缀
import org.springframework.web.bind.annotation.RequestMapping;
// 查询字符串参数
import org.springframework.web.bind.annotation.RequestParam;
// REST 控制器注解
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人资源大屏（任意登录用户可用）。
 *
 * <p>与 {@code /api/admin/dashboard} 的区别：这里所有接口的数据范围恒为当前登录用户，
 * 不接受 userId 参数，也不提供用户列表/排行，避免普通用户看到他人用量。
 */
@RestController
// 所有接口统一前缀 /api/dashboard
@RequestMapping("/api/dashboard")
public class MyDashboardController {
    // 大屏服务
    private final DashboardService dashboardService;

    // 构造器注入大屏服务
    public MyDashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** 我的汇总：Token / 存储 / 今日用量。 */
    @GetMapping("/overview")
    public Result<DashboardVO.Overview> overview() {
        // 返回个人汇总（服务层从登录上下文取当前用户）
        return Result.ok(dashboardService.personalOverview());
    }

    /** 我的 Token 趋势：日 / 周 / 月，范围恒为本人。 */
    @GetMapping("/trend")
    public Result<DashboardVO.Trend> trend(
        // 粒度（默认 day）
        @RequestParam(required = false, defaultValue = "day") String granularity,
        // 范围（可选）
        @RequestParam(required = false) Integer range) {
        // 返回个人趋势
        return Result.ok(dashboardService.personalTrend(granularity, range));
    }

    /** 我的详情：场景分布 + 最近调用。 */
    @GetMapping("/detail")
    public Result<DashboardVO.UserDetail> detail() {
        // 返回个人详情
        return Result.ok(dashboardService.personalDetail());
    }
}
