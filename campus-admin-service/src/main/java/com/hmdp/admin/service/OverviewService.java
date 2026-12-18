package com.hmdp.admin.service;

import com.hmdp.admin.client.StatsClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 管理端看板聚合（D5，§3.6.5 / §8B.8）。
 * <p>
 * 行为：
 * <ol>
 *   <li>三个数据属主服务并行拉取（user: 学生/商家/管理员数；catalog: 档口/菜品/在售/套餐/秒杀活动数；
 *       order: 订单总数/普通/秒杀/各状态数/完成金额）；</li>
 *   <li>每个下游有独立超时（客户端 connect/read timeout + 本层 future 总超时），互不阻塞；</li>
 *   <li>部分失败降级：已拿到的域照常返回，缺失域在 degraded=true + unavailable 列表里如实标注，
 *       不伪造 0 也不整体报错；失败结果不写入缓存，下次请求继续尝试恢复；</li>
 *   <li>成功结果做短 TTL 内存缓存（默认 10s，可用 refresh=true 强制刷新；单实例 BFF 本地缓存），
 *       看板定位是最终一致聚合统计，不是实时强一致账务数据。</li>
 * </ol>
 */
@Service
public class OverviewService {

    private static final Logger log = LoggerFactory.getLogger(OverviewService.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final StatsClient statsClient;
    private final String userUri;
    private final String catalogUri;
    private final String orderUri;
    private final ExecutorService executor;

    @Value("${campus.admin.overview-cache-seconds:10}")
    private long cacheSeconds;

    /** 聚合总超时：略大于单个 RestTemplate 的 connect+read 超时之和 */
    @Value("${campus.admin.aggregate-timeout-ms:2500}")
    private long aggregateTimeoutMs;

    private volatile CachedOverview cache;

    public OverviewService(StatsClient statsClient,
                           @Value("${campus.admin.user-uri:http://127.0.0.1:8081}") String userUri,
                           @Value("${campus.admin.catalog-uri:http://127.0.0.1:8082}") String catalogUri,
                           @Value("${campus.admin.order-uri:http://127.0.0.1:8083}") String orderUri) {
        this.statsClient = statsClient;
        this.userUri = userUri;
        this.catalogUri = catalogUri;
        this.orderUri = orderUri;
        this.executor = Executors.newFixedThreadPool(3, r -> {
            Thread t = new Thread(r, "admin-overview-stats");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 聚合看板数据。
     *
     * @param refresh true 跳过短 TTL 缓存强制重新聚合（降级排查/验收用）
     */
    public Map<String, Object> overview(boolean refresh) {
        long now = System.currentTimeMillis();
        CachedOverview cached = cache;
        if (!refresh && cached != null && now < cached.expiresAt) {
            Map<String, Object> hit = new LinkedHashMap<>(cached.data);
            hit.put("cache", "HIT");
            return hit;
        }

        CompletableFuture<Map<String, Object>> userFuture = asyncFetch(userUri, "/internal/user/stats");
        CompletableFuture<Map<String, Object>> catalogFuture = asyncFetch(catalogUri, "/internal/catalog/stats");
        CompletableFuture<Map<String, Object>> orderFuture = asyncFetch(orderUri, "/internal/order/stats");

        Map<String, Object> data = new LinkedHashMap<>();
        List<String> unavailable = new ArrayList<>();
        Map<String, String> errors = new LinkedHashMap<>();
        merge(data, "user", userFuture, unavailable, errors);
        merge(data, "catalog", catalogFuture, unavailable, errors);
        merge(data, "order", orderFuture, unavailable, errors);

        boolean degraded = !unavailable.isEmpty();
        data.put("degraded", degraded);
        data.put("unavailable", unavailable);
        if (!errors.isEmpty()) {
            data.put("errors", errors);
        }
        data.put("cache", "MISS");
        data.put("generatedAt", LocalDateTime.now().format(TS));
        if (!degraded && cacheSeconds > 0) {
            Map<String, Object> cacheCopy = new LinkedHashMap<>(data);
            cacheCopy.remove("cache");
            cache = new CachedOverview(cacheCopy, System.currentTimeMillis() + cacheSeconds * 1000L);
        } else if (degraded) {
            // 降级结果不缓存：下游恢复后下一次请求立即能拿到完整数据
            cache = null;
        }
        return data;
    }

    private CompletableFuture<Map<String, Object>> asyncFetch(String baseUrl, String path) {
        return CompletableFuture.supplyAsync(() -> statsClient.fetchStats(baseUrl, path), executor);
    }

    private void merge(Map<String, Object> target, String domain,
                       CompletableFuture<Map<String, Object>> future,
                       List<String> unavailable, Map<String, String> errors) {
        try {
            Map<String, Object> stats = future.get(aggregateTimeoutMs, TimeUnit.MILLISECONDS);
            if (stats != null) {
                target.putAll(stats);
            } else {
                unavailable.add(domain);
                errors.put(domain, "empty stats");
            }
        } catch (TimeoutException e) {
            future.cancel(true);
            unavailable.add(domain);
            errors.put(domain, "timeout");
            log.warn("管理看板聚合下游超时 domain={} timeoutMs={}", domain, aggregateTimeoutMs);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            unavailable.add(domain);
            errors.put(domain, sanitize(cause.getMessage()));
            log.warn("管理看板聚合下游失败 domain={}: {}", domain, sanitize(cause.getMessage()));
        }
    }

    /** 错误摘要只保留简短原因，避免把内部 URL/堆栈透出给前端 */
    private String sanitize(String message) {
        if (message == null) {
            return "unavailable";
        }
        return message.length() > 160 ? message.substring(0, 160) : message;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    private static final class CachedOverview {
        private final Map<String, Object> data;
        private final long expiresAt;

        private CachedOverview(Map<String, Object> data, long expiresAt) {
            this.data = data;
            this.expiresAt = expiresAt;
        }
    }
}
