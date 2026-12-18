package com.hmdp.catalog.config;

import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.common.tenant.TenantContextMissingException;
import com.hmdp.common.tenant.TenantMode;
import net.sf.jsqlparser.expression.LongValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 租户插件 fail-closed 单测（对应验收 T10）：
 * 租户表 tb_dish 在上下文缺失（NONE）时必须抛异常拒绝，而不是忽略过滤查全平台。
 */
class MybatisConfigTest {

    private final TenantLineHandler handler = MybatisConfig.tenantLineHandler();

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void nonTenantTablesAreIgnoredInEveryMode() {
        assertTrue(handler.ignoreTable("tb_shop"));
        assertTrue(handler.ignoreTable("`tb_voucher`"));
        assertTrue(handler.ignoreTable("TB_BLOG"));

        TenantContext.enterMerchant(1L);
        assertTrue(handler.ignoreTable("tb_seckill_voucher"));
    }

    @Test
    void tenantTableFailsClosedWhenContextNone() {
        assertEquals(TenantMode.NONE, TenantContext.mode());
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("tb_dish"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("`tb_dish`"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("TB_DISH"));
        // D3 新增租户表 tb_stock_reservation 同样 fail-closed
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("tb_stock_reservation"));
        assertThrows(TenantContextMissingException.class, handler::getTenantId);
    }

    @Test
    void merchantModeAppendsShopIdCondition() {
        TenantContext.enterMerchant(2L);
        assertFalse(handler.ignoreTable("tb_dish"));
        assertFalse(handler.ignoreTable("`tb_dish`"));
        assertEquals("shop_id", handler.getTenantIdColumn());
        assertEquals(2L, ((LongValue) handler.getTenantId()).getValue());
        // 非租户表不受影响
        assertTrue(handler.ignoreTable("tb_shop"));
    }

    @Test
    void platformAndPublicReadonlyBypassTenantFilter() {
        TenantContext.enterPlatform();
        assertTrue(handler.ignoreTable("tb_dish"));
        assertNull(TenantContext.getShopId());
        assertThrows(TenantContextMissingException.class, handler::getTenantId);

        TenantContext.enterPublicReadonly();
        assertTrue(handler.ignoreTable("tb_dish"));
        assertThrows(TenantContextMissingException.class, handler::getTenantId);
    }
}
