package com.hmdp.gateway.support;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import static org.junit.jupiter.api.Assertions.*;

class RateLimitRuleTest {

    @Test
    void codeRuleUsesIpAndPhone() {
        RateLimitRule.QuotaConfig cfg = new RateLimitRule.QuotaConfig();
        RateLimitRule r = RateLimitRule.match(HttpMethod.POST, "/user/code", "13800138002", null, "10.0.0.1", cfg);
        assertNotNull(r);
        assertEquals("code", r.scene);
        assertEquals("rate:gw:code:10.0.0.1:13800138002", r.key);
        assertEquals(60000L, r.windowMillis);
        assertEquals(5, r.limit);

        RateLimitRule blank = RateLimitRule.match(HttpMethod.POST, "/user/code", "  ", null, "10.0.0.1", cfg);
        assertEquals("rate:gw:code:10.0.0.1:unknown", blank.key);
    }

    @Test
    void loginRuleUsesIp() {
        RateLimitRule r = RateLimitRule.match(HttpMethod.POST, "/user/login", null, null, "10.0.0.2",
                new RateLimitRule.QuotaConfig());
        assertNotNull(r);
        assertEquals("login", r.scene);
        assertEquals("rate:gw:login:10.0.0.2", r.key);
        assertEquals(10, r.limit);
        assertEquals(60000L, r.windowMillis);
    }

    @Test
    void seckillRuleUsesUserIdOrIp() {
        RateLimitRule.QuotaConfig cfg = new RateLimitRule.QuotaConfig();
        RateLimitRule byUser = RateLimitRule.match(HttpMethod.POST, "/voucher-order/seckill/5", null, "1010", "10.0.0.3", cfg);
        assertNotNull(byUser);
        assertEquals("seckill", byUser.scene);
        assertEquals("rate:gw:seckill:1010", byUser.key);
        assertEquals(5, byUser.limit);
        assertEquals(1000L, byUser.windowMillis);

        RateLimitRule byIp = RateLimitRule.match(HttpMethod.POST, "/voucher-order/seckill/5", null, null, "10.0.0.3", cfg);
        assertEquals("rate:gw:seckill:10.0.0.3", byIp.key);
    }

    @Test
    void orderRuleUsesUserIdOrIp() {
        RateLimitRule.QuotaConfig cfg = new RateLimitRule.QuotaConfig();
        RateLimitRule byUser = RateLimitRule.match(HttpMethod.POST, "/campus/orders", null, "1010", "10.0.0.4", cfg);
        assertNotNull(byUser);
        assertEquals("order.create", byUser.scene);
        assertEquals("rate:gw:order:1010", byUser.key);
        assertEquals(20, byUser.limit);
        assertEquals(60000L, byUser.windowMillis);

        RateLimitRule byIp = RateLimitRule.match(HttpMethod.POST, "/campus/orders", null, "", "10.0.0.4", cfg);
        assertEquals("rate:gw:order:10.0.0.4", byIp.key);
    }

    @Test
    void nonMatchingAndDisabled() {
        RateLimitRule.QuotaConfig cfg = new RateLimitRule.QuotaConfig();
        assertNull(RateLimitRule.match(HttpMethod.GET, "/user/code", null, null, "ip", cfg));
        assertNull(RateLimitRule.match(HttpMethod.GET, "/campus/orders", null, "1", "ip", cfg));
        assertNull(RateLimitRule.match(HttpMethod.POST, "/campus/categories", null, "1", "ip", cfg));
        assertNull(RateLimitRule.match(null, "/user/code", null, null, "ip", cfg));

        cfg.enabled = false;
        assertNull(RateLimitRule.match(HttpMethod.POST, "/user/code", null, null, "ip", cfg));
    }
}
