package com.hmdp.catalog.service;

import com.hmdp.catalog.entity.Dish;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 菜品详情缓存 cache:dish:{id} 单测：
 * 验证 Cache Aside 读逻辑（命中/空值防穿透/未命中回源/Redis 故障降级）与写后删缓存。
 */
class DishCacheServiceTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private DishCacheService cacheService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        cacheService = new DishCacheService(redisTemplate);
        ReflectionTestUtils.setField(cacheService, "enabled", true);
    }

    private Dish sampleDish() {
        Dish dish = new Dish();
        dish.setId(1L);
        dish.setShopId(1L);
        dish.setName("宫保鸡丁");
        dish.setPrice(1800L);
        dish.setStatus(1);
        return dish;
    }

    @Test
    void cacheHitReturnsDishWithoutTouchingDb() {
        Dish dish = sampleDish();
        when(valueOps.get("cache:dish:1")).thenReturn(
                "{\"id\":1,\"shopId\":1,\"name\":\"宫保鸡丁\",\"price\":1800,\"status\":1}");
        DishCacheService.Lookup lookup = cacheService.get(1L);
        assertTrue(lookup.isHit());
        assertNotNull(lookup.getValue());
        assertEquals("宫保鸡丁", lookup.getValue().getName());
        assertEquals(1800L, lookup.getValue().getPrice());
    }

    @Test
    void emptyStringCacheIsNullHit() {
        when(valueOps.get("cache:dish:999")).thenReturn("");
        DishCacheService.Lookup lookup = cacheService.get(999L);
        assertTrue(lookup.isHit());
        assertNull(lookup.getValue());
    }

    @Test
    void cacheMissReturnsMiss() {
        when(valueOps.get("cache:dish:2")).thenReturn(null);
        DishCacheService.Lookup lookup = cacheService.get(2L);
        assertFalse(lookup.isHit());
        assertNull(lookup.getValue());
    }

    @Test
    void redisFailureDegradesToMiss() {
        when(valueOps.get("cache:dish:3")).thenThrow(new RuntimeException("redis down"));
        DishCacheService.Lookup lookup = cacheService.get(3L);
        assertFalse(lookup.isHit());
    }

    @Test
    void putNonNullDishUses30MinPlusRandomTtl() {
        cacheService.put(1L, sampleDish());
        ArgumentCaptor<Long> ttlCaptor = ArgumentCaptor.forClass(Long.class);
        verify(valueOps).set(eq("cache:dish:1"), anyString(), ttlCaptor.capture(), eq(TimeUnit.SECONDS));
        long ttl = ttlCaptor.getValue();
        assertTrue(ttl >= 1800 && ttl <= 2100, "ttl should be 30min + 0~5min random, was " + ttl);
    }

    @Test
    void putNullDishWritesEmptyMarkerWith2MinTtl() {
        cacheService.put(999L, null);
        verify(valueOps).set("cache:dish:999", "", 2L, TimeUnit.MINUTES);
    }

    @Test
    void evictDeletesCacheKey() {
        cacheService.deleteKey(1L);
        verify(redisTemplate).delete("cache:dish:1");
    }

    @Test
    void disabledCacheBypassesEverything() {
        ReflectionTestUtils.setField(cacheService, "enabled", false);
        assertFalse(cacheService.get(1L).isHit());
        cacheService.put(1L, sampleDish());
        cacheService.deleteKey(1L);
        verifyNoInteractions(valueOps);
        verify(redisTemplate, never()).delete(anyString());
    }
}
