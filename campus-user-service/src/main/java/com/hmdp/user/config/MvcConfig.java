package com.hmdp.user.config;

import com.hmdp.common.web.GatewayIdentityInterceptor;
import com.hmdp.common.web.InternalTokenInterceptor;
import com.hmdp.common.web.RoleAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC 拦截器装配：把“网关身份校验 → 角色鉴权/租户上下文 → 内部令牌校验”串起来。
 * <p>
 * 执行顺序（order 小的先执行）：
 * <ol>
 *   <li>GatewayIdentityInterceptor(order=0)：校验 X-Gateway-Token，从 X-User-* 还原用户；</li>
 *   <li>RoleAuthInterceptor(order=1)：校验 @RequireRole / 路径角色，注入 TenantContext；</li>
 *   <li>InternalTokenInterceptor(order=0，仅 /internal/**)：服务间内部接口校验 X-Internal-Token。</li>
 * </ol>
 * /internal/** 是给其他服务（内网）调用的，不经过网关、也不携带用户身份，所以要排除前两个拦截器。
 */
@Configuration
public class MvcConfig implements WebMvcConfigurer {

    @Value("${campus.gateway-token}")
    private String gatewayToken;

    @Value("${campus.internal-token}")
    private String internalToken;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 1) 网关来源校验 + 身份头还原（用户服务所有对外接口都必须经过网关）
        registry.addInterceptor(new GatewayIdentityInterceptor(gatewayToken))
                .addPathPatterns("/**")
                .excludePathPatterns("/internal/**")
                .order(0);

        // 2) 角色鉴权 + 租户上下文（user-service 没有租户表，但统一保留上下文便于后续扩展）
        registry.addInterceptor(new RoleAuthInterceptor())
                .addPathPatterns("/**")
                .excludePathPatterns("/internal/**")
                .order(1);

        // 3) 内部接口只认 X-Internal-Token
        registry.addInterceptor(new InternalTokenInterceptor(internalToken))
                .addPathPatterns("/internal/**")
                .order(0);
    }
}
