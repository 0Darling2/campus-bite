package com.hmdp.order;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 订单域服务启动类（Phase D3，默认端口 8083）。
 * <p>
 * scanBasePackages 说明：
 * <ul>
 *   <li>com.hmdp.order：本服务自己的控制器/服务/Mapper；</li>
 *   <li>com.hmdp.common.web：复用公共的 GlobalExceptionAdvice（统一异常转 Result）；</li>
 *   <li>拦截器（GatewayIdentityInterceptor/RoleAuthInterceptor）在 MvcConfig 里手动 new 装配。</li>
 * </ul>
 * @EnableScheduling 用于订单超时扫描与 status=0 对账的兜底定时任务。
 */
@SpringBootApplication(scanBasePackages = {"com.hmdp.order", "com.hmdp.common.web"})
@MapperScan("com.hmdp.order.mapper")
@EnableScheduling
public class OrderServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
