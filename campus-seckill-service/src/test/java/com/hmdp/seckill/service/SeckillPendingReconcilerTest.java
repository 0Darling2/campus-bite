package com.hmdp.seckill.service;

import com.hmdp.seckill.client.OrderStatusClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 秒杀待对账任务单测：
 * 订单已落库只清记录、确认不存在才回补、order-service 不可用时保留记录下轮重试、
 * 宽限期内不提前判定、补偿失败不删记录。
 */
class SeckillPendingReconcilerTest {

    private static final String KEY = "seckill:pending:555006";
    private static final String VALUE = "9001:1010:1700000000000";

    private StringRedisTemplate rt;
    private ValueOperations<String, String> valueOps;
    private OrderStatusClient orderStatusClient;
    private SeckillService seckillService;
    private SeckillPendingReconciler reconciler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        rt = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        when(rt.opsForValue()).thenReturn(valueOps);
        orderStatusClient = Mockito.mock(OrderStatusClient.class);
        seckillService = Mockito.mock(SeckillService.class);
        reconciler = new SeckillPendingReconciler(rt, orderStatusClient, seckillService);
        ReflectionTestUtils.setField(reconciler, "pendingGraceSeconds", 0L);
        when(valueOps.get(KEY)).thenReturn(VALUE);
    }

    @Test
    void existingOrderOnlyCleansPendingRecord() {
        when(orderStatusClient.orderExists(555006L)).thenReturn(Boolean.TRUE);

        reconciler.reconcileOne(KEY);

        verify(rt).delete(KEY);
        verifyNoInteractions(seckillService);
    }

    @Test
    void missingOrderCompensatesThenDeletesPendingRecord() {
        when(orderStatusClient.orderExists(555006L)).thenReturn(Boolean.FALSE);
        when(seckillService.compensateSeckill(9001L, 1010L, 555006L)).thenReturn(true);

        reconciler.reconcileOne(KEY);

        verify(seckillService).compensateSeckill(9001L, 1010L, 555006L);
        verify(rt).delete(KEY);
    }

    @Test
    void compensationFailureKeepsPendingRecordForNextRound() {
        when(orderStatusClient.orderExists(555006L)).thenReturn(Boolean.FALSE);
        when(seckillService.compensateSeckill(9001L, 1010L, 555006L)).thenReturn(false);

        reconciler.reconcileOne(KEY);

        verify(seckillService).compensateSeckill(9001L, 1010L, 555006L);
        verify(rt, never()).delete(anyString());
    }

    @Test
    void unavailableOrderServiceSkipsWithoutTouchingRedis() {
        when(orderStatusClient.orderExists(555006L)).thenReturn(null);

        reconciler.reconcileOne(KEY);

        verify(rt, never()).delete(anyString());
        verifyNoInteractions(seckillService);
    }

    @Test
    void withinGracePeriodSkipsBeforeQueryingOrderService() {
        ReflectionTestUtils.setField(reconciler, "pendingGraceSeconds", 60L);
        when(valueOps.get(KEY)).thenReturn("9001:1010:" + System.currentTimeMillis());

        reconciler.reconcileOne(KEY);

        verifyNoInteractions(orderStatusClient);
        verifyNoInteractions(seckillService);
        verify(rt, never()).delete(anyString());
    }

    @Test
    void malformedPendingValueIsIgnored() {
        when(valueOps.get(KEY)).thenReturn("bad-value");

        reconciler.reconcileOne(KEY);

        verifyNoInteractions(orderStatusClient);
        verifyNoInteractions(seckillService);
        verify(rt, never()).delete(anyString());
    }
}
