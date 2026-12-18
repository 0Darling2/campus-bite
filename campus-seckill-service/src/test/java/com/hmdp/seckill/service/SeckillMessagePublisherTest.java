package com.hmdp.seckill.service;

import com.hmdp.seckill.dto.SeckillOrderMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 秒杀消息发布器单测：Confirm ack、nack、Return 判定为确定结果；等待 Confirm 超时判定为“结果未知”，
 * 必须由上层走待对账而不是立即回滚 Redis。
 */
class SeckillMessagePublisherTest {

    private RabbitTemplate template;
    private SeckillFaultSwitch faultSwitch;
    private SeckillMessagePublisher publisher;
    private RabbitTemplate.ConfirmCallback confirmCallback;
    private RabbitTemplate.ReturnCallback returnCallback;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        template = Mockito.mock(RabbitTemplate.class);
        ObjectProvider<RabbitTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(template);
        faultSwitch = Mockito.mock(SeckillFaultSwitch.class);
        when(faultSwitch.isSendFailureEnabled()).thenReturn(false);
        // 回调只能在调用 initCallbacks() 时通过 mock 方法参数拿到，doAnswer 保存到字段
        doAnswer(inv -> {
            confirmCallback = inv.getArgument(0);
            return null;
        }).when(template).setConfirmCallback(any(RabbitTemplate.ConfirmCallback.class));
        doAnswer(inv -> {
            returnCallback = inv.getArgument(0);
            return null;
        }).when(template).setReturnCallback(any(RabbitTemplate.ReturnCallback.class));
        publisher = new SeckillMessagePublisher(provider, faultSwitch);
        ReflectionTestUtils.setField(publisher, "confirmTimeoutMs", 50L);
        publisher.initCallbacks();
        assertNotNull(confirmCallback);
        assertNotNull(returnCallback);
    }

    private SeckillOrderMessage message() {
        SeckillOrderMessage msg = new SeckillOrderMessage();
        msg.setOrderId(555006L);
        msg.setUserId(1010L);
        msg.setVoucherId(9001L);
        msg.setShopId(1L);
        msg.setTitle("双人套餐");
        msg.setPrice(990L);
        return msg;
    }

    @Test
    void ackWithoutReturnIsDelivered() {
        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(4);
            confirmCallback.confirm(cd, true, null);
            return null;
        }).when(template).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        assertEquals(DeliveryOutcome.DELIVERED, publisher.publish(message()));
    }

    @Test
    void brokerNackIsDefiniteFailure() {
        doAnswer(invocation -> {
            CorrelationData cd = invocation.getArgument(4);
            confirmCallback.confirm(cd, false, "broker nack");
            return null;
        }).when(template).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        assertEquals(DeliveryOutcome.FAILED, publisher.publish(message()));
    }

    @Test
    void returnedMessageIsDefiniteFailure() {
        doAnswer(invocation -> {
            Message msg = new Message(new byte[0], new MessageProperties());
            msg.getMessageProperties().setCorrelationId("555006");
            returnCallback.returnedMessage(msg, 312, "NO_ROUTE", "ex", "rk");
            return null;
        }).when(template).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        assertEquals(DeliveryOutcome.FAILED, publisher.publish(message()));
    }

    @Test
    void confirmTimeoutIsUnknownNotFailure() {
        // convertAndSend 不回任何回调，等待超时
        assertEquals(DeliveryOutcome.UNKNOWN, publisher.publish(message()));
    }

    @Test
    void faultSwitchIsDefiniteFailure() {
        when(faultSwitch.isSendFailureEnabled()).thenReturn(true);
        assertEquals(DeliveryOutcome.FAILED, publisher.publish(message()));
        verify(template, never()).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class), any(CorrelationData.class));
    }
}
