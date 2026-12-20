// 本类所在的包：Mapper 层
package com.aireview.mapper;

// 场景分布聚合行 DTO
import com.aireview.dto.DashboardSceneRow;
// 存储占用聚合行 DTO
import com.aireview.dto.DashboardStorageRow;
// 趋势聚合行 DTO
import com.aireview.dto.DashboardTrendRow;
// 用户 Token 聚合行 DTO
import com.aireview.dto.DashboardUserUsageRow;
// 本地日期时间：聚合查询的起始时间参数
import java.time.LocalDateTime;
// 列表集合类型
import java.util.List;
// MyBatis Mapper 注解
import org.apache.ibatis.annotations.Mapper;
// MyBatis 参数名注解：SQL 里用 #{from} / #{userId} 引用
import org.apache.ibatis.annotations.Param;

/**
 * 数字大屏聚合查询 Mapper。
 *
 * <p>这里只做 GROUP BY 聚合，不返回明细，避免大屏把明细表整体扫进内存。
 * 具体 SQL 见 {@code resources/mapper/DashboardMapper.xml}。
 */
@Mapper
public interface DashboardMapper {

    /** 按用户汇总 Token 用量（可限定起始时间，from 为空表示全时段）。 */
    List<DashboardUserUsageRow> sumTokensByUser(@Param("from") LocalDateTime from);

    /** 按用户汇总存储占用：附件 + 文档 + 笔记正文。 */
    List<DashboardStorageRow> sumStorageByUser();

    /** 按天汇总 Token（bucket = yyyy-MM-dd）。 */
    List<DashboardTrendRow> trendByDay(@Param("from") LocalDateTime from, @Param("userId") Long userId);

    /** 按周汇总（bucket = 该周周一 yyyy-MM-dd）。 */
    List<DashboardTrendRow> trendByWeek(@Param("from") LocalDateTime from, @Param("userId") Long userId);

    /** 按月汇总（bucket = yyyy-MM）。 */
    List<DashboardTrendRow> trendByMonth(@Param("from") LocalDateTime from, @Param("userId") Long userId);

    /** 某用户的场景分布（按场景分组，按 Token 降序）。 */
    List<DashboardSceneRow> sceneBreakdown(@Param("userId") Long userId);
}
