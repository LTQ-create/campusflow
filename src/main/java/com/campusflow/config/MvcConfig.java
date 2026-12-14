package com.campusflow.config;

import com.campusflow.utils.LoginInterceptor;
import com.campusflow.utils.RedisConstants;
import com.campusflow.utils.RefreshTokenInterceptor;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC 双拦截器配置（黑马点评 MvcConfig 规范）
 */
@Configuration
public class MvcConfig implements WebMvcConfigurer {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${campusflow.login.token-ttl-minutes:30}")
    private long tokenTtlMinutes;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 1. Token 刷新拦截器：拦截所有请求，续期并注入 UserHolder
        registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate, tokenTtlMinutes))
                .addPathPatterns("/**")
                .order(0);

        // 2. 登录校验拦截器：放行公开接口，其余路径必须已登录
        registry.addInterceptor(new LoginInterceptor())
                .excludePathPatterns(
                        "/user/code",
                        "/user/register",
                        "/user/login",
                        "/activity/**",
                        "/metrics/**",
                        "/actuator/**",
                        "/swagger-ui/**",
                        "/swagger-ui.html",
                        "/v3/api-docs/**",
                        "/error"
                )
                .order(1);
    }
}
