package com.hmdp.order.service;

import com.hmdp.order.client.CatalogClient;
import com.hmdp.order.config.QueueConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 订单事件的对外发布器（D3 两种消息，统一收口在这里，方便切换 MQ / HTTP 补偿）。
 * <p>
 * 1) 超时延迟消息：订单进入 status=10 事务提交后发到 order.delay.queue，
 *    到期死信到 order.cancel.queue 由 OrderTimeoutListener 消费；
 *    发送失败只记 WARN——定时扫描任务会兜底取消，不影响下单成功。
 * 2) 订单取消事件 order.cancelled：取消/拒单/超时先在 order-service 本地事务把状态改成 40，
 *    事务提交后再通知 catalog 释放库存：
 *    - campus.mq.enabled=true：发到 order.events.exchange（routingKey=order.cancelled），
 *      catalog 的 catalog.stock.release 队列幂等消费；
 *    - campus.mq.enabled=false（本机无 RabbitMQ）：直接调用 catalog 内部 HTTP /stock/release，
 *      与 MQ 消费者调用的是同一套幂等释放逻辑；
 *    - MQ 发送抛异常时也会降级为直连 HTTP 一次，尽量缩小“订单已取消但库存未回补”的窗口。
 */
@Slf4j
@Component
public class OrderEventPublisher {

    private final CatalogClient catalogClient;
    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;

    @Value("${campus.mq.enabled:false}")
    private boolean mqEnabled;

    public OrderEventPublisher(CatalogClient catalogClient, ObjectProvider<RabbitTemplate> rabbitTemplateProvider) {
        this.catalogClient = catalogClient;
        this.rabbitTemplateProvider = rabbitTemplateProvider;
    }

    /** 是否启用 RabbitMQ（单元测试/其他组件可查）。 */
    public boolean isMqEnabled() {
        return mqEnabled;
    }

    /** 发送订单超时延迟消息（仅在 MQ 开启时；失败不抛异常，由定时扫描兜底）。 */
    public void sendTimeoutDelay(Long orderId) {
        if (!mqEnabled) {
            return;
        }
        try {
            RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
            if (template == null) {
                log.warn("RabbitTemplate 不可用，跳过超时延迟消息 orderId={}（定时扫描兜底）", orderId);
                return;
            }
            Map<String, Object> msg = new HashMap<>();
            msg.put("orderId", orderId);
            template.convertAndSend(QueueConfig.ORDER_DELAY_EXCHANGE, QueueConfig.ORDER_DELAY_ROUTING_KEY, msg);
        } catch (Exception e) {
            log.warn("发送订单超时延迟消息失败 orderId={}（由定时扫描兜底）: {}", orderId, e.toString());
        }
    }

    /**
     * D4：发布秒杀 DB 库存扣减事件（必须在秒杀订单落库事务提交之后调用）。
     * MQ 开启：发到 order.events.exchange（routingKey=catalog.seckill.deduct），catalog-service 幂等消费；
     * 未开启或发送异常：降级直连 catalog 内部 HTTP /internal/catalog/seckill/deduct（同一套幂等逻辑）。
     */
    public void publishSeckillDeduct(Long orderId, Long voucherId) {
        if (mqEnabled) {
            try {
                RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
                if (template == null) {
                    throw new IllegalStateException("RabbitTemplate 不可用");
                }
                Map<String, Object> msg = new HashMap<>();
                msg.put("orderId", orderId);
                msg.put("voucherId", voucherId);
                template.convertAndSend(QueueConfig.ORDER_EVENTS_EXCHANGE,
                        QueueConfig.SECKILL_DEDUCT_ROUTING_KEY, msg);
                log.info("已发布 catalog.seckill.deduct 事件 orderId={} voucherId={}", orderId, voucherId);
                return;
            } catch (Exception e) {
                log.error("发布 catalog.seckill.deduct 失败，降级为直连 catalog 扣减 orderId={}: {}", orderId, e.toString());
            }
        }
        boolean ok = catalogClient.deductSeckill(orderId, voucherId);
        if (ok) {
            log.info("已通知 catalog 扣减秒杀 DB 库存 orderId={} voucherId={}", orderId, voucherId);
        } else {
            log.error("通知 catalog 扣减秒杀 DB 库存失败 orderId={} voucherId={}，需人工/后续补偿", orderId, voucherId);
        }
    }

    /**
     * 发布订单取消事件（必须在订单状态更新事务提交之后调用）。
     * 失败时降级直连 catalog 释放接口；仍失败则记录 ERROR，等待补偿/告警。
     */
    public void publishOrderCancelled(Long orderId) {
        if (mqEnabled) {
            try {
                RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
                if (template == null) {
                    throw new IllegalStateException("RabbitTemplate 不可用");
                }
                Map<String, Object> msg = new HashMap<>();
                msg.put("orderId", orderId);
                template.convertAndSend(QueueConfig.ORDER_EVENTS_EXCHANGE,
                        QueueConfig.ORDER_CANCELLED_ROUTING_KEY, msg);
                log.info("已发布 order.cancelled 事件 orderId={}", orderId);
                return;
            } catch (Exception e) {
                log.error("发布 order.cancelled 失败，降级为直连 catalog 释放 orderId={}: {}", orderId, e.toString());
            }
        }
        // 未启用 MQ 或 MQ 发送失败：同步调用 catalog 内部释放接口（幂等）
        boolean ok = catalogClient.releaseStock(orderId);
        if (ok) {
            log.info("已通知 catalog 释放预占 orderId={}", orderId);
        } else {
            log.error("通知 catalog 释放预占失败 orderId={}，需人工/后续补偿", orderId);
        }
    }
}
