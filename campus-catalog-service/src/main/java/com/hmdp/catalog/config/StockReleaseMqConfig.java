package com.hmdp.catalog.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;

/**
 * catalog-service 的 RabbitMQ 配置（D3：消费 order.cancelled 事件释放库存）。
 * <p>
 * 为什么默认关闭（campus.mq.enabled=false）：本机开发环境不一定启动 RabbitMQ，
 * 关闭时 order-service 会在事务提交后直接调用内部 HTTP 接口释放预占（同一套幂等逻辑），
 * 保证没有 MQ 也能跑通完整业务；启动 RabbitMQ 后设 CAMPUS_MQ_ENABLED=true 即切换到事件驱动。
 * <p>
 * 队列拓扑（与 order-service 约定一致）：
 * order.events.exchange (topic) --routingKey=order.cancelled--> catalog.stock.release (queue)
 */
@Configuration
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class StockReleaseMqConfig {

    /** 订单事件交换机（order-service 发布取消事件） */
    public static final String ORDER_EVENTS_EXCHANGE = "order.events.exchange";
    /** 库存释放队列（catalog-service 消费） */
    public static final String STOCK_RELEASE_QUEUE = "catalog.stock.release";
    /** 订单取消事件的 routingKey */
    public static final String ORDER_CANCELLED_ROUTING_KEY = "order.cancelled";

    // ---------------- D4：秒杀 DB 库存扣减事件（catalog.seckill.deduct） ----------------
    /** 秒杀落单后 order-service 发布扣减事件的 routingKey */
    public static final String SECKILL_DEDUCT_ROUTING_KEY = "catalog.seckill.deduct";
    /** 秒杀 DB 库存扣减主队列（catalog-service 消费） */
    public static final String SECKILL_DEDUCT_QUEUE = "catalog.seckill.deduct";
    /** 秒杀死信交换机与扣减死信队列（主队列消费失败 basicNack(requeue=false) 后进入） */
    public static final String SECKILL_DLX_EXCHANGE = "seckill.dlx.exchange";
    public static final String SECKILL_DEDUCT_DLQ = "catalog.seckill.deduct.dlq";
    public static final String SECKILL_DEDUCT_DLQ_ROUTING_KEY = "catalog.seckill.deduct.dlq";

    @Bean
    public TopicExchange orderEventsExchange() {
        return new TopicExchange(ORDER_EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public Queue catalogStockReleaseQueue() {
        // durable=true 持久化队列，服务重启后消息不丢
        return new Queue(STOCK_RELEASE_QUEUE, true);
    }

    @Bean
    public Binding catalogStockReleaseBinding(Queue catalogStockReleaseQueue, TopicExchange orderEventsExchange) {
        return BindingBuilder.bind(catalogStockReleaseQueue)
                .to(orderEventsExchange)
                .with(ORDER_CANCELLED_ROUTING_KEY);
    }

    @Bean
    public TopicExchange seckillDlxExchange() {
        // 秒杀相关队列共用的死信交换机（order-service 也声明同名同配置交换机，RabbitMQ 幂等）
        return new TopicExchange(SECKILL_DLX_EXCHANGE, true, false);
    }

    /** 秒杀 DB 扣减主队列：消费失败时进入死信交换机重试，避免直接丢消息 */
    @Bean
    public Queue catalogSeckillDeductQueue() {
        return org.springframework.amqp.core.QueueBuilder.durable(SECKILL_DEDUCT_QUEUE)
                .withArgument("x-dead-letter-exchange", SECKILL_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", SECKILL_DEDUCT_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue catalogSeckillDeductDlq() {
        return org.springframework.amqp.core.QueueBuilder.durable(SECKILL_DEDUCT_DLQ).build();
    }

    @Bean
    public Binding catalogSeckillDeductBinding(Queue catalogSeckillDeductQueue, TopicExchange orderEventsExchange) {
        return BindingBuilder.bind(catalogSeckillDeductQueue)
                .to(orderEventsExchange)
                .with(SECKILL_DEDUCT_ROUTING_KEY);
    }

    @Bean
    public Binding catalogSeckillDeductDlqBinding(Queue catalogSeckillDeductDlq, TopicExchange seckillDlxExchange) {
        return BindingBuilder.bind(catalogSeckillDeductDlq)
                .to(seckillDlxExchange)
                .with(SECKILL_DEDUCT_DLQ_ROUTING_KEY);
    }

    /** JSON 消息转换器：消息体是 {"orderId": ...} 的 Map，消费端用 Map 接收。 */
    @Bean
    public MessageConverter catalogJsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
