package com.hmdp.gateway.support;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import static org.junit.jupiter.api.Assertions.*;

class AuthRulesTest {

    private static UserIdentity student() {
        return new UserIdentity(1010L, 0, null, "stu", null);
    }

    private static UserIdentity merchant(Long shopId) {
        return new UserIdentity(1012L, 1, shopId, "m", null);
    }

    private static UserIdentity admin() {
        return new UserIdentity(1011L, 2, null, "a", null);
    }

    @Test
    void publicWhitelist() {
        assertFalse(AuthRules.requiresAuth(HttpMethod.OPTIONS, "/merchant/dishes"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/portal/index.html"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/favicon.ico"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.POST, "/user/login"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.POST, "/user/code"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/campus/categories"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/campus/stalls/1"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/campus/reviews/1"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/blog/hot"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/shop/1"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/shop-type/list"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/upload/a.png"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/voucher/1"));
        assertFalse(AuthRules.requiresAuth(HttpMethod.GET, "/api/agent/health"));
    }

    @Test
    void protectedPaths() {
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/user/me"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/user/code"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/user/login"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/campus/orders"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/campus/orders/12"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/campus/orders"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/campus/categories"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/voucher/1"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/blog/hot"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/api/agent/health"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/merchant/dishes"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.GET, "/admin/users"));
        assertTrue(AuthRules.requiresAuth(HttpMethod.POST, "/voucher-order/seckill/1"));
    }

    @Test
    void orderAndInternalPathMatchers() {
        assertTrue(AuthRules.isOrderPath("/campus/orders"));
        assertTrue(AuthRules.isOrderPath("/campus/orders/9"));
        assertFalse(AuthRules.isOrderPath("/campus/orders-x"));
        assertFalse(AuthRules.isOrderPath("/campus/categories"));
        assertTrue(AuthRules.isInternalPath("/internal"));
        assertTrue(AuthRules.isInternalPath("/internal/catalog/test"));
        assertFalse(AuthRules.isInternalPath("/internal-x"));
        assertFalse(AuthRules.isInternalPath(null));
    }

    @Test
    void prefixMatcherRequiresSegmentBoundary() {
        assertTrue(AuthRules.matchesPrefix("/merchant", "/merchant"));
        assertTrue(AuthRules.matchesPrefix("/merchant/dishes", "/merchant"));
        assertFalse(AuthRules.matchesPrefix("/merchantx/dishes", "/merchant"));
    }

    @Test
    void rolePrecheck() {
        // 商家
        assertNull(AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", merchant(1L)));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", merchant(null)));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", student()));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", admin()));

        // 管理员
        assertNull(AuthRules.precheckRole(HttpMethod.GET, "/admin/users", admin()));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/admin/users", student()));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/admin/users", merchant(1L)));

        // 学生下单/秒杀
        assertNull(AuthRules.precheckRole(HttpMethod.POST, "/campus/orders", student()));
        assertNull(AuthRules.precheckRole(HttpMethod.POST, "/voucher-order/seckill/1", student()));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.POST, "/campus/orders", merchant(1L)));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.POST, "/campus/orders", admin()));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.POST, "/voucher-order/seckill/1", merchant(1L)));

        // 非受限路径
        assertNull(AuthRules.precheckRole(HttpMethod.GET, "/campus/categories", student()));
        assertNull(AuthRules.precheckRole(HttpMethod.GET, "/user/me", admin()));

        // identity 为空或 path 为空 -> 403
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", null));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, null, student()));
    }

    @Test
    void legacyTokenWithoutRoleTreatedAsStudent() {
        UserIdentity legacy = new UserIdentity(1010L, null, null, "old", null);
        assertEquals(0, legacy.roleOrStudent());
        assertNull(AuthRules.precheckRole(HttpMethod.POST, "/campus/orders", legacy));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/merchant/dishes", legacy));
        assertEquals(403, AuthRules.precheckRole(HttpMethod.GET, "/admin/users", legacy));
    }
}
