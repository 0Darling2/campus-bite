package com.hmdp.seckill.config;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * seckill-service 的 RabbitMQ 配置（D4）。
 * <p>
 * 交换机 campus.order（topic, durable）由 seckill-service 声明，order-service 声明队列 order.seckill.create
 * 并绑定 routingKey=seckill.order.create。消息体是 JSON：
 * {orderId, userId, voucherId, shopId, title, price}。
 * Publisher Confirm / Return 的 Callback 在 SeckillMessagePublisher 初始化时注册到 RabbitTemplate。
 */
@Configuration
public class SeckillMqConfig {

    /** 秒杀落单交换机（与 order-service QueueConfig.SECKILL_ORDER_EXCHANGE 保持一致） */
    public static final String SECKILL_ORDER_EXCHANGE = "campus.order";
    /** 秒杀落单 routingKey（与 order-service 绑定保持一致） */
    public static final String SECKILL_ORDER_CREATE_ROUTING_KEY = "seckill.order.create";

    @Bean
    public TopicExchange seckillOrderExchange() {
        return new TopicExchange(SECKILL_ORDER_EXCHANGE, true, false);
    }

    /**
     * 消息体 JSON 序列化器：把 SeckillMessagePublisher 发送的 Map 序列化为 application/json。
     * 不定义时 Boot 默认 SimpleMessageConverter 会对 HashMap 做 Java 序列化，
     * order-service 监听器按纯 JSON 文本解析会失败，因此这里显式声明。
     */
    @Bean
    public MessageConverter seckillJsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
