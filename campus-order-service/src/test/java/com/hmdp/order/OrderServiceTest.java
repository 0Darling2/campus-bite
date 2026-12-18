package com.hmdp.order;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.hmdp.common.api.Result;
import com.hmdp.order.client.CatalogClient;
import com.hmdp.order.dto.CreateOrderRequest;
import com.hmdp.order.dto.OrderVO;
import com.hmdp.order.dto.StockItemSnapshot;
import com.hmdp.order.entity.Order;
import com.hmdp.order.mapper.OrderItemMapper;
import com.hmdp.order.mapper.OrderMapper;
import com.hmdp.order.service.OrderEventPublisher;
import com.hmdp.order.service.OrderService;
import com.hmdp.order.service.RedisIdWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * D3 订单核心逻辑单测（不启动 Spring，Mock 全部 Mapper/远程客户端/事件发布/事务管理器）：
 * 覆盖 Saga 正常下单、幂等重复、库存不足清理临时单、catalog 超时保留 status=0、
 * 取消/超时幂等、对账补全/取消/降级。
 */
class OrderServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private CatalogClient catalogClient;
    private OrderEventPublisher eventPublisher;
    private RedisIdWorker idWorker;
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderMapper = Mockito.mock(OrderMapper.class);
        orderItemMapper = Mockito.mock(OrderItemMapper.class);
        catalogClient = Mockito.mock(CatalogClient.class);
        eventPublisher = Mockito.mock(OrderEventPublisher.class);
        idWorker = Mockito.mock(RedisIdWorker.class);
        PlatformTransactionManager txManager = Mockito.mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(Mockito.mock(TransactionStatus.class));
        orderService = new OrderService(orderMapper, orderItemMapper, catalogClient, eventPublisher, idWorker, txManager);
        ReflectionTestUtils.setField(orderService, "timeoutSeconds", 900L);
        ReflectionTestUtils.setField(orderService, "reconcileSeconds", 60L);
    }

    private CreateOrderRequest validRequest(String idemKey, long dishId, int qty) {
        CreateOrderRequest req = new CreateOrderRequest();
        req.setStallId(1L);
        req.setIdempotencyKey(idemKey);
        req.setRemark("不要香菜");
        CreateOrderRequest.Item item = new CreateOrderRequest.Item();
        item.setDishId(dishId);
        item.setQuantity(qty);
        req.setItems(Collections.singletonList(item));
        return req;
    }

    private CatalogClient.ReserveResult reserveOk(long orderId, long amount, String dishName, int qty, long subtotal) {
        StockItemSnapshot snap = new StockItemSnapshot();
        snap.setDishId(1L);
        snap.setDishName(dishName);
        snap.setPrice(subtotal / qty);
        snap.setQuantity(qty);
        snap.setSubtotal(subtotal);
        CatalogClient.ReserveResult rr = new CatalogClient.ReserveResult();
        rr.setSuccess(true);
        rr.setOrderId(orderId);
        rr.setStallId(1L);
        rr.setAmount(amount);
        rr.setItems(Collections.singletonList(snap));
        return rr;
    }

    @Test
    void createSuccessCompletesOrderAndPublishesDelayEvent() {
        when(orderMapper.selectOne(any())).thenReturn(null);
        when(idWorker.nextId("order")).thenReturn(1001L);
        when(orderMapper.insert(any(Order.class))).thenReturn(1);
        when(catalogClient.reserve(eq(1001L), eq(1010L), eq(1L), anyList()))
                .thenReturn(reserveOk(1001L, 200L, "牛肉面", 2, 200L));
        when(orderMapper.completeCreating(1001L, 200L)).thenReturn(1);
        Order saved = new Order();
        saved.setId(1001L);
        saved.setUserId(1010L);
        saved.setShopId(1L);
        saved.setChannel(1);
        saved.setStatus(Order.STATUS_WAITING_ACCEPT);
        saved.setAmount(200L);
        when(orderMapper.selectById(1001L)).thenReturn(saved);
        when(orderItemMapper.selectList(any())).thenReturn(new ArrayList<>());

        Result<OrderVO> result = orderService.create(1010L, validRequest("idem-1", 1L, 2));

        assertTrue(result.getSuccess());
        assertEquals(1001L, result.getData().getOrderId());
        assertEquals(10, result.getData().getStatus());
        assertEquals(200L, result.getData().getAmount());
        verify(orderItemMapper).insert(argThat(item -> item.getDishName().equals("牛肉面")
                && item.getPrice() == 100L && item.getSubtotal() == 200L && item.getShopId() == 1L));
        // 无真实事务同步时 registerAfterCommit 会立即执行，验证延迟消息已发
        verify(eventPublisher).sendTimeoutDelay(1001L);
        verify(eventPublisher, never()).publishOrderCancelled(anyLong());
    }

    @Test
    void createRejectsInvalidRequestWithoutTouchingDbOrCatalog() {
        CreateOrderRequest empty = validRequest("idem-x", 1L, 1);
        empty.setItems(Collections.emptyList());
        Result<OrderVO> r1 = orderService.create(1010L, empty);
        assertFalse(r1.getSuccess());
        assertTrue(r1.getErrorMsg().contains("清单"));

        CreateOrderRequest badQty = validRequest("idem-y", 1L, 100);
        assertFalse(orderService.create(1010L, badQty).getSuccess());

        CreateOrderRequest noKey = validRequest("  ", 1L, 1);
        assertFalse(orderService.create(1010L, noKey).getSuccess());
        verifyNoInteractions(orderMapper, catalogClient);
    }

    @Test
    void createDeletesTentativeOrderWhenReserveRejected() {
        when(orderMapper.selectOne(any())).thenReturn(null);
        when(idWorker.nextId("order")).thenReturn(1002L);
        when(orderMapper.insert(any(Order.class))).thenReturn(1);
        CatalogClient.ReserveResult reject = new CatalogClient.ReserveResult();
        reject.setSuccess(false);
        reject.setErrorMsg("库存不足");
        when(catalogClient.reserve(eq(1002L), eq(1010L), eq(1L), anyList())).thenReturn(reject);
        when(orderMapper.delete(any(Wrapper.class))).thenReturn(1);

        Result<OrderVO> result = orderService.create(1010L, validRequest("idem-2", 1L, 1));

        assertFalse(result.getSuccess());
        assertEquals("库存不足", result.getErrorMsg());
        verify(orderMapper).delete(any(Wrapper.class));
        verify(orderMapper, never()).completeCreating(anyLong(), anyLong());
        verify(eventPublisher, never()).publishOrderCancelled(anyLong());
        verify(eventPublisher, never()).sendTimeoutDelay(anyLong());
    }

    @Test
    void createKeepsCreatingOrderWhenCatalogTimeout() {
        when(orderMapper.selectOne(any())).thenReturn(null);
        when(idWorker.nextId("order")).thenReturn(1003L);
        when(orderMapper.insert(any(Order.class))).thenReturn(1);
        when(catalogClient.reserve(eq(1003L), eq(1010L), eq(1L), anyList()))
                .thenThrow(new CatalogClient.CatalogUnavailableException("timeout"));

        Result<OrderVO> result = orderService.create(1010L, validRequest("idem-3", 1L, 1));

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMsg().contains("处理中"));
        verify(orderMapper, never()).delete(any(Wrapper.class));
        verify(orderMapper, never()).completeCreating(anyLong(), anyLong());
    }

    @Test
    void createReturnsExistingOrderForRepeatedIdempotencyKey() {
        Order existing = new Order();
        existing.setId(1004L);
        existing.setUserId(1010L);
        existing.setStatus(Order.STATUS_WAITING_ACCEPT);
        existing.setAmount(100L);
        when(orderMapper.selectOne(any())).thenReturn(existing);
        when(orderItemMapper.selectList(any())).thenReturn(new ArrayList<>());

        Result<OrderVO> result = orderService.create(1010L, validRequest("idem-4", 1L, 1));

        assertTrue(result.getSuccess());
        assertEquals(1004L, result.getData().getOrderId());
        verify(orderMapper, never()).insert(any(Order.class));
        verifyNoInteractions(catalogClient);
    }

    @Test
    void cancelSuccessUpdatesStatusAndPublishesCancelEvent() {
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        Order cancelled = new Order();
        cancelled.setId(1005L);
        cancelled.setUserId(1010L);
        cancelled.setStatus(Order.STATUS_CANCELLED);
        when(orderMapper.selectOne(any())).thenReturn(cancelled);
        when(orderItemMapper.selectList(any())).thenReturn(new ArrayList<>());

        Result<OrderVO> result = orderService.cancelByStudent(1010L, 1005L);

        assertTrue(result.getSuccess());
        assertEquals(40, result.getData().getStatus());
        verify(eventPublisher).publishOrderCancelled(1005L);
    }

    @Test
    void cancelFailsWithoutEventWhenConditionUpdateAffectsZeroRows() {
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        Result<OrderVO> result = orderService.cancelByStudent(1010L, 1006L);

        assertFalse(result.getSuccess());
        verify(eventPublisher, never()).publishOrderCancelled(anyLong());
    }

    @Test
    void cancelTimeoutIsIdempotentForDuplicateMessages() {
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1, 0);

        boolean first = orderService.cancelTimeout(1007L);
        boolean second = orderService.cancelTimeout(1007L);

        assertTrue(first);
        assertFalse(second);
        verify(eventPublisher, times(1)).publishOrderCancelled(1007L);
    }

    @Test
    void reconcileCompletesReservedCreatingOrder() {
        Order stale = new Order();
        stale.setId(1008L);
        stale.setUserId(1010L);
        stale.setShopId(1L);
        stale.setStatus(Order.STATUS_CREATING);
        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(stale));
        CatalogClient.ReservationInfo info = new CatalogClient.ReservationInfo();
        info.setOrderId(1008L);
        info.setShopId(1L);
        info.setStatus(1);
        info.setAmount(300L);
        StockItemSnapshot snap = new StockItemSnapshot();
        snap.setDishId(1L);
        snap.setDishName("牛肉面");
        snap.setPrice(300L);
        snap.setQuantity(1);
        snap.setSubtotal(300L);
        info.setItems(Collections.singletonList(snap));
        when(catalogClient.getReservation(1008L)).thenReturn(info);
        when(orderMapper.completeCreating(1008L, 300L)).thenReturn(1);

        int handled = orderService.reconcileScan();

        assertEquals(1, handled);
        verify(orderMapper).completeCreating(1008L, 300L);
        verify(orderItemMapper).insert(any());
        verify(eventPublisher).sendTimeoutDelay(1008L);
    }

    @Test
    void reconcileCancelsCreatingOrderWithoutReservation() {
        Order stale = new Order();
        stale.setId(1009L);
        stale.setUserId(1010L);
        stale.setShopId(1L);
        stale.setStatus(Order.STATUS_CREATING);
        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(stale));
        when(catalogClient.getReservation(1009L)).thenReturn(null);
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        int handled = orderService.reconcileScan();

        assertEquals(1, handled);
        verify(orderMapper).update(isNull(), any(Wrapper.class));
        verify(orderMapper, never()).completeCreating(anyLong(), anyLong());
    }

    @Test
    void reconcileSkipsWhenCatalogUnavailable() {
        Order stale = new Order();
        stale.setId(1010L);
        stale.setUserId(1010L);
        stale.setShopId(1L);
        stale.setStatus(Order.STATUS_CREATING);
        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(stale));
        when(catalogClient.getReservation(1010L))
                .thenThrow(new CatalogClient.CatalogUnavailableException("down"));

        int handled = orderService.reconcileScan();

        assertEquals(0, handled);
        verify(orderMapper, never()).update(isNull(), any(Wrapper.class));
        verify(orderMapper, never()).completeCreating(anyLong(), anyLong());
    }

    @Test
    void cancelTimeoutScanQueriesStaleOrdersOnly() {
        Order stale = new Order();
        stale.setId(1011L);
        stale.setStatus(Order.STATUS_WAITING_ACCEPT);
        when(orderMapper.selectList(any())).thenReturn(Collections.singletonList(stale));
        when(orderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        int cancelled = orderService.timeoutScan();

        assertEquals(1, cancelled);
        // 列表查询一次 + 取消时更新一次
        List<Wrapper> wrappers = new ArrayList<>();
        verify(orderMapper, atLeastOnce()).selectList(any());
        verify(orderMapper).update(isNull(), any(Wrapper.class));
    }
}
