package com.hmdp.catalog.service;

import com.hmdp.catalog.dto.SeckillDeductRequest;
import com.hmdp.catalog.entity.SeckillDeduction;
import com.hmdp.catalog.mapper.SeckillDeductionMapper;
import com.hmdp.catalog.mapper.SeckillVoucherMapper;
import com.hmdp.common.api.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * D4 秒杀 DB 库存扣减单测（Mock Mapper/事务管理器）：
 * 首次消息插扣减记录并条件扣库存、重复消息幂等跳过、DB 库存不足抛拒绝返回 fail 且触发回滚。
 */
class SeckillDeductionServiceTest {

    private SeckillDeductionMapper deductionMapper;
    private SeckillVoucherMapper voucherMapper;
    private PlatformTransactionManager txManager;
    private TransactionStatus txStatus;
    private SeckillDeductionService service;

    @BeforeEach
    void setUp() {
        deductionMapper = Mockito.mock(SeckillDeductionMapper.class);
        voucherMapper = Mockito.mock(SeckillVoucherMapper.class);
        txManager = Mockito.mock(PlatformTransactionManager.class);
        txStatus = Mockito.mock(TransactionStatus.class);
        when(txManager.getTransaction(any())).thenReturn(txStatus);
        service = new SeckillDeductionService(deductionMapper, voucherMapper, txManager);
    }

    @Test
    void deductSuccessInsertsDeductionAndDecrementsStock() {
        when(deductionMapper.selectById(7001L)).thenReturn(null);
        when(deductionMapper.insert(any(SeckillDeduction.class))).thenReturn(1);
        when(voucherMapper.deductStock(9001L)).thenReturn(1);

        Result<Boolean> result = service.deduct(7001L, 9001L);

        assertTrue(result.getSuccess());
        assertEquals(Boolean.TRUE, result.getData());
        ArgumentCaptor<SeckillDeduction> captor = ArgumentCaptor.forClass(SeckillDeduction.class);
        verify(deductionMapper).insert(captor.capture());
        assertEquals(7001L, captor.getValue().getOrderId());
        assertEquals(9001L, captor.getValue().getVoucherId());
        verify(voucherMapper).deductStock(9001L);
        verify(txManager).commit(txStatus);
    }

    @Test
    void deductDuplicateMessageIsIdempotentAndSkipsStockUpdate() {
        SeckillDeduction existing = new SeckillDeduction();
        existing.setOrderId(7002L);
        existing.setVoucherId(9001L);
        when(deductionMapper.selectById(7002L)).thenReturn(existing);

        Result<Boolean> result = service.deduct(7002L, 9001L);

        assertTrue(result.getSuccess());
        assertEquals(Boolean.FALSE, result.getData());
        verify(deductionMapper, never()).insert(any(SeckillDeduction.class));
        verify(voucherMapper, never()).deductStock(anyLong());
    }

    @Test
    void deductRejectsWhenDbStockIsZeroAndRollsBack() {
        when(deductionMapper.selectById(7003L)).thenReturn(null);
        when(deductionMapper.insert(any(SeckillDeduction.class))).thenReturn(1);
        when(voucherMapper.deductStock(9001L)).thenReturn(0);

        Result<Boolean> result = service.deduct(7003L, 9001L);

        assertFalse(result.getSuccess());
        assertTrue(result.getErrorMsg().contains("秒杀 DB 库存不足"));
        // 必须抛异常触发事务回滚，而不是 commit 一条没有扣到库存的扣减记录
        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(txStatus);
    }

    @Test
    void deductRejectsIncompleteRequestWithoutTouchingDb() {
        Result<Boolean> result = service.deduct(new SeckillDeductRequest());
        assertFalse(result.getSuccess());
        verifyNoInteractions(deductionMapper, voucherMapper);
    }
}
