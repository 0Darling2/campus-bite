package com.hmdp.catalog.config;

import com.hmdp.common.web.GatewayIdentityInterceptor;
import com.hmdp.common.web.InternalTokenInterceptor;
import com.hmdp.common.web.RoleAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 拦截器装配，顺序与 user-service 一致：
 * 网关来源校验 → 角色校验/租户上下文 → 内部令牌校验（仅 /internal/**）。
 */
@Configuration
public class MvcConfig implements WebMvcConfigurer {

    @Value("${campus.gateway-token}")
    private String gatewayToken;

    @Value("${campus.internal-token}")
    private String internalToken;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new GatewayIdentityInterceptor(gatewayToken))
                .addPathPatterns("/**")
                .excludePathPatterns("/internal/**")
                .order(0);

        registry.addInterceptor(new RoleAuthInterceptor())
                .addPathPatterns("/**")
                .excludePathPatterns("/internal/**")
                .order(1);

        registry.addInterceptor(new InternalTokenInterceptor(internalToken))
                .addPathPatterns("/internal/**")
                .order(0);
    }
}
