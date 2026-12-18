package com.hmdp.user.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 同步“活跃登录态”里的角色/档口快照。
 * <p>
 * 背景：网关鉴权时只读 Redis 的 {@code login:token:{token}} Hash（里面是登录那一刻的 role/shopId 快照），
 * 不会每次请求都查数据库。所以管理员绑定/解绑商家后，如果不同步这些 Hash：
 * <ul>
 *   <li>绑定后：刚登录的学生 token 仍然认为自己是 role=0，要重新登录才能进商家后台；</li>
 *   <li>解绑后：离线的商家 token 在 TTL 到期前仍带着 role=1/shopId，存在越权窗口（安全问题）。</li>
 * </ul>
 * 这里用 Redis SCAN 遍历登录态 key（绝不用 KEYS 阻塞 Redis），找到 id 匹配的 Hash 并就地更新 role/shopId。
 * 键数量很小（单机/演示场景）；大规模时可改为维护 user -> tokens 的索引集合。
 */
@Slf4j
@Service
public class TokenSessionService {

    private static final String LOGIN_USER_KEY = "login:token:";

    private final StringRedisTemplate stringRedisTemplate;

    public TokenSessionService(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * 把某用户所有活跃登录态的 role/shopId 更新为最新值（解绑时 shopId 传 null 会删除该字段）。
     * Redis 异常只记录 WARN，不影响主业务（绑定关系已写入数据库，用户重新登录也会拿到最新角色）。
     */
    public void syncIdentity(Long userId, Integer role, Long shopId) {
        if (userId == null || role == null) {
            return;
        }
        try {
            // spring-data-redis 2.3 的 RedisTemplate 没有直接暴露 scan，需要用 RedisCallback 拿到底层连接；
            // Cursor 实现了 Closeable，try-with-resources 结束后会释放游标（但不会关闭共享连接）。
            List<String> tokenKeys = stringRedisTemplate.execute((RedisCallback<List<String>>) connection -> {
                List<String> keys = new ArrayList<>();
                try (Cursor<byte[]> cursor = connection.scan(
                        ScanOptions.scanOptions().match(LOGIN_USER_KEY + "*").count(200).build())) {
                    while (cursor.hasNext()) {
                        keys.add(new String(cursor.next(), StandardCharsets.UTF_8));
                    }
                }
                return keys;
            });
            int updated = 0;
            if (tokenKeys != null) {
                for (String key : tokenKeys) {
                    // 先读 id 字段判断归属，避免对所有 token 做写操作
                    Object idVal = stringRedisTemplate.opsForHash().get(key, "id");
                    if (idVal == null || !userId.toString().equals(String.valueOf(idVal))) {
                        continue;
                    }
                    // HSET 只改指定字段，不会重置 token 的过期时间（TTL 保持不变）
                    stringRedisTemplate.opsForHash().put(key, "role", role.toString());
                    if (shopId != null) {
                        stringRedisTemplate.opsForHash().put(key, "shopId", shopId.toString());
                    } else {
                        // 解绑后把 shopId 字段删掉（网关 parseLong 对缺失字段返回 null）
                        stringRedisTemplate.opsForHash().delete(key, "shopId");
                    }
                    updated++;
                }
            }
            log.info("同步用户登录态 role/shopId: userId={} role={} shopId={} 更新token数={}",
                    userId, role, shopId, updated);
        } catch (Exception e) {
            log.warn("同步登录态失败（不影响绑定结果，下次登录生效）: userId={} err={}", userId, e.getMessage());
        }
    }
}
