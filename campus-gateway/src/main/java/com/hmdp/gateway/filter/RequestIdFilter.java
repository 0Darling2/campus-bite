package com.hmdp.gateway.filter;

import com.hmdp.common.auth.AuthHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 链路 RequestId：合法则透传，否则生成；写入下游请求头与响应头。
 */
@Component
public class RequestIdFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);
    public static final int ORDER = -300;
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(AuthHeaders.REQUEST_ID);
        String requestId = (incoming != null && VALID.matcher(incoming).matches())
                ? incoming : UUID.randomUUID().toString();
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> headers.set(AuthHeaders.REQUEST_ID, requestId))
                .build();
        ServerWebExchange mutated = exchange.mutate().request(request).build();
        mutated.getResponse().getHeaders().set(AuthHeaders.REQUEST_ID, requestId);
        // 访问日志带 requestId，便于与下游各服务 MDC 日志串联对账（doFinally 在响应提交/异常后都会执行）
        return chain.filter(mutated).doFinally(signal -> log.info("requestId={} {} {} status={}",
                requestId, exchange.getRequest().getMethod(), exchange.getRequest().getURI().getPath(),
                mutated.getResponse().getStatusCode()));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
