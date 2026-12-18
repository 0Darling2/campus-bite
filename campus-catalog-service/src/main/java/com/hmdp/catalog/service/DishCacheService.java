package com.hmdp.catalog.service;

import cn.hutool.json.JSONUtil;
import com.hmdp.catalog.entity.Dish;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 菜品详情缓存 cache:dish:{dishId}（§8B.5）。
 * <p>
 * 读策略（Cache Aside）：
 * <ul>
 *   <li>命中且非空 → 直接返回，不打 DB；</li>
 *   <li>命中空字符串 → 说明最近确认过“不存在”，直接返回 null（防穿透）；</li>
 *   <li>未命中 → 回源 DB；DB 无写入空字符串 TTL 2 分钟；DB 有写入 JSON，TTL 30 分钟 + 随机 0~5 分钟（防雪崩）。</li>
 * </ul>
 * 写策略（商家改菜/删除）：先更新 DB，事务提交后再删缓存（不更新缓存，避免并发写覆盖旧值）；
 * 提交后 500ms 再延迟删一次（延迟双删），降低“并发读把旧值回填”的窗口。
 * Redis 异常只记录 WARN 并降级为回源 DB，不阻断业务（TTL 兜底最终一致）。
 */
@Slf4j
@Service
public class DishCacheService {

    private final StringRedisTemplate stringRedisTemplate;

    /** 菜品缓存开关：设 false 可旁路缓存（压测对比/Redis 故障应急） */
    @Value("${campus.dish-cache.enabled:true}")
    private boolean enabled;

    /** 延迟双删线程（守护线程，不影响 JVM 退出） */
    private static final ScheduledExecutorService EVICT_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "dish-cache-delayed-evict");
                t.setDaemon(true);
                return t;
            });

    public DishCacheService(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /** 缓存读取结果：hit=false 表示未命中需要回源；hit=true 且 value=null 表示命中了空值缓存。 */
    public static final class Lookup {
        private final boolean hit;
        private final Dish value;

        private Lookup(boolean hit, Dish value) {
            this.hit = hit;
            this.value = value;
        }

        public static Lookup miss() {
            return new Lookup(false, null);
        }

        public static Lookup hit(Dish value) {
            return new Lookup(true, value);
        }

        public boolean isHit() {
            return hit;
        }

        public Dish getValue() {
            return value;
        }
    }

    public Lookup get(Long dishId) {
        if (!enabled || dishId == null) {
            return Lookup.miss();
        }
        String key = RedisConstants.CACHE_DISH_KEY + dishId;
        try {
            String raw = stringRedisTemplate.opsForValue().get(key);
            if (raw == null) {
                return Lookup.miss();
            }
            if (raw.isEmpty()) {
                // 空字符串 = 空值缓存，代表“这个 id 不存在”
                return Lookup.hit(null);
            }
            return Lookup.hit(JSONUtil.toBean(raw, Dish.class));
        } catch (Exception e) {
            // Redis 挂了不能让商品详情不可用：降级回源 DB
            log.warn("读取菜品缓存失败，降级回源 DB key={}: {}", key, e.toString());
            return Lookup.miss();
        }
    }

    /** 回源 DB 后写入缓存（dish 为 null 时写空值防穿透）。 */
    public void put(Long dishId, Dish dish) {
        if (!enabled || dishId == null) {
            return;
        }
        String key = RedisConstants.CACHE_DISH_KEY + dishId;
        try {
            if (dish == null) {
                stringRedisTemplate.opsForValue().set(key, "",
                        RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                return;
            }
            // 30 分钟 + 随机 0~5 分钟：避免同一批菜品缓存同时失效造成雪崩
            long ttlSeconds = TimeUnit.MINUTES.toSeconds(RedisConstants.CACHE_DISH_TTL_MINUTES)
                    + ThreadLocalRandom.current().nextInt(0, 301);
            stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(dish), ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("写入菜品缓存失败 key={}: {}", key, e.toString());
        }
    }

    /**
     * 写操作（改菜/删除）后调用：如果当前有事务，就等事务提交后再删缓存；
     * 否则立即删。删完 500ms 再删一次（延迟双删）。
     */
    public void evictAfterCommit(Long dishId) {
        if (dishId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictNowAndDelayed(dishId);
                }
            });
        } else {
            evictNowAndDelayed(dishId);
        }
    }

    private void evictNowAndDelayed(Long dishId) {
        deleteKey(dishId);
        try {
            EVICT_EXECUTOR.schedule(() -> deleteKey(dishId), 500, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            log.warn("提交延迟删缓存任务失败 dishId={}: {}", dishId, e.toString());
        }
    }

    /** 立即删除缓存；失败只记 WARN，靠 TTL 兜底。 */
    public void deleteKey(Long dishId) {
        if (!enabled || dishId == null) {
            return;
        }
        String key = RedisConstants.CACHE_DISH_KEY + dishId;
        try {
            stringRedisTemplate.delete(key);
        } catch (Exception e) {
            log.warn("删除菜品缓存失败（TTL 兜底） key={}: {}", key, e.toString());
        }
    }

    /** 供测试判断开关状态 */
    boolean isEnabled() {
        return enabled;
    }
}
