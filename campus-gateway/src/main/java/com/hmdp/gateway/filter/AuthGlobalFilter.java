package com.hmdp.gateway.filter;

import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.web.RequestPaths;
import com.hmdp.gateway.support.AuthRules;
import com.hmdp.gateway.support.GatewayResponseWriter;
import com.hmdp.gateway.support.UserIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 网关统一认证 + 角色预检 + 身份头清洗/注入。
 * 关键安全点：
 * 1) 客户端传入的 X-User-* / X-Gateway-Token / X-Internal-Token / X-Request-Id 一律先清洗；
 * 2) 身份只来自 Redis login:token:{token}，绝不信任客户端自报身份头；
 * 3) 下游仍需 @RequireRole + X-Gateway-Token 校验（纵深防御）。
 */
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -200;
    private static final Logger log = LoggerFactory.getLogger(AuthGlobalFilter.class);
    private static final String LOGIN_USER_KEY = "login:token:";
    private static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    private final ReactiveStringRedisTemplate redisTemplate;
    private final String gatewayToken;

    public AuthGlobalFilter(ReactiveStringRedisTemplate redisTemplate,
                            @Value("${campus.gateway.token:campus-dev-gateway-token-change-me}") String gatewayToken) {
        this.redisTemplate = redisTemplate;
        this.gatewayToken = gatewayToken;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = RequestPaths.normalize(request.getURI().getRawPath());
        if (path == null) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.BAD_REQUEST, "非法请求路径");
        }
        HttpMethod method = request.getMethod();

        // 内部接口绝不从网关暴露
        if (AuthRules.isInternalPath(path)) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.NOT_FOUND, "接口不存在");
        }

        if (!AuthRules.requiresAuth(method, path)) {
            ServerWebExchange sanitized = sanitizeAndMutate(exchange, null);
            return chain.filter(sanitized);
        }

        String token = request.getHeaders().getFirst(AuthHeaders.AUTHORIZATION);
        if (token == null || token.trim().isEmpty()) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.UNAUTHORIZED, "未登录或登录已过期");
        }
        String key = LOGIN_USER_KEY + token.trim();

        return redisTemplate.opsForHash().entries(key)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .map(LookupResult::ok)
                .onErrorResume(e -> {
                    log.error("网关读取 Redis 登录态失败 key={}", key, e);
                    return Mono.just(LookupResult.error());
                })
                .flatMap(lookup -> {
                    if (lookup.error) {
                        return GatewayResponseWriter.writeError(exchange, HttpStatus.SERVICE_UNAVAILABLE,
                                "服务暂时不可用，请稍后重试");
                    }
                    if (lookup.entries == null || lookup.entries.isEmpty()) {
                        return GatewayResponseWriter.writeError(exchange, HttpStatus.UNAUTHORIZED,
                                "未登录或登录已过期");
                    }
                    UserIdentity identity = toIdentity(lookup.entries);
                    if (identity.getId() == null) {
                        return GatewayResponseWriter.writeError(exchange, HttpStatus.UNAUTHORIZED,
                                "未登录或登录已过期");
                    }
                    Integer rejected = AuthRules.precheckRole(method, path, identity);
                    if (rejected != null) {
                        return GatewayResponseWriter.writeError(exchange, HttpStatus.valueOf(rejected),
                                "当前账号无权访问该接口");
                    }
                    ServerWebExchange mutated = sanitizeAndMutate(exchange, identity);
                    // 滑动续期：续期失败不影响本次已认证请求（Redis 读取已成功）
                    return redisTemplate.expire(key, TOKEN_TTL)
                            .onErrorResume(e -> {
                                log.warn("网关续期 token 失败 key={}", key, e);
                                return Mono.just(false);
                            })
                            .then(chain.filter(mutated));
                });
    }

    /**
     * 清洗客户端可伪造的内部头，再按真实身份注入。
     */
    private ServerWebExchange sanitizeAndMutate(ServerWebExchange exchange, UserIdentity identity) {
        ServerHttpRequest request = exchange.getRequest();
        String requestId = request.getHeaders().getFirst(AuthHeaders.REQUEST_ID);
        HttpHeaders cleaned = new HttpHeaders();
        request.getHeaders().forEach((name, values) -> {
            if (!AuthHeaders.isInternalHeader(name)) {
                cleaned.put(name, values);
            }
        });
        if (requestId != null && !requestId.isEmpty()) {
            cleaned.set(AuthHeaders.REQUEST_ID, requestId);
        }
        if (identity != null) {
            cleaned.set(AuthHeaders.USER_ID, String.valueOf(identity.getId()));
            cleaned.set(AuthHeaders.USER_ROLE, String.valueOf(identity.roleOrStudent()));
            if (identity.getShopId() != null) {
                cleaned.set(AuthHeaders.USER_SHOP_ID, String.valueOf(identity.getShopId()));
            } else {
                cleaned.remove(AuthHeaders.USER_SHOP_ID);
            }
            if (identity.getNickName() != null) {
                // HTTP 头只能安全传输 ASCII，中文昵称需编码，由下游 GatewayIdentityInterceptor 还原
                cleaned.set(AuthHeaders.USER_NAME, AuthHeaders.encodeHeaderValue(identity.getNickName()));
            }
            if (identity.getIcon() != null) {
                cleaned.set(AuthHeaders.USER_ICON, AuthHeaders.encodeHeaderValue(identity.getIcon()));
            }
        }
        // 无论是否登录，都注入网关共享密钥：下游服务据此确认“请求确实来自网关”，
        // 直接访问服务端口（没有或伪造该头）一律 401。
        cleaned.set(AuthHeaders.GATEWAY_TOKEN, gatewayToken);
        ServerHttpRequest mutated = request.mutate()
                .headers(headers -> {
                    headers.clear();
                    headers.putAll(cleaned);
                })
                .build();
        return exchange.mutate().request(mutated).build();
    }

    private UserIdentity toIdentity(Map<Object, Object> entries) {
        Long id = parseLong(str(entries, "id"));
        Integer role = parseInt(str(entries, "role"));
        Long shopId = parseLong(str(entries, "shopId"));
        return new UserIdentity(id, role, shopId, str(entries, "nickName"), str(entries, "icon"));
    }

    private String str(Map<Object, Object> map, String field) {
        Object direct = map.get(field);
        if (direct != null) {
            return String.valueOf(direct);
        }
        // 兼容 Hash key 以 byte[] 或非字符串形式返回的情况
        for (Map.Entry<Object, Object> e : map.entrySet()) {
            if (e.getKey() != null && field.equals(String.valueOf(e.getKey()))) {
                return e.getValue() == null ? null : String.valueOf(e.getValue());
            }
        }
        return null;
    }

    private Long parseLong(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseInt(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private static final class LookupResult {
        private final Map<Object, Object> entries;
        private final boolean error;

        private LookupResult(Map<Object, Object> entries, boolean error) {
            this.entries = entries;
            this.error = error;
        }

        static LookupResult ok(Map<Object, Object> entries) {
            return new LookupResult(entries, false);
        }

        static LookupResult error() {
            return new LookupResult(null, true);
        }
    }
}
