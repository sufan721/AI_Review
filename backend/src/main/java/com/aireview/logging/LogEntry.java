// 本类所在的包：日志相关组件
package com.aireview.logging;

/**
 * 单条日志记录。{@code raw} 为脱敏后的完整日志行，{@code message} 为解析出的消息部分；
 * 两者都经过敏感信息（密码 / Token / Authorization / Cookie 等）过滤，不会泄露敏感内容。
 */
public record LogEntry(
    String timestamp, // 日志时间戳（yyyy-MM-dd HH:mm:ss.SSS）
    String level,     // 日志级别（INFO / WARN / ERROR / DEBUG / TRACE）
    String traceId,   // 链路跟踪 id（可能为 null）
    String logger,    // 输出该日志的 logger 名称
    String message,   // 解析出的消息部分（已脱敏）
    String raw        // 完整日志行（已脱敏）
) {
}
