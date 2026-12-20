// 本类所在的包：DTO 层
package com.aireview.dto;

// 本地日期时间：最近活跃时间字段
import java.time.LocalDateTime;
// Lombok：自动生成 getter/setter
import lombok.Data;

/** 大屏聚合行：某用户的 Token 汇总。 */
@Data
public class DashboardUserUsageRow {
    // 用户 id
    private Long userId;
    // 该用户累计 Token
    private Long tokens;
    // 该用户累计调用次数
    private Long calls;
    // 该用户最近一次调用时间（可能为空）
    private LocalDateTime lastActiveAt;
}
