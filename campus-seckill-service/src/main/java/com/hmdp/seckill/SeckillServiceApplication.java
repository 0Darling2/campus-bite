package com.hmdp.seckill;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 秒杀预检域服务启动类（Phase D4，默认端口 8084）。
 * <p>
 * 职责（§3.6.3）：校验活动时间窗 → Redis+Lua 原子预扣库存/一人一单 → Publisher Confirm/Return
 * 发送 RabbitMQ 秒杀落单消息（失败补偿 Redis）→ 返回订单号；不连任何业务数据库，不直接写订单表。
 * 订单落库由 order-service 消费消息完成，DB 库存扣减由 catalog-service 消费事件完成。
 */
@SpringBootApplication(scanBasePackages = {"com.hmdp.seckill", "com.hmdp.common.web"})
@EnableScheduling
public class SeckillServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillServiceApplication.class, args);
    }
}
