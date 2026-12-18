package com.hmdp.order.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * order-service 的 RabbitMQ 拓扑（§8B.3 + §3.6.2，D3）。
 * <p>
 * 仅当 campus.mq.enabled=true 时创建（本机无 broker 时默认 false，避免启动时不断重连刷日志）。
 * 关闭时：
 * <ul>
 *   <li>超时取消由 {@code OrderMaintenanceScheduler} 定时扫描兜底（同一套条件更新逻辑）；</li>
 *   <li>取消后的库存释放由 {@code OrderEventPublisher} 在事务提交后直接调用 catalog 内部 HTTP 接口。</li>
 * </ul>
 * <p>
 * 队列拓扑：
 * <pre>
 * 1) 延迟超时：order.delay.exchange --order.delay--> order.delay.queue
 *              （队列级 TTL = campus.order.delay-ttl-ms，默认 15 分钟）
 *              --过期后经 DLX(order.cancel.exchange, order.cancel)--> order.cancel.queue
 *              --> order-service OrderTimeoutListener 消费，取消超时未接单订单
 * 2) 取消事件：order.events.exchange --order.cancelled--> catalog.stock.release
 *              --> catalog-service StockReleaseListener 消费，幂等释放库存预占
 * 3) D4 秒杀落单：campus.order --seckill.order.create--> order.seckill.create
 *              --> order-service SeckillOrderListener 消费，落 tb_order(channel=2)+明细，提交后发 catalog.seckill.deduct
 *              消费失败 basicNack(requeue=false) 经 seckill.dlx.exchange --> order.seckill.create.dlq 重试
 * 4) D4 秒杀扣减：order.events.exchange --catalog.seckill.deduct--> catalog.seckill.deduct
 *              --> catalog-service SeckillDeductListener 幂等扣减 DB 库存
 * </pre>
 * 为什么延迟用“队列级 TTL + 死信交换机”：不阻塞消费者，消息过期自动转入取消队列，
 * 且订单状态机条件更新天然幂等（重复投递只取消一次）。
 */
@Configuration
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class QueueConfig {

    /** 订单领域事件交换机（取消事件发到这里，catalog 的 catalog.stock.release 队列绑定 order.cancelled） */
    public static final String ORDER_EVENTS_EXCHANGE = "order.events.exchange";
    public static final String ORDER_CANCELLED_ROUTING_KEY = "order.cancelled";

    /** 延迟队列相关名称 */
    public static final String ORDER_DELAY_EXCHANGE = "order.delay.exchange";
    public static final String ORDER_DELAY_QUEUE = "order.delay.queue";
    public static final String ORDER_DELAY_ROUTING_KEY = "order.delay";
    public static final String ORDER_CANCEL_EXCHANGE = "order.cancel.exchange";
    public static final String ORDER_CANCEL_QUEUE = "order.cancel.queue";
    public static final String ORDER_CANCEL_ROUTING_KEY = "order.cancel";

    // ---------------- D4：秒杀落单 & 秒杀 DB 扣减事件 ----------------
    /** 秒杀落单交换机（seckill-service 发布，order-service 消费） */
    public static final String SECKILL_ORDER_EXCHANGE = "campus.order";
    /** 秒杀落单队列 */
    public static final String SECKILL_ORDER_CREATE_QUEUE = "order.seckill.create";
    /** 秒杀落单 routingKey（seckill-service 发消息用） */
    public static final String SECKILL_ORDER_CREATE_ROUTING_KEY = "seckill.order.create";
    /** 秒杀消息死信交换机与落单死信队列（消费失败重试队列） */
    public static final String SECKILL_DLX_EXCHANGE = "seckill.dlx.exchange";
    public static final String SECKILL_ORDER_CREATE_DLQ = "order.seckill.create.dlq";
    public static final String SECKILL_ORDER_CREATE_DLQ_ROUTING_KEY = "order.seckill.create.dlq";
    /** 秒杀 DB 库存扣减事件 routingKey（order-service 发布到 order.events.exchange，catalog-service 消费） */
    public static final String SECKILL_DEDUCT_ROUTING_KEY = "catalog.seckill.deduct";

    @Bean
    public TopicExchange orderDelayExchange() {
        return new TopicExchange(ORDER_DELAY_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange orderCancelExchange() {
        return new TopicExchange(ORDER_CANCEL_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange orderEventsExchange() {
        return new TopicExchange(ORDER_EVENTS_EXCHANGE, true, false);
    }

    /**
     * 延迟队列：消息在这里等待 TTL 到期，不设置消费者；
     * 到期后 RabbitMQ 按死信参数转发到 order.cancel.exchange / order.cancel。
     */
    @Bean
    public Queue orderDelayQueue(@Value("${campus.order.delay-ttl-ms:900000}") long delayTtlMs) {
        return QueueBuilder.durable(ORDER_DELAY_QUEUE)
                .withArgument("x-dead-letter-exchange", ORDER_CANCEL_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", ORDER_CANCEL_ROUTING_KEY)
                .withArgument("x-message-ttl", delayTtlMs)
                .build();
    }

    @Bean
    public Queue orderCancelQueue() {
        return QueueBuilder.durable(ORDER_CANCEL_QUEUE).build();
    }

    @Bean
    public Binding orderDelayBinding(Queue orderDelayQueue, TopicExchange orderDelayExchange) {
        return BindingBuilder.bind(orderDelayQueue).to(orderDelayExchange).with(ORDER_DELAY_ROUTING_KEY);
    }

    @Bean
    public Binding orderCancelBinding(Queue orderCancelQueue, TopicExchange orderCancelExchange) {
        return BindingBuilder.bind(orderCancelQueue).to(orderCancelExchange).with(ORDER_CANCEL_ROUTING_KEY);
    }

    @Bean
    public TopicExchange seckillOrderExchange() {
        // 与 seckill-service 约定的秒杀落单交换机；durable=true 防止 broker 重启后丢失绑定
        return new TopicExchange(SECKILL_ORDER_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange seckillDlxExchange() {
        // 秒杀相关队列共用的死信交换机（catalog-service 也声明同名同配置交换机，声明幂等）
        return new TopicExchange(SECKILL_DLX_EXCHANGE, true, false);
    }

    /** 秒杀落单主队列：消费失败 nack 后按死信参数路由到 order.seckill.create.dlq 重试 */
    @Bean
    public Queue seckillOrderCreateQueue() {
        return QueueBuilder.durable(SECKILL_ORDER_CREATE_QUEUE)
                .withArgument("x-dead-letter-exchange", SECKILL_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", SECKILL_ORDER_CREATE_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue seckillOrderCreateDlq() {
        return QueueBuilder.durable(SECKILL_ORDER_CREATE_DLQ).build();
    }

    @Bean
    public Binding seckillOrderCreateBinding(Queue seckillOrderCreateQueue, TopicExchange seckillOrderExchange) {
        return BindingBuilder.bind(seckillOrderCreateQueue)
                .to(seckillOrderExchange)
                .with(SECKILL_ORDER_CREATE_ROUTING_KEY);
    }

    @Bean
    public Binding seckillOrderCreateDlqBinding(Queue seckillOrderCreateDlq, TopicExchange seckillDlxExchange) {
        return BindingBuilder.bind(seckillOrderCreateDlq)
                .to(seckillDlxExchange)
                .with(SECKILL_ORDER_CREATE_DLQ_ROUTING_KEY);
    }

    /** 统一 JSON 转换器：超时消息与取消事件都是 {"orderId": ...}，跨服务用 JSON 解耦。 */
    @Bean
    public MessageConverter orderJsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
