package com.hmdp.seckill.client;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * 调用 order-service 内部接口确认秒杀订单是否已落库（供“投递结果未知”的待对账任务使用）。
 * 连接超时 500ms / 读取超时 1500ms；请求头携带 X-Internal-Token；不暴露给网关。
 */
@Slf4j
@Component
public class OrderStatusClient {

    private final RestTemplate restTemplate;
    private final String orderBaseUrl;
    private final String internalToken;

    public OrderStatusClient(@Value("${campus.order.uri:http://127.0.0.1:8083}") String orderBaseUrl,
                             @Value("${campus.internal-token}") String internalToken) {
        this.orderBaseUrl = orderBaseUrl.endsWith("/")
                ? orderBaseUrl.substring(0, orderBaseUrl.length() - 1) : orderBaseUrl;
        this.internalToken = internalToken;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(1500);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 查询订单是否已存在。
     *
     * @return TRUE 已落库；FALSE 确认不存在；null order-service 不可用/响应异常（本次无法判定，下轮重试）
     */
    public Boolean orderExists(Long orderId) {
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    orderBaseUrl + "/internal/order/" + orderId + "/exists",
                    HttpMethod.GET, new HttpEntity<>(headers()), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null || !root.path("success").asBoolean(false)) {
                log.warn("查询订单是否存在返回失败 orderId={} body={}", orderId, root);
                return null;
            }
            JsonNode data = root.path("data");
            if (data.isBoolean()) {
                return data.asBoolean();
            }
            log.warn("查询订单是否存在响应格式异常 orderId={} data={}", orderId, data);
            return null;
        } catch (Exception e) {
            log.warn("查询订单是否存在失败 orderId={}: {}", orderId, e.toString());
            return null;
        }
    }

    private HttpHeaders headers() {
        HttpHeaders headers = new HttpHeaders();
        // 内部接口只认 X-Internal-Token，不认用户 token
        headers.set("X-Internal-Token", internalToken);
        return headers;
    }
}
