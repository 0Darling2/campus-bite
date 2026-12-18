package com.hmdp.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 校园食刻统一网关（Spring Cloud Gateway / WebFlux）。
 * 所有前端请求只访问本服务；网关负责路由、鉴权、角色预检、限流、CORS、RequestId 与静态 portal 托管。
 */
@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
