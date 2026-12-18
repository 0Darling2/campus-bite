package com.hmdp.gateway.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.ResourceHandlerRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;

/**
 * 网关同源托管 portal 静态资源（/portal/**），前端所有请求同源到网关 :8080 免 CORS。
 * 入口重定向（/ -> /portal/index.html）在 EdgeWebFilter 中处理，内部接口也在那里统一拦截。
 */
@Configuration
public class StaticPortalConfig implements WebFluxConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/portal/**")
                .addResourceLocations("classpath:/static/portal/");
    }
}
