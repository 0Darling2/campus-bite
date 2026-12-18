package com.hmdp.order.listener;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.order.config.QueueConfig;
import com.hmdp.order.service.OrderService;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 秒杀落单消息消费者（D4，§3.6.3 order-service 一侧）。
 * <p>
 * 队列拓扑：
 * campus.order --seckill.order.create--> order.seckill.create（主队列）
 * 主队列消费失败 basicNack(requeue=false) → seckill.dlx.exchange --order.seckill.create.dlq--> order.seckill.create.dlq（死信重试）
 * <p>
 * 手动 ACK：处理成功或重复消息幂等跳过都 basicAck；数据库瞬时异常/消息字段异常 basicNack(requeue=false)
 * 让消息进死信队列重试一次；死信队列仍失败则 ERROR 告警并丢弃，避免毒消息无限重投阻塞队列。
 * 业务幂等：OrderService.createSeckillOrder 先按 orderId 查 tb_order，重复消息直接跳过落单；
 * 扣减 DB 库存的事件同样以 orderId 为幂等键，整条链路不会重复扣库存。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class SeckillOrderListener {

    private final OrderService orderService;

    public SeckillOrderListener(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 主队列消费者 */
    @RabbitListener(queues = QueueConfig.SECKILL_ORDER_CREATE_QUEUE, ackMode = "MANUAL")
    public void onSeckillOrder(Message message, Channel channel) {
        handle(message, channel, false);
    }

    /** 死信队列消费者（主队列处理失败后的重试机会） */
    @RabbitListener(queues = QueueConfig.SECKILL_ORDER_CREATE_DLQ, ackMode = "MANUAL")
    public void onSeckillOrderDlq(Message message, Channel channel) {
        handle(message, channel, true);
    }

    private void handle(Message message, Channel channel, boolean dlq) {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String queueName = dlq ? QueueConfig.SECKILL_ORDER_CREATE_DLQ : QueueConfig.SECKILL_ORDER_CREATE_QUEUE;
        try {
            JSONObject obj = parseBody(message);
            Long orderId = asLong(obj.get("orderId"));
            Long userId = asLong(obj.get("userId"));
            Long voucherId = asLong(obj.get("voucherId"));
            Long shopId = asLong(obj.get("shopId"));
            String title = obj.getStr("title");
            Long price = asLong(obj.get("price"));
            boolean created = orderService.createSeckillOrder(orderId, userId, voucherId, shopId, title, price);
            channel.basicAck(deliveryTag, false);
            log.info("MQ 秒杀落单处理完成 queue={} orderId={} created={}", queueName, orderId, created);
        } catch (Exception e) {
            log.error("消费秒杀落单消息失败 queue={} deliveryTag={}，nack 到死信队列/告警", queueName, deliveryTag, e);
            try {
                channel.basicNack(deliveryTag, false, false);
            } catch (IOException ioEx) {
                log.error("basicNack 失败 queue={} deliveryTag={}", queueName, deliveryTag, ioEx);
            }
        }
    }

    /** 手动解析 JSON 消息体，兼容 RabbitTemplate Jackson 序列化与 RabbitMQ HTTP API 发布的纯 JSON。 */
    private JSONObject parseBody(Message message) {
        if (message == null || message.getBody() == null) {
            throw new IllegalArgumentException("消息体为空");
        }
        String json = new String(message.getBody(), StandardCharsets.UTF_8);
        if (StrUtil.isBlank(json)) {
            throw new IllegalArgumentException("消息体为空");
        }
        return JSONUtil.parseObj(json);
    }

    private Long asLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        try {
            return Long.valueOf(raw.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
