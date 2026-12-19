package com.aireview.mapper;

import com.aireview.entity.LoginLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 【日志中心】登录日志 Mapper，对应表 {@code sys_login_log}。
 * 继承 MyBatis-Plus 的 BaseMapper，无需手写 SQL：写入用 insert，分页查询用 selectPage。
 */
public interface LoginLogMapper extends BaseMapper<LoginLog> {
}
