package com.hmdp.admin.service;

import com.hmdp.admin.client.StatsClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * D5 admin-service BFF 聚合单测（Mock StatsClient，不启动 Spring/网络）：
 * 并行聚合三域字段、成功结果短 TTL 缓存命中、refresh 绕过缓存、下游失败/超时部分降级且不缓存。
 */
class OverviewServiceTest {

    private StatsClient statsClient;
    private OverviewService service;

    @BeforeEach
    void setUp() {
        statsClient = Mockito.mock(StatsClient.class);
        service = new OverviewService(statsClient,
                "http://127.0.0.1:8081", "http://127.0.0.1:8082", "http://127.0.0.1:8083");
        ReflectionTestUtils.setField(service, "cacheSeconds", 10L);
        ReflectionTestUtils.setField(service, "aggregateTimeoutMs", 1000L);
    }

    private Map<String, Object> userStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("students", 100);
        m.put("merchants", 5);
        m.put("admins", 1);
        return m;
    }

    private Map<String, Object> catalogStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stalls", 10);
        m.put("dishes", 48);
        m.put("onSaleDishes", 40);
        return m;
    }

    private Map<String, Object> orderStats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orders", 30);
        m.put("normalOrders", 20);
        m.put("seckillOrders", 10);
        m.put("completedAmount", 12345L);
        return m;
    }

    @Test
    void overviewAggregatesAllDomainsAndThenHitsCache() {
        when(statsClient.fetchStats(endsWith(":8081"), eq("/internal/user/stats"))).thenReturn(userStats());
        when(statsClient.fetchStats(endsWith(":8082"), eq("/internal/catalog/stats"))).thenReturn(catalogStats());
        when(statsClient.fetchStats(endsWith(":8083"), eq("/internal/order/stats"))).thenReturn(orderStats());

        Map<String, Object> first = service.overview(false);

        assertEquals(Boolean.FALSE, first.get("degraded"));
        assertTrue(((List<?>) first.get("unavailable")).isEmpty());
        assertEquals(100, first.get("students"));
        assertEquals(10, first.get("stalls"));
        assertEquals(48, first.get("dishes"));
        assertEquals(30, first.get("orders"));
        assertEquals(12345L, first.get("completedAmount"));
        assertEquals("MISS", first.get("cache"));
        assertNotNull(first.get("generatedAt"));

        // 第二次未过期直接命中缓存：不再调用下游
        Map<String, Object> second = service.overview(false);
        assertEquals("HIT", second.get("cache"));
        assertEquals(100, second.get("students"));
        verify(statsClient, times(1)).fetchStats(endsWith(":8081"), eq("/internal/user/stats"));
    }

    @Test
    void refreshBypassesCacheAndReaggregates() {
        when(statsClient.fetchStats(anyString(), anyString())).thenAnswer(inv -> {
            String path = inv.getArgument(1);
            if (path.contains("/user/")) return userStats();
            if (path.contains("/catalog/")) return catalogStats();
            return orderStats();
        });
        service.overview(false);
        Map<String, Object> refreshed = service.overview(true);
        assertEquals("MISS", refreshed.get("cache"));
        verify(statsClient, times(2)).fetchStats(endsWith(":8081"), eq("/internal/user/stats"));
    }

    @Test
    void downstreamFailureDegradesPartiallyWithoutPoisoningCache() {
        when(statsClient.fetchStats(endsWith(":8081"), eq("/internal/user/stats"))).thenReturn(userStats());
        when(statsClient.fetchStats(endsWith(":8082"), eq("/internal/catalog/stats"))).thenReturn(catalogStats());
        when(statsClient.fetchStats(endsWith(":8083"), eq("/internal/order/stats")))
                .thenThrow(new StatsClient.StatsUnavailableException("ConnectException: refused"));

        Map<String, Object> degraded = service.overview(false);

        assertEquals(Boolean.TRUE, degraded.get("degraded"));
        assertEquals(java.util.Collections.singletonList("order"), degraded.get("unavailable"));
        assertEquals(100, degraded.get("students"));
        assertEquals(10, degraded.get("stalls"));
        assertFalse(degraded.containsKey("orders"));
        assertTrue(((Map<?, ?>) degraded.get("errors")).containsKey("order"));

        // 降级结果不写缓存：下游恢复后下一次请求立即拿到完整数据
        when(statsClient.fetchStats(endsWith(":8083"), eq("/internal/order/stats"))).thenReturn(orderStats());
        Map<String, Object> recovered = service.overview(false);
        assertEquals(Boolean.FALSE, recovered.get("degraded"));
        assertEquals(30, recovered.get("orders"));
        assertEquals("MISS", recovered.get("cache"));
    }

    @Test
    void slowDownstreamTimesOutAndDegrades() {
        when(statsClient.fetchStats(endsWith(":8081"), eq("/internal/user/stats"))).thenAnswer(inv -> {
            Thread.sleep(600);
            return userStats();
        });
        when(statsClient.fetchStats(endsWith(":8082"), eq("/internal/catalog/stats"))).thenReturn(catalogStats());
        when(statsClient.fetchStats(endsWith(":8083"), eq("/internal/order/stats"))).thenReturn(orderStats());
        ReflectionTestUtils.setField(service, "aggregateTimeoutMs", 150L);

        Map<String, Object> degraded = service.overview(true);

        assertEquals(Boolean.TRUE, degraded.get("degraded"));
        assertTrue(((List<?>) degraded.get("unavailable")).contains("user"));
        assertEquals(30, degraded.get("orders"));
        assertEquals("timeout", ((Map<?, ?>) degraded.get("errors")).get("user"));
    }
}
