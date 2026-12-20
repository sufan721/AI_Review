// 本类所在的包：日志相关组件
package com.aireview.logging;

// 列表集合类型
import java.util.List;

/**
 * 运行日志分页结果，按时间倒序（最新的在前）。
 *
 * @param items   当前页的日志条目
 * @param page    当前页码
 * @param size    每页条数
 * @param total   筛选后的日志总条数
 * @param hasMore 是否还有下一页（前端据此显示「加载更多」）
 */
public record LogPage(List<LogEntry> items, int page, int size, long total, boolean hasMore) {
    /** 构造一个空结果，用于文件不存在 / 无匹配 / 页码越界等场景。 */
    public static LogPage empty(int page, int size) {
        return new LogPage(List.of(), page, size, 0, false);
    }
}
