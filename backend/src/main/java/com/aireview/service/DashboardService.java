// 本类所在的包：service 层接口
package com.aireview.service;

// 大屏 DTO 集合（Overview/UserRow/Trend/UserDetail）
import com.aireview.dto.DashboardVO;
// 列表集合类型
import java.util.List;

/**
 * 数字大屏的数据聚合服务接口。
 *
 * <p>全部方法只读（查询统计），写操作（Token 记账、失效缓存）不在此处；
 * 分「全站（管理员）」与「个人（普通用户）」两套视角，个人视角数据范围恒为当前用户。
 */
public interface DashboardService {

    /** 顶部汇总：全站 Token / 存储 / 今日用量 / 活跃用户。 */
    DashboardVO.Overview overview();

    /**
     * 用户列表，支持按用户名/昵称筛选与按 Token、存储、调用次数排序。
     *
     * @param keyword 为空则不过滤
     * @param sort    token | storage | calls，其它值按 token
     * @param order   asc | desc，默认 desc
     */
    List<DashboardVO.UserRow> users(String keyword, String sort, String order);

    /**
     * Token 消耗趋势（时间序列）。
     *
     * @param granularity day | week | month
     * @param range       天：最近多少天（默认 30）；周/月：最近多少个周期（默认 12）
     * @param userId      为空表示全站
     */
    DashboardVO.Trend trend(String granularity, Integer range, Long userId);

    /** 单用户详情；用户不存在时抛 404。 */
    DashboardVO.UserDetail userDetail(long userId);

    // ---- 个人视角（普通用户）：数据范围恒为当前登录用户，不接收 userId 参数 ----

    /** 我的汇总：只统计当前用户的 Token / 存储 / 今日用量。 */
    DashboardVO.Overview personalOverview();

    /** 我的趋势：只统计当前用户。 */
    DashboardVO.Trend personalTrend(String granularity, Integer range);

    /** 我的详情：场景分布与最近调用。 */
    DashboardVO.UserDetail personalDetail();
}
