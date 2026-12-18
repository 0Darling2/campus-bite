package com.hmdp.config;

import com.hmdp.common.tenant.TenantMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TenantContextTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void defaultModeIsNoneAndNoShopId() {
        assertEquals(TenantMode.NONE, TenantContext.mode());
        assertNull(TenantContext.getShopId());
    }

    @Test
    void merchantModeCarriesShopId() {
        TenantContext.enterMerchant(7L);
        assertEquals(TenantMode.MERCHANT, TenantContext.mode());
        assertEquals(7L, TenantContext.getShopId());

        TenantContext.clear();
        assertEquals(TenantMode.NONE, TenantContext.mode());
        assertNull(TenantContext.getShopId());
    }

    @Test
    void platformAndPublicModesHaveNoShopId() {
        TenantContext.enterPlatform();
        assertEquals(TenantMode.PLATFORM, TenantContext.mode());
        assertNull(TenantContext.getShopId());

        TenantContext.enterPublicReadonly();
        assertEquals(TenantMode.PUBLIC_READONLY, TenantContext.mode());
        assertNull(TenantContext.getShopId());
    }

    @Test
    void runAsPlatformRestoresPreviousContext() {
        TenantContext.enterMerchant(3L);
        String result = TenantContext.runAsPlatform(() -> {
            assertEquals(TenantMode.PLATFORM, TenantContext.mode());
            assertNull(TenantContext.getShopId());
            return "ok";
        });
        assertEquals("ok", result);
        assertEquals(TenantMode.MERCHANT, TenantContext.mode());
        assertEquals(3L, TenantContext.getShopId());

        // 原上下文为空时执行后应恢复为 NONE
        TenantContext.clear();
        TenantContext.runAsPlatform(() -> assertEquals(TenantMode.PLATFORM, TenantContext.mode()));
        assertEquals(TenantMode.NONE, TenantContext.mode());

        // 异常也必须恢复
        TenantContext.enterMerchant(5L);
        assertThrows(IllegalStateException.class, () -> TenantContext.runAsPlatform((Runnable) () -> {
            throw new IllegalStateException("boom");
        }));
        assertEquals(TenantMode.MERCHANT, TenantContext.mode());
        assertEquals(5L, TenantContext.getShopId());
    }
}
