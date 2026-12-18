package com.hmdp.order.listener;

import com.hmdp.order.config.QueueConfig;
import com.hmdp.order.service.OrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 订单超时延迟消息消费者（队列 order.cancel.queue，§8B.3）。
 * <p>
 * 消息从 order.delay.queue 等待 TTL 到期后经死信交换机转到这里。
 * 幂等性：不靠“消息只投一次”，而是靠 OrderService.cancelTimeout 内部的条件 UPDATE
 * （WHERE id=? AND status=10 AND channel=1）：已接单/已完成/已取消的订单影响 0 行直接忽略，
 * 重复投递同一消息、或与用户取消并发时都只会取消/释放一次。
 * 本地未启用 MQ 时该 Bean 不创建，超时取消由 OrderMaintenanceScheduler 定时扫描兜底。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class OrderTimeoutListener {

    private final OrderService orderService;

    public OrderTimeoutListener(OrderService orderService) {
        this.orderService = orderService;
    }

    @RabbitListener(queues = QueueConfig.ORDER_CANCEL_QUEUE)
    public void onTimeout(Map<String, Object> message) {
        Long orderId = extractOrderId(message);
        if (orderId == null) {
            log.warn("收到订单超时消息但缺少 orderId，忽略: {}", message);
            return;
        }
        try {
            boolean cancelled = orderService.cancelTimeout(orderId);
            log.info("订单超时消息处理完成 orderId={} cancelled={}", orderId, cancelled);
        } catch (Exception e) {
            // 消费失败记录堆栈；定时扫描会继续兜底，不会永久停留在待接单
            log.error("处理订单超时消息异常 orderId={}", orderId, e);
        }
    }

    /** 兼容 JSON 数字被反序列化为 Integer/Long/String。 */
    private Long extractOrderId(Map<String, Object> message) {
        if (message == null) {
            return null;
        }
        Object raw = message.get("orderId");
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw != null) {
            try {
                return Long.valueOf(raw.toString());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
