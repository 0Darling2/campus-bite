package com.hmdp.catalog.listener;

import com.hmdp.catalog.config.StockReleaseMqConfig;
import com.hmdp.catalog.service.StockReservationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 消费 order.cancelled 事件（队列 catalog.stock.release），释放普通订单的库存预占。
 * <p>
 * 幂等性说明：订单取消/超时/拒单都可能在 MQ 重投或人工重试时重复投递同一 orderId；
 * 真正的幂等由 StockReservationService.release 内部的条件 UPDATE（RESERVED→RELEASED）
 * 保证，所以这里不需要额外去重表，重复消息直接返回成功。
 * 消费异常只记录日志（预占与订单状态已各自保证最终一致；本地开发可辅以 order-service 对账任务兜底）。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class StockReleaseListener {

    private final StockReservationService stockReservationService;

    public StockReleaseListener(StockReservationService stockReservationService) {
        this.stockReservationService = stockReservationService;
    }

    @RabbitListener(queues = StockReleaseMqConfig.STOCK_RELEASE_QUEUE)
    public void onOrderCancelled(Map<String, Object> message) {
        Long orderId = extractOrderId(message);
        if (orderId == null) {
            log.warn("收到 order.cancelled 消息但缺少 orderId，忽略: {}", message);
            return;
        }
        try {
            stockReservationService.release(orderId);
            log.info("MQ order.cancelled 处理完成 orderId={}", orderId);
        } catch (Exception e) {
            // 记录完整堆栈便于排查；本地开发由 order-service 对账/人工补偿兜底
            log.error("MQ order.cancelled 处理失败 orderId={}", orderId, e);
        }
    }

    /** 兼容 JSON 反序列化把数字转成 Integer/Long/String 的情况。 */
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
