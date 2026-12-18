package com.hmdp.seckill.service;

import com.hmdp.seckill.client.OrderStatusClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 秒杀“投递结果未知”的待对账任务。
 * <p>
 * 背景：Publisher Confirm 等待超时（或等待线程被中断）时，消息可能已经进入 RabbitMQ，也可能没有；
 * 此时若立即回补 Redis 库存/移除一人一单占位，消息稍后被消费会照常落单，造成超卖或重复抢。
 * 因此超时只登记 seckill:pending:{orderId} 并保留预扣，由本任务在宽限期后按 orderId 查询 order-service：
 * <ul>
 *   <li>订单已落库：说明消息已送达，删除待对账记录（保留预扣结果）；</li>
 *   <li>订单确认不存在：调用 SeckillService.compensateSeckill 原子回补库存并移除占位，成功后再删除记录；</li>
 *   <li>order-service 不可用/响应异常：本轮跳过，下轮重试（待对账记录 TTL 到期前一直重试）。</li>
 * </ul>
 * 查询与补偿对同一 orderId 是幂等的：补偿 Lua 带 seckill:compensated:{orderId} 标记；订单落库以 orderId 为主键幂等。
 */
@Slf4j
@Component
public class SeckillPendingReconciler {

    private final StringRedisTemplate stringRedisTemplate;
    private final OrderStatusClient orderStatusClient;
    private final SeckillService seckillService;

    /** 登记后至少等待这么久才允许回补（秒），给 MQ 消费与订单落库留出宽限期 */
    @Value("${campus.seckill.pending-grace-seconds:60}")
    private long pendingGraceSeconds = 60L;

    public SeckillPendingReconciler(StringRedisTemplate stringRedisTemplate,
                                    OrderStatusClient orderStatusClient,
                                    SeckillService seckillService) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.orderStatusClient = orderStatusClient;
        this.seckillService = seckillService;
    }

    /** 定时扫描全部待对账记录（默认每 5 秒一次，可通过 campus.seckill.reconcile-scan-ms 调整）。 */
    @Scheduled(fixedDelayString = "${campus.seckill.reconcile-scan-ms:5000}")
    public void reconcile() {
        List<String> keys = new ArrayList<>();
        try {
            // 用 SCAN 游标分批遍历（不用 KEYS，避免阻塞 Redis）；Spring Data Redis 2.3 的
            // RedisTemplate 没有 scan(ScanOptions) 方法，直接通过 RedisCallback 拿到底层连接执行。
            stringRedisTemplate.execute((RedisCallback<Void>) connection -> {
                ScanOptions options = ScanOptions.scanOptions()
                        .match(SeckillService.PENDING_KEY_PREFIX + "*")
                        .count(200)
                        .build();
                Cursor<byte[]> cursor = connection.scan(options);
                try {
                    while (cursor.hasNext()) {
                        keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
                    }
                } finally {
                    cursor.close();
                }
                return null;
            });
        } catch (Exception e) {
            log.warn("扫描秒杀待对账记录失败: {}", e.toString());
            return;
        }
        for (String key : keys) {
            try {
                reconcileOne(key);
            } catch (Exception e) {
                // 单条失败不影响其余记录，下轮继续
                log.warn("秒杀待对账记录处理异常 key={}: {}", key, e.toString());
            }
        }
    }

    /**
     * 处理单条待对账记录。value 格式：voucherId:userId:createdAtMillis。
     */
    void reconcileOne(String key) {
        if (key == null || !key.startsWith(SeckillService.PENDING_KEY_PREFIX)) {
            return;
        }
        long orderId;
        try {
            orderId = Long.parseLong(key.substring(SeckillService.PENDING_KEY_PREFIX.length()));
        } catch (NumberFormatException e) {
            log.warn("忽略非法秒杀待对账 key={}", key);
            return;
        }
        String value = stringRedisTemplate.opsForValue().get(key);
        if (value == null) {
            return;
        }
        String[] parts = value.split(":");
        if (parts.length != 3) {
            log.warn("秒杀待对账记录格式非法 key={} value={}", key, value);
            return;
        }
        long voucherId;
        long userId;
        long createdAt;
        try {
            voucherId = Long.parseLong(parts[0]);
            userId = Long.parseLong(parts[1]);
            createdAt = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            log.warn("秒杀待对账记录数值非法 key={} value={}", key, value);
            return;
        }
        long elapsedMs = System.currentTimeMillis() - createdAt;
        if (elapsedMs < pendingGraceSeconds * 1000L) {
            // 宽限期内：消息可能还在队列里等待消费，暂不判定
            return;
        }
        Boolean exists = orderStatusClient.orderExists(orderId);
        if (exists == null) {
            log.warn("秒杀待对账无法确认订单状态，下轮重试 orderId={}", orderId);
            return;
        }
        if (Boolean.TRUE.equals(exists)) {
            stringRedisTemplate.delete(key);
            log.warn("秒杀待对账确认订单已落库，清理待对账记录 orderId={} voucherId={} userId={}",
                    orderId, voucherId, userId);
            return;
        }
        if (seckillService.compensateSeckill(voucherId, userId, orderId)) {
            stringRedisTemplate.delete(key);
            log.warn("秒杀待对账确认订单不存在，已回补 Redis 预扣 orderId={} voucherId={} userId={}",
                    orderId, voucherId, userId);
        } else {
            log.error("秒杀待对账补偿失败，下轮重试 orderId={} voucherId={} userId={}",
                    orderId, voucherId, userId);
        }
    }
}
