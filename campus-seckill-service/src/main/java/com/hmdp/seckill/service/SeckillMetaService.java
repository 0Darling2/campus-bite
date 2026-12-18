package com.hmdp.seckill.service;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdp.seckill.client.SeckillMetaClient;
import com.hmdp.seckill.dto.SeckillVoucherMeta;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * 秒杀活动元数据服务：Redis 短 TTL 缓存（seckill:meta:{voucherId}）+ 回源 catalog 内部接口。
 * <p>
 * 作用（§3.6.3 第 1 步）：校验时间窗、取 shopId/title/price 作为消息快照；
 * 缓存 45 秒（可配置）避免每次秒杀都 HTTP 调 catalog，同时改时间窗/价格最多延迟一个 TTL 生效。
 * 查不到（catalog 返回失败）不缓存，直接返回 null 由上层提示“优惠券不存在”。
 */
@Slf4j
@Service
public class SeckillMetaService {

    public static final String META_KEY_PREFIX = "seckill:meta:";

    private final StringRedisTemplate stringRedisTemplate;
    private final SeckillMetaClient metaClient;
    private final ObjectMapper objectMapper;

    @Value("${campus.seckill.meta-cache-seconds:45}")
    private long metaCacheSeconds;

    public SeckillMetaService(StringRedisTemplate stringRedisTemplate, SeckillMetaClient metaClient,
                              ObjectMapper objectMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.metaClient = metaClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 获取活动元数据（先读 Redis 短缓存，未命中再调 catalog）。
     *
     * @return 元数据；活动不存在返回 null
     * @throws SeckillMetaClient.CatalogUnavailableException catalog 不可达
     */
    public SeckillVoucherMeta getMeta(Long voucherId) {
        String key = META_KEY_PREFIX + voucherId;
        try {
            String cached = stringRedisTemplate.opsForValue().get(key);
            if (StrUtil.isNotBlank(cached)) {
                try {
                    SeckillVoucherMeta meta = objectMapper.readValue(cached, SeckillVoucherMeta.class);
                    if (meta != null) {
                        return meta;
                    }
                } catch (Exception parseError) {
                    // 缓存内容损坏时删掉并回源 DB 元数据
                    log.warn("秒杀元数据缓存解析失败，回源 catalog voucherId={}", voucherId);
                    stringRedisTemplate.delete(key);
                }
            }
        } catch (Exception redisError) {
            // Redis 读取缓存异常不阻断主流程：继续回源 catalog
            log.warn("读取秒杀元数据缓存异常 voucherId={}: {}", voucherId, redisError.toString());
        }

        SeckillVoucherMeta meta = metaClient.getVoucher(voucherId);
        if (meta != null) {
            try {
                String json = objectMapper.writeValueAsString(meta);
                stringRedisTemplate.opsForValue().set(key, json, metaCacheSeconds, TimeUnit.SECONDS);
            } catch (Exception cacheError) {
                log.warn("写入秒杀元数据缓存失败 voucherId={}: {}", voucherId, cacheError.toString());
            }
        }
        return meta;
    }
}
