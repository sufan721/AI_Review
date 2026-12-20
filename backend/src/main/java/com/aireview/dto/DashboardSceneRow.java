// 本类所在的包：DTO 层
package com.aireview.dto;

// Lombok：自动生成 getter/setter
import lombok.Data;

/** 大屏聚合行：某场景（CHAT/RAG/TEST 等）的 Token 汇总。 */
@Data
public class DashboardSceneRow {
    // 场景码（如 CHAT 普通聊天 / RAG 知识库问答）
    private String scene;
    // 该场景累计 Token（聚合结果可能为 NULL，服务层补 0）
    private Long tokens;
    // 该场景累计调用次数
    private Long calls;
}
