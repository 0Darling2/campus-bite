package com.hmdp.config;

import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.hmdp.common.tenant.TenantContextMissingException;
import net.sf.jsqlparser.expression.LongValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MybatisConfigTest {

    private final TenantLineHandler handler = MybatisConfig.tenantLineHandler();

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void nonTenantTablesAlwaysIgnored() {
        assertTrue(handler.ignoreTable("tb_user"));
        assertTrue(handler.ignoreTable("`tb_shop`"));
        assertTrue(handler.ignoreTable("TB_ORDER"));

        TenantContext.enterMerchant(1L);
        assertTrue(handler.ignoreTable("tb_voucher"));

        TenantContext.enterPlatform();
        assertTrue(handler.ignoreTable("tb_user"));
    }

    @Test
    void tenantTableFailsClosedWhenContextNone() {
        assertEquals(com.hmdp.common.tenant.TenantMode.NONE, TenantContext.mode());
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("tb_dish"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("`tb_dish`"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("TB_DISH"));
        assertThrows(TenantContextMissingException.class, handler::getTenantId);
    }

    @Test
    void merchantModeFiltersByShopId() {
        TenantContext.enterMerchant(2L);
        assertFalse(handler.ignoreTable("tb_dish"));
        assertFalse(handler.ignoreTable("`tb_dish`"));
        LongValue tenantId = (LongValue) handler.getTenantId();
        assertEquals(2L, tenantId.getValue());
        assertEquals("shop_id", handler.getTenantIdColumn());
        // 非租户表仍忽略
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
