package com.hmdp.config;

import com.hmdp.interceptor.LoginInterceptor;
import com.hmdp.interceptor.RefreshTokenInterceptor;
import com.hmdp.interceptor.RoleAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;

@Configuration
public class MvcConfig implements WebMvcConfigurer {
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 登录校验（order=1）：只放行匿名只读白名单；/campus/orders/** 等必须登录
        registry.addInterceptor(new LoginInterceptor())
                .excludePathPatterns(
                        "/user/login",
                        "/user/code",
                        "/upload/**",
                        "/voucher/**",
                        "/shop/**",
                        "/shop-type/**",
                        "/blog/hot",
                        "/campus/categories",
                        "/campus/stalls/**",
                        "/campus/stall/**",
                        "/campus/reviews/**",
                        "/campus/dish/**"
                ).order(1);
        // 角色鉴权与租户上下文注入（order=2，在登录校验之后）
        registry.addInterceptor(new RoleAuthInterceptor()).addPathPatterns("/**").order(2);
        // token 还原与滑动续期（order=0）
        registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate))
                .addPathPatterns("/**").order(0);
    }
}
