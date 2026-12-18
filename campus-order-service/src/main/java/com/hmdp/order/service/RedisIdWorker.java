package com.hmdp.order.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 全局唯一订单号生成器（来自项目既有 RedisIdWorker 实现，迁移到 order-service）。
 * <p>
 * 结构：高位是“当前秒 - 起始时间戳”，低位是 Redis INCR 生成的当日自增序列，
 * 用位运算拼接成 64 位 long：{@code (timestamp << 32) | sequence}。
 * 为什么不用数据库自增：订单号在写库前就要确定（catalog 预占需要 orderId 做幂等键），
 * 且 Redis INCR 天然跨实例唯一、递增趋势对索引友好。
 */
@Component
public class RedisIdWorker {

    /** 起始时间戳：2022-01-01 00:00:00 UTC */
    private static final long BEGIN_TIMESTAMP = 1640995200L;
    /** 序列号占低 32 位 */
    private static final int COUNT_BITS = 32;

    private final StringRedisTemplate stringRedisTemplate;

    public RedisIdWorker(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * @param keyPrefix 业务前缀，订单用 "order"；Redis key 为 icr:order:yyyy:MM:dd
     */
    public long nextId(String keyPrefix) {
        LocalDateTime now = LocalDateTime.now();
        long nowSecond = now.toEpochSecond(ZoneOffset.UTC);
        long timestamp = nowSecond - BEGIN_TIMESTAMP;
        String date = now.format(DateTimeFormatter.ofPattern("yyyy:MM:dd"));
        Long count = stringRedisTemplate.opsForValue().increment("icr:" + keyPrefix + ":" + date);
        if (count == null) {
            throw new IllegalStateException("Redis INCR 返回为空，无法生成订单号");
        }
        return (timestamp << COUNT_BITS) | count;
    }
}
