package com.hmdp.gateway.filter;

import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.web.RequestPaths;
import com.hmdp.gateway.config.RateLimitProperties;
import com.hmdp.gateway.support.GatewayResponseWriter;
import com.hmdp.gateway.support.RateLimitRule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

/**
 * 网关粗粒度限流：Redis + Lua 滑动窗口（单脚本原子）。
 * 必须在 AuthGlobalFilter 之后执行，便于秒杀/下单按已认证 userId 维度限流。
 */
@Component
public class RateLimitGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -100;
    private static final Logger log = LoggerFactory.getLogger(RateLimitGlobalFilter.class);

    private static final String LUA = ""
            + "local key = KEYS[1]\n"
            + "local now = tonumber(ARGV[1])\n"
            + "local window = tonumber(ARGV[2])\n"
            + "local limit = tonumber(ARGV[3])\n"
            + "redis.call('ZREMRANGEBYSCORE', key, 0, now - window)\n"
            + "if redis.call('ZCARD', key) >= limit then\n"
            + "  return 0\n"
            + "end\n"
            + "redis.call('ZADD', key, now, ARGV[4])\n"
            + "redis.call('PEXPIRE', key, window)\n"
            + "return 1\n";

    private static final DefaultRedisScript<Long> SCRIPT =
            new DefaultRedisScript<>(LUA, Long.class);

    private final ReactiveStringRedisTemplate redisTemplate;
    private final RateLimitProperties properties;

    public RateLimitGlobalFilter(ReactiveStringRedisTemplate redisTemplate, RateLimitProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = RequestPaths.normalize(request.getURI().getRawPath());
        if (path == null) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.BAD_REQUEST, "非法请求路径");
        }
        String phone = request.getQueryParams().getFirst("phone");
        String userId = request.getHeaders().getFirst(AuthHeaders.USER_ID);
        String ip = clientIp(request);

        RateLimitRule rule = RateLimitRule.match(request.getMethod(), path, phone, userId, ip,
                properties.toQuotaConfig());
        if (rule == null) {
            return chain.filter(exchange);
        }

        long now = System.currentTimeMillis();
        String member = now + ":" + UUID.randomUUID();
        return redisTemplate.execute(SCRIPT, Collections.singletonList(rule.key),
                        Arrays.asList(String.valueOf(now), String.valueOf(rule.windowMillis),
                                String.valueOf(rule.limit), member))
                .next()
                .map(RateOutcome::of)
                .onErrorResume(e -> {
                    log.error("网关限流 Redis 执行失败 key={}", rule.key, e);
                    return Mono.just(RateOutcome.error());
                })
                .flatMap(outcome -> {
                    if (outcome.error) {
                        return GatewayResponseWriter.writeError(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                                "服务暂时不可用，请稍后重试");
                    }
                    if (outcome.allowed) {
                        return chain.filter(exchange);
                    }
                    long retryAfter = Math.max(1L, (rule.windowMillis + 999L) / 1000L);
                    exchange.getResponse().getHeaders().set("Retry-After", String.valueOf(retryAfter));
                    return GatewayResponseWriter.writeError(exchange, HttpStatus.TOO_MANY_REQUESTS,
                            "操作过于频繁，请稍后再试");
                });
    }

    private String clientIp(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        return remote.getAddress().getHostAddress();
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private static final class RateOutcome {
        private final boolean allowed;
        private final boolean error;

        private RateOutcome(boolean allowed, boolean error) {
            this.allowed = allowed;
            this.error = error;
        }

        static RateOutcome of(Long result) {
            return new RateOutcome(result != null && result == 1L, false);
        }

        static RateOutcome error() {
            return new RateOutcome(false, true);
        }
    }
}
