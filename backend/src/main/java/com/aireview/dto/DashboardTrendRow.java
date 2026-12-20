// 本类所在的包：DTO 层
package com.aireview.dto;

// Lombok：自动生成 getter/setter
import lombok.Data;

/** 大屏聚合行：某个时间桶（天/周/月）的 Token 汇总。 */
@Data
public class DashboardTrendRow {
    /** 桶标签：天=2026-12-09；周=ISO 周一日期；月=2026-12。 */
    private String bucket;
    // 该桶累计 Token
    private Long tokens;
    // 该桶累计调用次数
    private Long calls;
}
