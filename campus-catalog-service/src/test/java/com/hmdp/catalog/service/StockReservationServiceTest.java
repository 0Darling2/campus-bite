package com.hmdp.catalog.service;

import cn.hutool.json.JSONUtil;
import com.hmdp.catalog.dto.StockReserveItemSnapshot;
import com.hmdp.catalog.dto.StockReserveRequest;
import com.hmdp.catalog.dto.StockReserveResponse;
import com.hmdp.catalog.entity.Dish;
import com.hmdp.catalog.entity.StockReservation;
import com.hmdp.catalog.mapper.DishMapper;
import com.hmdp.catalog.mapper.StockReservationMapper;
import com.hmdp.common.api.Result;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.common.tenant.TenantMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * D3 库存预占/释放核心逻辑单测（Mock 全部 Mapper/缓存/事务管理器）：
 * 覆盖预占成功、跨档口拒绝、库存不足拒绝、幂等重复、释放回补、重复释放不重复回补。
 */
class StockReservationServiceTest {

    private DishMapper dishMapper;
    private StockReservationMapper reservationMapper;
    private DishCacheService dishCacheService;
    private StockReservationService service;

    @BeforeEach
    void setUp() {
        dishMapper = Mockito.mock(DishMapper.class);
        reservationMapper = Mockito.mock(StockReservationMapper.class);
        dishCacheService = Mockito.mock(DishCacheService.class);
        PlatformTransactionManager txManager = Mockito.mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(Mockito.mock(TransactionStatus.class));
        service = new StockReservationService(dishMapper, reservationMapper, dishCacheService, txManager);
    }

    private Dish dish(long id, long shopId, long price) {
        Dish d = new Dish();
        d.setId(id);
        d.setShopId(shopId);
        d.setName("菜品" + id);
        d.setPrice(price);
        d.setStatus(1);
        d.setStock(10);
        return d;
    }

    private StockReserveRequest request(long orderId, long stallId, long dishId, int qty) {
        StockReserveRequest req = new StockReserveRequest();
        req.setOrderId(orderId);
        req.setUserId(1010L);
        req.setStallId(stallId);
        StockReserveRequest.Item item = new StockReserveRequest.Item();
        item.setDishId(dishId);
        item.setQuantity(qty);
        req.setItems(Collections.singletonList(item));
        return req;
    }

    @Test
    void reserveSuccessDeductsStockAndWritesReservation() {
        when(reservationMapper.selectById(1001L)).thenReturn(null);
        when(dishMapper.selectBatchIds(anyList())).thenReturn(Collections.singletonList(dish(1L, 1L, 1500L)));
        when(dishMapper.deductStock(1L, 1L, 2)).thenReturn(1);

        Result<StockReserveResponse> result = service.reserve(request(1001L, 1L, 1L, 2));

        assertTrue(result.getSuccess());
        assertEquals(1001L, result.getData().getOrderId());
        assertEquals(3000L, result.getData().getAmount());
        assertEquals(1, result.getData().getItems().size());
        assertEquals("菜品1", result.getData().getItems().get(0).getDishName());

        ArgumentCaptor<StockReservation> captor = ArgumentCaptor.forClass(StockReservation.class);
        verify(reservationMapper).insert(captor.capture());
        StockReservation saved = captor.getValue();
        assertEquals(1001L, saved.getOrderId());
        assertEquals(1, saved.getStatus());
        assertEquals(3000L, saved.getAmount());
        assertTrue(saved.getItemsJson().contains("菜品1"));
        verify(dishCacheService).evictAfterCommit(1L);
        // 内部任务执行完必须恢复/清理租户上下文，不能把 PLATFORM 泄漏给线程后续请求
        assertEquals(TenantMode.NONE, TenantContext.mode());
    }

    @Test
    void reserveRejectsDishFromAnotherStall() {
        when(reservationMapper.selectById(1002L)).thenReturn(null);
        when(dishMapper.selectBatchIds(anyList())).thenReturn(Collections.singletonList(dish(4L, 2L, 1000L)));

        Result<StockReserveResponse> result = service.reserve(request(1002L, 1L, 4L, 1));

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMsg().contains("不属于"));
        verify(dishMapper, never()).deductStock(anyLong(), anyLong(), anyInt());
        verify(reservationMapper, never()).insert(any(StockReservation.class));
    }

    @Test
    void reserveRejectsWhenStockDeductAffectsZeroRows() {
        when(reservationMapper.selectById(1003L)).thenReturn(null);
        when(dishMapper.selectBatchIds(anyList())).thenReturn(Collections.singletonList(dish(1L, 1L, 1500L)));
        when(dishMapper.deductStock(1L, 1L, 1)).thenReturn(0);

        Result<StockReserveResponse> result = service.reserve(request(1003L, 1L, 1L, 1));

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMsg().contains("库存不足"));
        verify(reservationMapper, never()).insert(any(StockReservation.class));
        verify(dishCacheService, never()).evictAfterCommit(anyLong());
    }

    @Test
    void reserveIsIdempotentWhenAlreadyReserved() {
        StockReserveItemSnapshot snap = new StockReserveItemSnapshot();
        snap.setDishId(1L);
        snap.setDishName("菜品1");
        snap.setPrice(1500L);
        snap.setQuantity(2);
        snap.setSubtotal(3000L);
        StockReservation existing = new StockReservation();
        existing.setOrderId(1004L);
        existing.setShopId(1L);
        existing.setStatus(StockReservation.STATUS_RESERVED);
        existing.setAmount(3000L);
        existing.setItemsJson(JSONUtil.toJsonStr(Arrays.asList(snap)));
        when(reservationMapper.selectById(1004L)).thenReturn(existing);

        Result<StockReserveResponse> result = service.reserve(request(1004L, 1L, 1L, 2));

        assertTrue(result.getSuccess());
        assertEquals(3000L, result.getData().getAmount());
        verify(dishMapper, never()).deductStock(anyLong(), anyLong(), anyInt());
        verify(reservationMapper, never()).insert(any(StockReservation.class));
    }

    @Test
    void reserveRejectsWhenReservationWasReleased() {
        StockReservation existing = new StockReservation();
        existing.setOrderId(1005L);
        existing.setStatus(StockReservation.STATUS_RELEASED);
        when(reservationMapper.selectById(1005L)).thenReturn(existing);

        Result<StockReserveResponse> result = service.reserve(request(1005L, 1L, 1L, 1));

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMsg().contains("已释放"));
    }

    @Test
    void releaseRestoresStockWhenReserved() {
        StockReserveItemSnapshot snap = new StockReserveItemSnapshot();
        snap.setDishId(1L);
        snap.setDishName("菜品1");
        snap.setPrice(1500L);
        snap.setQuantity(2);
        snap.setSubtotal(3000L);
        StockReservation reservation = new StockReservation();
        reservation.setOrderId(2001L);
        reservation.setShopId(1L);
        reservation.setStatus(StockReservation.STATUS_RESERVED);
        reservation.setItemsJson(JSONUtil.toJsonStr(Arrays.asList(snap)));
        when(reservationMapper.selectById(2001L)).thenReturn(reservation);
        when(reservationMapper.markReleased(2001L)).thenReturn(1);

        Result<Void> result = service.release(2001L);

        assertTrue(result.getSuccess());
        verify(dishMapper).restoreStock(1L, 1L, 2);
        verify(dishCacheService).evictAfterCommit(1L);
    }

    @Test
    void releaseSkipsRestoreWhenAlreadyReleased() {
        StockReservation reservation = new StockReservation();
        reservation.setOrderId(2002L);
        reservation.setShopId(1L);
        reservation.setStatus(StockReservation.STATUS_RELEASED);
        reservation.setItemsJson("[]");
        when(reservationMapper.selectById(2002L)).thenReturn(reservation);

        Result<Void> result = service.release(2002L);

        assertTrue(result.getSuccess());
        verify(reservationMapper, never()).markReleased(anyLong());
        verify(dishMapper, never()).restoreStock(anyLong(), anyLong(), anyInt());
    }

    @Test
    void releaseSkipsRestoreWhenConcurrentReleaseWon() {
        StockReservation reservation = new StockReservation();
        reservation.setOrderId(2003L);
        reservation.setShopId(1L);
        reservation.setStatus(StockReservation.STATUS_RESERVED);
        reservation.setItemsJson("[]");
        when(reservationMapper.selectById(2003L)).thenReturn(reservation);
        // 条件更新影响 0 行：说明并发请求已经先释放了
        when(reservationMapper.markReleased(2003L)).thenReturn(0);

        Result<Void> result = service.release(2003L);

        assertTrue(result.getSuccess());
        verify(dishMapper, never()).restoreStock(anyLong(), anyLong(), anyInt());
    }
}
