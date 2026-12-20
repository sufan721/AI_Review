package com.aireview.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class PasswordEncoderConfig {
    // 登录认证--后端：BCrypt 单向哈希存储密码，不保存明文口令。
    @Bean
    public PasswordEncoder passwordEncoder() {
        // cost=12 比默认 10 更抗离线破解；盐值内嵌于哈希，无需单独存盐
        return new BCryptPasswordEncoder(12);
    }
}
