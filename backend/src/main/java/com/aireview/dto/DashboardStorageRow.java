// 本类所在的包：DTO 层
package com.aireview.dto;

// Lombok：自动生成 getter/setter
import lombok.Data;

/** 大屏聚合行：某用户的存储占用（附件 + 文档 + 笔记正文）。 */
@Data
public class DashboardStorageRow {
    // 用户 id
    private Long userId;
    // 存储占用字节数（聚合结果可能为 NULL，服务层补 0）
    private Long bytes;
}
