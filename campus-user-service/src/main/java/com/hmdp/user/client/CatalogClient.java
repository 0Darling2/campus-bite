package com.hmdp.user.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.error.BusinessException;
import com.hmdp.common.error.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 调用 catalog-service 内部接口的轻量客户端（跨服务不跨库）。
 * <p>
 * 为什么需要它：用户表 tb_user 在 campus_user，而档口表 tb_shop 在 campus_catalog，
 * “绑定商家”要确认档口存在、“商家列表”想显示档口名，都必须通过服务间内部接口拿数据，
 * 不能直接 JOIN 别人的库。内部调用只带 X-Internal-Token，不冒充任何用户。
 * 设置了连接/读取超时，下游不可用时快速失败而不是拖死请求线程。
 */
@Slf4j
@Component
public class CatalogClient {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String catalogBaseUrl;
    private final String internalToken;

    public CatalogClient(@Value("${campus.catalog.uri:http://127.0.0.1:8082}") String catalogBaseUrl,
                         @Value("${campus.internal-token}") String internalToken) {
        this.catalogBaseUrl = catalogBaseUrl.endsWith("/")
                ? catalogBaseUrl.substring(0, catalogBaseUrl.length() - 1) : catalogBaseUrl;
        this.internalToken = internalToken;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(1500);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 查询档口是否存在。
     *
     * @throws BusinessException 下游不可达/响应异常时抛出 503（明确失败，不假装存在）
     */
    public boolean shopExists(Long shopId) {
        String url = catalogBaseUrl + "/internal/catalog/shops/" + shopId + "/exists";
        try {
            JsonNode root = getJson(url);
            return root != null && root.path("success").asBoolean(false)
                    && root.path("data").asBoolean(false);
        } catch (Exception e) {
            log.warn("调用 catalog 校验档口失败 shopId={}: {}", shopId, e.toString());
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "档口服务暂不可用，请稍后重试");
        }
    }

    /**
     * 批量查询档口名称（用于管理员商家列表展示）。下游不可用时降级返回空 Map，不影响主流程。
     */
    public Map<Long, String> shopNames(List<Long> shopIds) {
        if (shopIds == null || shopIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String ids = shopIds.stream().distinct().map(String::valueOf).collect(Collectors.joining(","));
        String url = catalogBaseUrl + "/internal/catalog/shops/names?ids=" + ids;
        try {
            JsonNode root = getJson(url);
            JsonNode data = root == null ? null : root.path("data");
            Map<Long, String> result = new HashMap<>();
            if (data != null && data.isObject()) {
                java.util.Iterator<Map.Entry<String, JsonNode>> it = data.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> entry = it.next();
                    try {
                        result.put(Long.valueOf(entry.getKey()), entry.getValue().asText());
                    } catch (NumberFormatException ignored) {
                        // 忽略非法 key
                    }
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("调用 catalog 查询档口名称失败，降级为空: {}", e.toString());
            return Collections.emptyMap();
        }
    }

    private JsonNode getJson(String url) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set(AuthHeaders.INTERNAL_TOKEN, internalToken);
        ResponseEntity<String> resp = restTemplate.exchange(
                url, HttpMethod.GET, new HttpEntity<Void>(headers), String.class);
        String body = resp.getBody();
        return body == null ? null : objectMapper.readTree(body);
    }
}
