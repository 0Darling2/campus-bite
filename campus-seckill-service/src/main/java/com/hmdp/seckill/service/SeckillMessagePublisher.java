package com.hmdp.seckill.service;

import com.hmdp.seckill.config.SeckillMqConfig;
import com.hmdp.seckill.dto.SeckillOrderMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 秒杀落单消息发布器（D4 可靠投递，§8B.4）：Publisher Confirm + Return。
 * <p>
 * 为什么要等 Confirm：秒杀 Lua 已经扣了 Redis 库存并加入 seckill:order 集合，
 * 如果消息发送异常、broker nack、或 mandatory 路由不到队列（Return），必须立刻回滚 Redis 预扣，
 * 向用户返回“系统繁忙，请稍后重试”，避免“Redis 已扣库存但永远没有订单”的静默丢单（P-09 / S3）。
 * <p>
 * 实现方式：
 * <ul>
 *   <li>每发一条消息生成一个 {@link CorrelationData}，并用唯一 correlationId=orderId 登记到 pendingMap；</li>
 *   <li>ConfirmCallback（ack/nack）与 ReturnCallback（路由失败）都通过 CountDownLatch 唤醒发送线程；</li>
 *   <li>Return 会先于 Confirm 到达（mandatory 消息不可路由时），此时标记 returned 并立即唤醒；</li>
 *   <li>发送同步异常直接返回失败；等待超时也按失败处理（记 ERROR，由上层补偿）；</li>
 *   <li>真正补偿动作由 SeckillService.compensateSeckill 执行，本类只负责可靠投递判定。</li>
 * </ul>
 */
@Slf4j
@Component
public class SeckillMessagePublisher {

    private final ObjectProvider<RabbitTemplate> rabbitTemplateProvider;
    private final SeckillFaultSwitch faultSwitch;

    @Value("${campus.seckill.confirm-timeout-ms:3000}")
    private long confirmTimeoutMs;

    /** 正在等待 confirm/return 的消息：correlationId(orderId) -> PendingConfirm */
    private final ConcurrentHashMap<String, PendingConfirm> pendingMap = new ConcurrentHashMap<>();

    public SeckillMessagePublisher(ObjectProvider<RabbitTemplate> rabbitTemplateProvider,
                                   SeckillFaultSwitch faultSwitch) {
        this.rabbitTemplateProvider = rabbitTemplateProvider;
        this.faultSwitch = faultSwitch;
    }

    /** 应用启动后把 Confirm/Return 回调注册到 RabbitTemplate（连接工厂级别，按 correlationId 分发）。 */
    @PostConstruct
    public void initCallbacks() {
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        if (template == null) {
            log.warn("RabbitTemplate 不可用，秒杀消息发布器无法注册 Confirm/Return 回调");
            return;
        }
        template.setConfirmCallback((correlationData, ack, cause) -> {
            String id = correlationData == null ? null : correlationData.getId();
            PendingConfirm pending = id == null ? null : pendingMap.get(id);
            if (pending == null) {
                log.debug("收到迟到/未知 confirm correlationId={} ack={}", id, ack);
                return;
            }
            pending.acked = ack;
            pending.cause = cause;
            pending.latch.countDown();
        });
        template.setReturnCallback((message, replyCode, replyText, exchange, routingKey) -> {
            String id = correlationIdOf(message);
            log.error("秒杀消息被 rabbitmq Return（路由失败）correlationId={} exchange={} routingKey={} replyCode={} replyText={}",
                    id, exchange, routingKey, replyCode, replyText);
            PendingConfirm pending = id == null ? null : pendingMap.get(id);
            if (pending != null) {
                pending.returned = true;
                pending.cause = "Return:" + replyCode + ":" + replyText;
                pending.latch.countDown();
            }
        });
        log.info("秒杀消息发布器已注册 RabbitMQ ConfirmCallback + ReturnCallback");
    }

    /**
     * 发布秒杀落单消息并等待投递结果。
     *
     * @return true 表示 broker Confirm ack 且没有 Return；false 表示发送异常/nack/Return/超时/故障注入
     */
    public boolean publish(SeckillOrderMessage msg) {
        if (msg == null || msg.getOrderId() == null) {
            return false;
        }
        String correlationId = String.valueOf(msg.getOrderId());
        // 故障注入开关（S3）：模拟发送失败，不真正发到 broker
        if (faultSwitch != null && faultSwitch.isSendFailureEnabled()) {
            log.warn("故障注入打开：模拟秒杀消息发送失败 orderId={}（将触发 Redis 补偿）", msg.getOrderId());
            return false;
        }
        RabbitTemplate template = rabbitTemplateProvider.getIfAvailable();
        if (template == null) {
            log.error("RabbitTemplate 不可用，秒杀消息发送失败 orderId={}", msg.getOrderId());
            return false;
        }

        PendingConfirm pending = new PendingConfirm();
        pendingMap.put(correlationId, pending);
        try {
            CorrelationData correlationData = new CorrelationData(correlationId);
            Map<String, Object> payload = toPayload(msg);
            template.convertAndSend(SeckillMqConfig.SECKILL_ORDER_EXCHANGE,
                    SeckillMqConfig.SECKILL_ORDER_CREATE_ROUTING_KEY, payload, m -> {
                        // 同时写 messageProperties.correlationId，供 ReturnCallback 从消息里反查等待中的请求
                        m.getMessageProperties().setCorrelationId(correlationId);
                        return m;
                    }, correlationData);
        } catch (Exception e) {
            // 连接失败/序列化失败等同步异常：立刻返回失败，由上层补偿 Redis
            pendingMap.remove(correlationId);
            log.error("发送秒杀落单消息异常 orderId={}: {}", msg.getOrderId(), e.toString());
            return false;
        }

        try {
            boolean completed = pending.latch.await(confirmTimeoutMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                log.error("等待秒杀消息 Confirm 超时 orderId={} timeoutMs={}", msg.getOrderId(), confirmTimeoutMs);
                return false;
            }
            boolean ok = Boolean.TRUE.equals(pending.acked) && !pending.returned;
            if (!ok) {
                log.error("秒杀消息投递失败 orderId={} acked={} returned={} cause={}",
                        msg.getOrderId(), pending.acked, pending.returned, pending.cause);
            } else {
                log.info("秒杀消息已确认投递 orderId={}", msg.getOrderId());
            }
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("等待秒杀消息 Confirm 被中断 orderId={}", msg.getOrderId());
            return false;
        } finally {
            pendingMap.remove(correlationId);
        }
    }

    private Map<String, Object> toPayload(SeckillOrderMessage msg) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("orderId", msg.getOrderId());
        payload.put("userId", msg.getUserId());
        payload.put("voucherId", msg.getVoucherId());
        payload.put("shopId", msg.getShopId());
        payload.put("title", msg.getTitle());
        payload.put("price", msg.getPrice());
        return payload;
    }

    private String correlationIdOf(Message message) {
        if (message == null || message.getMessageProperties() == null) {
            return null;
        }
        return message.getMessageProperties().getCorrelationId();
    }

    /** 单条消息等待投递结果的上下文 */
    private static final class PendingConfirm {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile Boolean acked;
        private volatile boolean returned;
        private volatile String cause;
    }
}
