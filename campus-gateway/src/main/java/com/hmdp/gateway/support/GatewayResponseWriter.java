package com.hmdp.gateway.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 网关直接拒绝请求时返回与后端一致的 Result JSON 包络。
 */
public final class GatewayResponseWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private GatewayResponseWriter() {
    }

    public static Mono<Void> writeError(ServerWebExchange exchange, HttpStatus status, String errorMsg) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("errorMsg", errorMsg);
        body.put("data", null);
        body.put("total", null);
        byte[] bytes;
        try {
            bytes = MAPPER.writeValueAsBytes(body);
        } catch (Exception e) {
            bytes = ("{\"success\":false,\"errorMsg\":\"请求失败\",\"data\":null,\"total\":null}")
                    .getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
