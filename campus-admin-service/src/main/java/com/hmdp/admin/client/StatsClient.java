package com.hmdp.admin.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * admin-service 调各数据属主服务的内部统计接口（/internal/{domain}/stats）。
 * <p>
 * 边界：BFF 不连接任何业务数据库、不跨库 JOIN，跨域聚合只能通过服务间内部接口；
 * 每个请求都带 X-Internal-Token（服务间共享密钥），并设置严格连接/读取超时，
 * 单个下游慢/宕机只影响自己那块统计，不会拖垮整个看板（超时降级在 OverviewService 处理）。
 */
@Component
public class StatsClient {

    private final RestTemplate restTemplate;
    private final String internalToken;
    private final ObjectMapper objectMapper;

    public StatsClient(@Value("${campus.internal-token}") String internalToken,
                       @Value("${campus.admin.stats-connect-timeout-ms:400}") int connectTimeoutMs,
                       @Value("${campus.admin.stats-read-timeout-ms:1200}") int readTimeoutMs,
                       ObjectMapper objectMapper) {
        this.internalToken = internalToken;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 拉取某个服务的统计结果。
     *
     * @throws StatsUnavailableException 网络错误/超时/非 Result 成功响应，由上层标记该域不可用并降级
     */
    public Map<String, Object> fetchStats(String baseUrl, String path) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Internal-Token", internalToken);
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    trimTrailingSlash(baseUrl) + path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null || !root.path("success").asBoolean(false)) {
                throw new StatsUnavailableException("downstream returned non-success");
            }
            JsonNode data = root.path("data");
            if (data == null || !data.isObject()) {
                throw new StatsUnavailableException("downstream returned empty stats");
            }
            Map<String, Object> map = objectMapper.convertValue(data, LinkedHashMap.class);
            if (map == null) {
                throw new StatsUnavailableException("downstream stats parse failed");
            }
            return map;
        } catch (StatsUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new StatsUnavailableException(e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    private String trimTrailingSlash(String s) {
        if (s == null) {
            return "";
        }
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /** 下游统计接口不可用（连接失败/超时/响应非 Result 成功）；上层据此做部分降级。 */
    public static class StatsUnavailableException extends RuntimeException {
        public StatsUnavailableException(String message) {
            super(message);
        }

        public StatsUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
