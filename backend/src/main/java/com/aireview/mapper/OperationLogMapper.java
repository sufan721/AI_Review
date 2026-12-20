// 本类所在的包：Mapper 层
package com.aireview.mapper;

// 操作日志实体
import com.aireview.entity.OperationLog;
// MyBatis-Plus 基础 Mapper
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 【日志中心】操作日志 Mapper，对应表 {@code sys_operation_log}。
 * 继承 MyBatis-Plus 的 BaseMapper，无需手写 SQL：由 OperationLogAspect 切面调用 insert 写入，
 * OperationLogService 用 selectPage 分页查询。
 */
public interface OperationLogMapper extends BaseMapper<OperationLog> {
}
