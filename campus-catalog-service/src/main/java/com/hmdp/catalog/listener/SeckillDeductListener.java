package com.hmdp.catalog.listener;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.catalog.config.StockReleaseMqConfig;
import com.hmdp.catalog.dto.SeckillDeductRequest;
import com.hmdp.catalog.service.SeckillDeductionService;
import com.hmdp.common.api.Result;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 消费秒杀 DB 库存扣减事件（D4，§3.6.3 catalog-service 一侧）。
 * <p>
 * 队列拓扑：
 * order.events.exchange --catalog.seckill.deduct--> catalog.seckill.deduct（主队列）
 * 主队列消费失败 basicNack(requeue=false) → seckill.dlx.exchange --catalog.seckill.deduct.dlq--> catalog.seckill.deduct.dlq（死信重试）
 * <p>
 * 为什么手动 ACK + 死信队列：扣库存失败（例如 DB 瞬时不可用/连接抖动）不能直接 ack 丢消息，
 * 先 nack 到死信队列重试；死信队列再次失败时 log.error 告警并丢弃，避免毒消息无限循环。
 * 幂等性由 SeckillDeductionService 的 tb_seckill_deduction 主键 + 条件 UPDATE 保证，
 * 重复消息/重复事件只会 ack 跳过，不会重复扣库存。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "campus.mq.enabled", havingValue = "true")
public class SeckillDeductListener {

    private final SeckillDeductionService seckillDeductionService;

    public SeckillDeductListener(SeckillDeductionService seckillDeductionService) {
        this.seckillDeductionService = seckillDeductionService;
    }

    /** 主队列消费者：成功后 basicAck；异常/业务失败 basicNack(requeue=false) 进入死信队列重试。 */
    @RabbitListener(queues = StockReleaseMqConfig.SECKILL_DEDUCT_QUEUE, ackMode = "MANUAL")
    public void onSeckillDeduct(Message message, Channel channel) {
        handle(message, channel, false);
    }

    /** 死信队列消费者：再给一次扣减机会；仍失败则记录 ERROR 告警并丢弃（不无限重投）。 */
    @RabbitListener(queues = StockReleaseMqConfig.SECKILL_DEDUCT_DLQ, ackMode = "MANUAL")
    public void onSeckillDeductDlq(Message message, Channel channel) {
        handle(message, channel, true);
    }

    private void handle(Message message, Channel channel, boolean dlq) {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String queueName = dlq ? StockReleaseMqConfig.SECKILL_DEDUCT_DLQ : StockReleaseMqConfig.SECKILL_DEDUCT_QUEUE;
        try {
            SeckillDeductRequest request = parse(message);
            if (request == null) {
                throw new IllegalArgumentException("消息体缺少 orderId/voucherId");
            }
            Result<Boolean> result = seckillDeductionService.deduct(request);
            if (!Boolean.TRUE.equals(result.getSuccess())) {
                // 业务失败（参数不完整/DB库存不足漂移）：nack 进死信，交给 DLQ/告警；主队列与 DLQ 均不 requeue
                log.error("秒杀扣减消费失败 queue={} orderId={} voucherId={} reason={}",
                        queueName, request.getOrderId(), request.getVoucherId(), result.getErrorMsg());
                channel.basicNack(deliveryTag, false, false);
                return;
            }
            // success=true（本次扣减）或 success ok(false)（重复消息幂等跳过）都确认消费
            channel.basicAck(deliveryTag, false);
            log.info("MQ 秒杀扣减处理完成 queue={} orderId={} voucherId={} deducted={}",
                    queueName, request.getOrderId(), request.getVoucherId(), result.getData());
        } catch (Exception e) {
            log.error("消费秒杀扣减消息异常 queue={} deliveryTag={}", queueName, deliveryTag, e);
            try {
                channel.basicNack(deliveryTag, false, false);
            } catch (IOException ioEx) {
                log.error("basicNack 失败 queue={} deliveryTag={}", queueName, deliveryTag, ioEx);
            }
        }
    }

    /** 手动解析 JSON 消息体，兼容 RabbitTemplate Jackson 序列化与 RabbitMQ HTTP API 发布的纯 JSON。 */
    private SeckillDeductRequest parse(Message message) {
        if (message == null || message.getBody() == null) {
            return null;
        }
        String json = new String(message.getBody(), StandardCharsets.UTF_8);
        if (StrUtil.isBlank(json)) {
            return null;
        }
        JSONObject obj = JSONUtil.parseObj(json);
        Long orderId = asLong(obj.get("orderId"));
        Long voucherId = asLong(obj.get("voucherId"));
        if (orderId == null || voucherId == null) {
            return null;
        }
        SeckillDeductRequest req = new SeckillDeductRequest();
        req.setOrderId(orderId);
        req.setVoucherId(voucherId);
        return req;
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
