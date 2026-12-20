// 本类所在的包：DTO 层
package com.aireview.dto;

// 本地日期时间：Overview 的更新时间字段
import java.time.LocalDateTime;
// 列表集合类型
import java.util.List;

/**
 * 数字大屏 DTO 集合。
 *
 * <p>额度口径：每个用户各自拥有 {@code tokenQuota} / {@code storageQuota}，
 * 全站总额度 = 单人额度 × 用户数；剩余额度不足时前端标红。
 */
public final class DashboardVO {

    // 私有构造器：工具容器类不允许实例化
    private DashboardVO() {
    }

    /** 顶部汇总卡片：全站/个人的 Token、存储、今日用量与活跃度。 */
    public record Overview(
        int userCount,          // 用户总数（个人视角恒为 1）
        long tokenUsed,         // 已用 Token
        long tokenQuota,        // Token 总额度
        long tokenRemaining,    // 剩余 Token（不足时已钳为 0）
        long storageUsed,       // 已用存储字节
        long storageQuota,      // 存储总额度字节
        long storageRemaining,  // 剩余存储字节
        long todayTokens,       // 今日 Token
        long todayCalls,        // 今日调用次数
        int activeUsers,        // 活跃用户数（有消耗的用户）
        long totalCalls,        // 累计调用次数
        LocalDateTime updatedAt // 数据生成时间
    ) {
    }

    /** 用户维度的一行：Token 与存储用量相对各自额度。 */
    public record UserRow(
        long userId,              // 用户 id
        String username,          // 登录名
        String nickname,          // 昵称（可能为空）
        long tokenUsed,           // 已用 Token
        long tokenQuota,          // Token 额度
        long tokenRemaining,      // 剩余 Token
        double tokenPercent,      // Token 使用百分比（0~100）
        long storageUsed,         // 已用存储
        long storageQuota,        // 存储额度
        long storageRemaining,    // 剩余存储
        double storagePercent,    // 存储使用百分比
        long callCount,           // 累计调用次数
        LocalDateTime lastActiveAt // 最近活跃时间（可能为空）
    ) {
    }

    /** 趋势图：按天/周/月的时间序列，缺口已补 0。 */
    public record Trend(
        String granularity,     // 粒度：day / week / month
        List<Point> points,     // 时间序列点位
        long totalTokens,       // 区间累计 Token
        long totalCalls         // 区间累计调用
    ) {

        /** 单个时间桶的点位：label 为桶标签，tokens/calls 为该桶数值。 */
        public record Point(String label, long tokens, long calls) {
        }
    }

    /** 单用户详情：额度行 + 场景分布 + 最近调用。 */
    public record UserDetail(
        UserRow user,          // 该用户的额度行
        List<Scene> scenes,    // 场景分布
        List<Call> recent      // 最近调用记录
    ) {

        /** 单个场景的聚合：tokens/calls 为该场景总量。 */
        public record Scene(String scene, long tokens, long calls) {
        }

        /** 一条调用明细：场景、模型、Token、时间。 */
        public record Call(String scene, String model, int tokens, LocalDateTime createdAt) {
        }
    }
}
