// 本类所在的包：service 层
package com.aireview.service;

// 分页结果包装类
import com.aireview.common.PageResult;
// 操作日志展示对象
import com.aireview.dto.OperationLogVO;
// 操作日志实体
import com.aireview.entity.OperationLog;
// 操作日志 Mapper
import com.aireview.mapper.OperationLogMapper;
// MyBatis-Plus Lambda 条件构造器
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
// MyBatis-Plus 条件构造工具
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
// MyBatis-Plus 分页对象
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
// 列表集合类型
import java.util.List;
// Spring 服务组件注解
import org.springframework.stereotype.Service;

/** 操作日志：由 {@code OperationLogAspect} 写入，管理员按模块 / 用户 / 结果分页查询。 */
@Service
public class OperationLogService {
    // 每页条数上限
    static final int MAX_PAGE_SIZE = 100;
    // 关键字长度上限
    static final int MAX_KEYWORD_LENGTH = 100;

    // 操作日志 Mapper
    private final OperationLogMapper operationLogMapper;

    // 构造器注入 Mapper
    public OperationLogService(OperationLogMapper operationLogMapper) {
        this.operationLogMapper = operationLogMapper;
    }

    /** 写入一条操作日志；失败向上抛，由切面捕获后只打 warn，不影响业务。 */
    public void record(OperationLog entry) {
        // 落库
        operationLogMapper.insert(entry);
    }

    /**
     * 分页查询操作日志，供管理员在日志中心查看。
     *
     * <p>对入参做安全钳制：页码最小 1，每页条数限定在 [1, {@link #MAX_PAGE_SIZE}]；
     * 筛选条件都先 {@link #trimToNull} 去空白，空值不参与过滤，关键字超长时截断。
     * 结果按 id 倒序（最新在前）。
     *
     * @param page     页码，从 1 开始
     * @param size     每页条数
     * @param module   模块精确匹配，可空
     * @param username 操作人用户名模糊匹配，可空
     * @param success  成功 / 失败精确匹配，可空表示全部
     * @param keyword  关键字，对 URI 与动作模糊匹配，可空
     * @return 分页结果，含当前页记录、总数、页码与每页条数
     */
    public PageResult<OperationLogVO> page(int page, int size, String module, String username,
        Boolean success, String keyword) {
        // 参数钳制
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        // 构造查询条件
        LambdaQueryWrapper<OperationLog> query = Wrappers.<OperationLog>lambdaQuery();
        // 模块精确匹配
        String safeModule = trimToNull(module);
        if (safeModule != null) {
            query.eq(OperationLog::getModule, safeModule);
        }
        // 操作人用户名模糊匹配
        String safeUsername = trimToNull(username);
        if (safeUsername != null) {
            query.like(OperationLog::getUsername, safeUsername);
        }
        // 成功 / 失败精确匹配
        if (success != null) {
            query.eq(OperationLog::getSuccess, success);
        }
        // 关键字对 URI 与动作模糊匹配，超长截断
        String safeKeyword = trimToNull(keyword);
        if (safeKeyword != null) {
            String trimmed = safeKeyword.length() > MAX_KEYWORD_LENGTH
                ? safeKeyword.substring(0, MAX_KEYWORD_LENGTH) : safeKeyword;
            // URI 或动作任一命中即匹配
            query.and(wrapper -> wrapper.like(OperationLog::getUri, trimmed)
                .or().like(OperationLog::getAction, trimmed));
        }
        // 按 id 倒序
        query.orderByDesc(OperationLog::getId);

        // 分页查询
        Page<OperationLog> result = operationLogMapper.selectPage(new Page<>(safePage, safeSize), query);
        // 实体转展示对象
        List<OperationLogVO> records = result.getRecords().stream()
            .map(OperationLogService::toVO)
            .toList();
        return PageResult.of(records, result.getTotal(), safePage, safeSize);
    }

    /** 实体转展示对象：把数据库行映射为对外返回的 {@link OperationLogVO}。 */
    private static OperationLogVO toVO(OperationLog log) {
        return new OperationLogVO(log.getId(), log.getUserId(), log.getUsername(), log.getModule(),
            log.getAction(), log.getHttpMethod(), log.getUri(), log.getParams(), log.getSuccess(),
            log.getStatusCode(), log.getErrorMessage(), log.getClientIp(), log.getUserAgent(),
            log.getDurationMs(), log.getTraceId(), log.getCreatedAt());
    }

    /** 去首尾空白，空串返回 null，使空筛选条件不参与 SQL 过滤。 */
    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
