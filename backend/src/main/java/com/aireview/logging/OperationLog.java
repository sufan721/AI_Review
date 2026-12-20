// 本类所在的包：日志相关组件
package com.aireview.logging;

// 注解目标类型枚举：方法
import java.lang.annotation.ElementType;
// 注解保留策略枚举：运行时
import java.lang.annotation.Retention;
// 注解保留策略：RUNTIME
import java.lang.annotation.RetentionPolicy;
// 注解目标：Target
import java.lang.annotation.Target;

/**
 * 标记需要写入操作日志的接口。
 *
 * <p>由 {@link OperationLogAspect} 拦截：接口正常返回或抛异常都会落一条
 * {@code sys_operation_log}，失败原因只记录脱敏后的异常摘要。
 *
 * <p>只标注「有副作用」的接口（新建 / 修改 / 删除 / 配置变更 / 恢复等），
 * 查询类接口不标注，避免把操作日志写成访问日志。
 */
// 该注解只能标注在方法上
@Target(ElementType.METHOD)
// 运行时保留，供切面反射读取
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {
    /** 业务模块，如「笔记」「成员管理」。 */
    String module();

    /** 操作动作，如「新建笔记」「删除成员」。 */
    String action();
}
