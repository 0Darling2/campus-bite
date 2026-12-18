package com.hmdp.order.config;

import com.hmdp.common.web.GatewayIdentityInterceptor;
import com.hmdp.common.web.InternalTokenInterceptor;
import com.hmdp.common.web.RoleAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * order-service 拦截器装配，与其他服务一致：
 * <ol>
 *   <li>GatewayIdentityInterceptor(order 0)：校验请求确实来自网关（X-Gateway-Token）并还原 UserHolder；</li>
 *   <li>RoleAuthInterceptor(order 1)：@RequireRole + 路径兜底（/merchant/orders/** 商家、
 *       /admin/orders/** 管理员、/campus/orders/** 学生）+ 注入 TenantContext；</li>
 *   <li>InternalTokenInterceptor：只拦截 /internal/**（D3 暂未暴露内部接口，预留统一规则）。</li>
 * </ol>
 * 定时任务/MQ 消费者不经过这里，它们在代码里显式 TenantContext.runAsPlatform。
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
