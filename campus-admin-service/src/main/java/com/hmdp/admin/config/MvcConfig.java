package com.hmdp.admin.config;

import com.hmdp.common.web.GatewayIdentityInterceptor;
import com.hmdp.common.web.InternalTokenInterceptor;
import com.hmdp.common.web.RoleAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * admin-service 拦截器装配，与其他服务一致：
 * <ol>
 *   <li>GatewayIdentityInterceptor(order 0)：校验请求来自网关并还原 UserHolder；</li>
 *   <li>RoleAuthInterceptor(order 1)：@RequireRole(2) + 路径兜底 /admin/** 仅管理员；</li>
 *   <li>InternalTokenInterceptor：仅 /internal/** 使用（当前无内部接口，保留统一规则）。</li>
 * </ol>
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
