package com.hmdp.gateway.filter;

import com.hmdp.common.web.RequestPaths;
import com.hmdp.gateway.support.AuthRules;
import com.hmdp.gateway.support.GatewayResponseWriter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.URI;

/**
 * 网关最外层边缘处理：
 * 1) /internal/** 一律拒绝（内部接口绝不经网关外泄）；
 * 2) 根路径与 /portal/ 重定向到 /portal/index.html（Portal 同源入口）；
 * 3) 新前端（Vue Router history 模式）部署在 /portal/ 下，刷新 /portal/student/stalls
 *    这类无扩展名的前端路由时，内部转发到 /portal/index.html，由前端路由接管；
 *    带扩展名的静态资源（js/css/png 等）保持原路径交给静态资源处理器。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class EdgeWebFilter implements WebFilter {

    private static final String PORTAL_ENTRY = "/portal/index.html";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        // 最外层先做路径规范化：含矩阵参数/编码分隔符/点段的路径直接 400，
        // 保证后续按路径的判定（内部接口拦截、角色预检、限流）看到同一个规范路径。
        String path = RequestPaths.normalize(request.getURI().getRawPath());
        if (path == null) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.BAD_REQUEST, "非法请求路径");
        }
        if (AuthRules.isInternalPath(path)) {
            return GatewayResponseWriter.writeError(exchange, HttpStatus.NOT_FOUND, "接口不存在");
        }
        if ("GET".equalsIgnoreCase(request.getMethodValue())) {
            if ("/".equals(path) || "/portal".equals(path) || "/portal/".equals(path)) {
                ServerHttpResponse response = exchange.getResponse();
                response.setStatusCode(HttpStatus.FOUND);
                response.getHeaders().setLocation(URI.create(PORTAL_ENTRY));
                return response.setComplete();
            }
            if (isPortalSpaRoute(path)) {
                ServerHttpRequest forwarded = request.mutate().path(PORTAL_ENTRY).build();
                return chain.filter(exchange.mutate().request(forwarded).build());
            }
        }
        return chain.filter(exchange);
    }

    /**
     * 判断是否为 /portal/ 下的前端 history 路由（如 /portal/login、/portal/student/stalls）。
     * 排除 /portal/index.html 与带扩展名的静态资源，以及 /portal 根路径本身。
     */
    private boolean isPortalSpaRoute(String path) {
        if (path == null || !path.startsWith("/portal/") || PORTAL_ENTRY.equals(path)) {
            return false;
        }
        String lastSegment = path.substring(path.lastIndexOf('/') + 1);
        return !lastSegment.contains(".");
    }
}
