package com.hmdp.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * CORS 统一在网关配置：仅本地演示源（显式 list，不用 "*"）。
 * 注：Spring 5.2 的 CorsConfiguration 不支持 allowedOriginPatterns，因此显式列端口；
 * 需要其它本地端口时通过 CAMPUS_CORS_ALLOWED_ORIGINS 覆盖。
 * 下游各服务不再配置 CORS。
 */
@Configuration
public class CorsConfig {

    @Value("${campus.cors.allowed-origins:http://127.0.0.1:8080,http://localhost:8080,http://127.0.0.1:18080,http://localhost:18080}")
    private List<String> allowedOrigins;

    @Bean
    public CorsWebFilter corsWebFilter() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(Arrays.asList("*"));
        config.setExposedHeaders(Arrays.asList("X-Request-Id", "Retry-After"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsWebFilter(source);
    }
}
