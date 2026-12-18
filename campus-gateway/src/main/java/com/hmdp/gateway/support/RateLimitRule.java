package com.hmdp.gateway.support;

import org.springframework.http.HttpMethod;

/**
 * 网关粗粒度限流规则：按 path/method 选择场景、维度 key 与配额。
 */
public final class RateLimitRule {

    public final String scene;
    public final String key;
    public final long windowMillis;
    public final int limit;

    public RateLimitRule(String scene, String key, long windowMillis, int limit) {
        this.scene = scene;
        this.key = key;
        this.windowMillis = windowMillis;
        this.limit = limit;
    }

    /**
     * @param method HTTP 方法
     * @param path 路径
     * @param phone 验证码场景的手机号（无则 unknown）
     * @param userId 已认证用户 ID（匿名/未注入时为 null）
     * @param ip 客户端 IP
     * @param config 配额配置
     * @return 命中的规则；未命中返回 null
     */
    public static RateLimitRule match(HttpMethod method, String path, String phone, String userId, String ip,
                                      QuotaConfig config) {
        if (method == null || path == null || config == null || !config.enabled) {
            return null;
        }
        if (method.equals(HttpMethod.POST) && path.equals("/user/code")) {
            String p = (phone == null || phone.trim().isEmpty()) ? "unknown" : phone.trim();
            return new RateLimitRule("code", "rate:gw:code:" + ip + ":" + p,
                    config.codeWindowSeconds * 1000L, config.codeLimit);
        }
        if (method.equals(HttpMethod.POST) && path.equals("/user/login")) {
            return new RateLimitRule("login", "rate:gw:login:" + ip,
                    config.loginWindowSeconds * 1000L, config.loginLimit);
        }
        if (method.equals(HttpMethod.POST) && AuthRules.matchesPrefix(path, "/voucher-order/seckill")) {
            String dimension = (userId != null && !userId.trim().isEmpty()) ? userId : ip;
            return new RateLimitRule("seckill", "rate:gw:seckill:" + dimension,
                    config.seckillWindowSeconds * 1000L, config.seckillLimit);
        }
        if (method.equals(HttpMethod.POST) && AuthRules.isOrderPath(path)) {
            String dimension = (userId != null && !userId.trim().isEmpty()) ? userId : ip;
            return new RateLimitRule("order.create", "rate:gw:order:" + dimension,
                    config.orderWindowSeconds * 1000L, config.orderLimit);
        }
        return null;
    }

    public static final class QuotaConfig {
        public boolean enabled = true;
        public int codeLimit = 5;
        public long codeWindowSeconds = 60;
        public int loginLimit = 10;
        public long loginWindowSeconds = 60;
        public int seckillLimit = 5;
        public long seckillWindowSeconds = 1;
        public int orderLimit = 20;
        public long orderWindowSeconds = 60;
    }
}
