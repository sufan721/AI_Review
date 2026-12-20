// 本类所在的包：service 层
package com.aireview.service;

// 分页结果包装类
import com.aireview.common.PageResult;
// 登录日志展示对象
import com.aireview.dto.LoginLogVO;
// 登录日志实体
import com.aireview.entity.LoginLog;
// 登录日志 Mapper
import com.aireview.mapper.LoginLogMapper;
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

/**
 * 登录审计：登录/SSO 时写入；管理员按用户名、登录方式与结果分页查询。
 * 失败原因只进日志与审计表，不进对外响应。
 */
@Service
public class LoginLogService {
    // 每页条数上限
    static final int MAX_PAGE_SIZE = 100;
    // 关键字长度上限
    static final int MAX_KEYWORD_LENGTH = 100;

    // 登录日志 Mapper
    private final LoginLogMapper loginLogMapper;

    // 构造器注入 Mapper
    public LoginLogService(LoginLogMapper loginLogMapper) {
        this.loginLogMapper = loginLogMapper;
    }

    /**
     * 写入一条登录日志，供登录 / SSO 各分支调用（成功与失败都记）。
     *
     * @param username  尝试登录的用户名
     * @param loginType 登录方式，如 password / sso
     * @param success   是否登录成功
     * @param ip        客户端 IP
     * @param userAgent 客户端 User-Agent
     * @param message   说明（成功提示或失败原因），不进对外响应
     */
    public void record(String username, String loginType, boolean success, String ip,
        String userAgent, String message) {
        // 组装实体并逐字段赋值
        LoginLog log = new LoginLog();
        log.setUsername(username);
        log.setLoginType(loginType);
        log.setSuccess(success);
        log.setClientIp(ip);
        log.setUserAgent(userAgent);
        log.setMessage(message);
        // 落库
        loginLogMapper.insert(log);
    }

    /**
     * 分页查询登录日志，供管理员在日志中心查看。
     *
     * <p>页码最小 1，每页条数限定在 [1, {@link #MAX_PAGE_SIZE}]；空筛选条件被
     * {@link #trimToNull} 忽略，关键字对说明与客户端 IP 模糊匹配。结果按 id 倒序。
     *
     * @param page      页码，从 1 开始
     * @param size      每页条数
     * @param username  用户名模糊匹配，可空
     * @param loginType 登录方式精确匹配，可空
     * @param success   成功 / 失败精确匹配，可空表示全部
     * @param keyword   关键字，对说明与客户端 IP 模糊匹配，可空
     * @return 分页结果
     */
    public PageResult<LoginLogVO> page(int page, int size, String username, String loginType,
        Boolean success, String keyword) {
        // 页码最小 1，每页条数夹在 [1, MAX_PAGE_SIZE] 之间，防止非法分页参数
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        // 构造查询条件
        LambdaQueryWrapper<LoginLog> query = Wrappers.<LoginLog>lambdaQuery();
        // 用户名模糊匹配；空串 / 纯空白视为未筛选
        String safeUsername = trimToNull(username);
        if (safeUsername != null) {
            query.like(LoginLog::getUsername, safeUsername);
        }
        // 登录方式精确匹配（如 password / sso）
        String safeType = trimToNull(loginType);
        if (safeType != null) {
            query.eq(LoginLog::getLoginType, safeType);
        }
        // 成功 / 失败精确匹配，success 为 null 表示不过滤
        if (success != null) {
            query.eq(LoginLog::getSuccess, success);
        }
        // 关键字对说明与客户端 IP 模糊匹配，先截断到 MAX_KEYWORD_LENGTH 防止超长输入
        String safeKeyword = trimToNull(keyword);
        if (safeKeyword != null) {
            String trimmed = safeKeyword.length() > MAX_KEYWORD_LENGTH
                ? safeKeyword.substring(0, MAX_KEYWORD_LENGTH) : safeKeyword;
            // 说明或客户端 IP 任一命中即匹配
            query.and(wrapper -> wrapper.like(LoginLog::getMessage, trimmed)
                .or().like(LoginLog::getClientIp, trimmed));
        }
        // 结果按 id 倒序，即最新的登录日志在前
        query.orderByDesc(LoginLog::getId);

        // 分页查询
        Page<LoginLog> result = loginLogMapper.selectPage(new Page<>(safePage, safeSize), query);
        // 实体转展示对象，返回分页结果
        List<LoginLogVO> records = result.getRecords().stream()
            .map(LoginLogService::toVO)
            .toList();
        return PageResult.of(records, result.getTotal(), safePage, safeSize);
    }

    /** 实体转展示对象，映射为对外返回的 {@link LoginLogVO}。 */
    private static LoginLogVO toVO(LoginLog log) {
        return new LoginLogVO(log.getId(), log.getUsername(), log.getLoginType(), log.getSuccess(),
            log.getClientIp(), log.getUserAgent(), log.getMessage(), log.getCreatedAt());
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
