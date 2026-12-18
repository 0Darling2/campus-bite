package com.hmdp.seckill.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 全局唯一订单号生成器（D4 在 seckill-service 中复制一份，与 order-service 共用同一 Redis 序列 key icr:order:yyyy:MM:dd）。
 * <p>
 * 结构：高位是“当前秒 - 起始时间戳”，低位是 Redis INCR 当日自增序列：{@code (timestamp << 32) | sequence}。
 * 秒杀在发 MQ 之前就需要 orderId 作为整条链路的幂等键（tb_order / tb_seckill_deduction 主键），
 * 所以必须先由 Redis 生成，而不是交给数据库自增。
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
