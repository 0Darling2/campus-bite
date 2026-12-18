package com.hmdp.order;

import com.hmdp.order.client.CatalogClient;
import com.hmdp.order.entity.Order;
import com.hmdp.order.entity.OrderItem;
import com.hmdp.order.mapper.OrderItemMapper;
import com.hmdp.order.mapper.OrderMapper;
import com.hmdp.order.service.OrderEventPublisher;
import com.hmdp.order.service.OrderService;
import com.hmdp.order.service.RedisIdWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * D4 秒杀订单落库单测（Mock Mapper/事件发布/事务管理器）：
 * 正常落 tb_order(channel=2) + tb_order_item(voucher_id) 并在提交后发扣减事件；
 * 重复消息（已存在或并发主键冲突）幂等跳过并重发扣减事件（catalog 侧再按 orderId 去重）。
 */
class SeckillOrderServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private CatalogClient catalogClient;
    private OrderEventPublisher eventPublisher;
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderMapper = Mockito.mock(OrderMapper.class);
        orderItemMapper = Mockito.mock(OrderItemMapper.class);
        catalogClient = Mockito.mock(CatalogClient.class);
        eventPublisher = Mockito.mock(OrderEventPublisher.class);
        RedisIdWorker idWorker = Mockito.mock(RedisIdWorker.class);
        PlatformTransactionManager txManager = Mockito.mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(Mockito.mock(TransactionStatus.class));
        orderService = new OrderService(orderMapper, orderItemMapper, catalogClient, eventPublisher, idWorker, txManager);
        ReflectionTestUtils.setField(orderService, "timeoutSeconds", 900L);
        ReflectionTestUtils.setField(orderService, "reconcileSeconds", 60L);
    }

    @Test
    void createSeckillOrderPersistsChannel2OrderAndItemThenPublishesDeduct() {
        when(orderMapper.selectById(666001L)).thenReturn(null);
        when(orderMapper.insert(any(Order.class))).thenReturn(1);
        when(orderItemMapper.insert(any(OrderItem.class))).thenReturn(1);

        boolean created = orderService.createSeckillOrder(666001L, 1010L, 9001L, 1L, "秒杀双人餐", 990L);

        assertTrue(created);
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insert(orderCaptor.capture());
        Order order = orderCaptor.getValue();
        assertEquals(666001L, order.getId());
        assertEquals(1010L, order.getUserId());
        assertEquals(1L, order.getShopId());
        assertEquals(2, order.getChannel());
        assertEquals(10, order.getStatus());
        assertEquals(990L, order.getAmount());
        assertNull(order.getIdempotencyKey());

        ArgumentCaptor<OrderItem> itemCaptor = ArgumentCaptor.forClass(OrderItem.class);
        verify(orderItemMapper).insert(itemCaptor.capture());
        OrderItem item = itemCaptor.getValue();
        assertEquals(666001L, item.getOrderId());
        assertEquals(9001L, item.getVoucherId());
        assertNull(item.getDishId());
        assertEquals("秒杀双人餐", item.getDishName());
        assertEquals(990L, item.getPrice());
        assertEquals(1, item.getQuantity());
        assertEquals(990L, item.getSubtotal());
        verify(eventPublisher).publishSeckillDeduct(666001L, 9001L);
    }

    @Test
    void duplicateSeckillMessageSkipsInsertAndRepublishesDeductEvent() {
        Order existing = new Order();
        existing.setId(666002L);
        existing.setStatus(10);
        when(orderMapper.selectById(666002L)).thenReturn(existing);

        boolean created = orderService.createSeckillOrder(666002L, 1010L, 9001L, 1L, "秒杀双人餐", 990L);

        assertFalse(created);
        verify(orderMapper, never()).insert(any(Order.class));
        verify(orderItemMapper, never()).insert(any(OrderItem.class));
        verify(eventPublisher).publishSeckillDeduct(666002L, 9001L);
    }

    @Test
    void concurrentDuplicateKeyIsTreatedAsIdempotentAndRepublishesDeductEvent() {
        when(orderMapper.selectById(666003L)).thenReturn(null);
        when(orderMapper.insert(any(Order.class))).thenThrow(new DuplicateKeyException("duplicate"));

        boolean created = orderService.createSeckillOrder(666003L, 1010L, 9001L, 1L, "秒杀双人餐", 990L);

        assertFalse(created);
        verify(orderItemMapper, never()).insert(any(OrderItem.class));
        verify(eventPublisher).publishSeckillDeduct(666003L, 9001L);
    }

    @Test
    void invalidSeckillMessageThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createSeckillOrder(666004L, null, 9001L, 1L, "秒杀双人餐", 990L));
        verifyNoInteractions(orderMapper, orderItemMapper, eventPublisher);
    }
}
