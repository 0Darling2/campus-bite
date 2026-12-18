package com.hmdp.order.config;

import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.hmdp.common.tenant.TenantContext;
import com.hmdp.common.tenant.TenantContextMissingException;
import com.hmdp.common.tenant.TenantMode;
import net.sf.jsqlparser.expression.LongValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * order-service 租户插件 fail-closed 单测：
 * tb_order / tb_order_item 在上下文缺失(NONE)时必须抛异常拒绝；
 * 商家模式追加 shop_id 条件；平台/学生只读模式跳过过滤（业务 SQL 显式 user_id）。
 */
class MybatisConfigTest {

    private final TenantLineHandler handler = MybatisConfig.tenantLineHandler();

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void nonTenantTablesAreIgnoredInEveryMode() {
        assertTrue(handler.ignoreTable("tb_log"));
        assertTrue(handler.ignoreTable("`tb_shop`"));
        TenantContext.enterMerchant(1L);
        assertTrue(handler.ignoreTable("TB_DISH"));
    }

    @Test
    void tenantTablesFailClosedWhenContextNone() {
        assertEquals(TenantMode.NONE, TenantContext.mode());
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("tb_order"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("`tb_order_item`"));
        assertThrows(TenantContextMissingException.class, () -> handler.ignoreTable("TB_ORDER"));
        assertThrows(TenantContextMissingException.class, handler::getTenantId);
    }

    @Test
    void merchantModeAppendsShopIdCondition() {
        TenantContext.enterMerchant(3L);
        assertFalse(handler.ignoreTable("tb_order"));
        assertFalse(handler.ignoreTable("`tb_order_item`"));
        assertEquals("shop_id", handler.getTenantIdColumn());
        assertEquals(3L, ((LongValue) handler.getTenantId()).getValue());
        assertTrue(handler.ignoreTable("tb_log"));
    }

    @Test
    void platformAndPublicReadonlyBypassTenantFilter() {
        TenantContext.enterPlatform();
        assertTrue(handler.ignoreTable("tb_order"));
        assertNull(TenantContext.getShopId());
        assertThrows(TenantContextMissingException.class, handler::getTenantId);

        TenantContext.enterPublicReadonly();
        assertTrue(handler.ignoreTable("tb_order_item"));
        assertThrows(TenantContextMissingException.class, handler::getTenantId);
    }
}
