package com.hmdp.seckill.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmdp.seckill.dto.SeckillVoucherMeta;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 调用 catalog-service 内部接口读取秒杀活动元数据（seckill-service 不连库，数据属主是 catalog）。
 * 连接超时 500ms / 读取超时 1500ms；请求头携带 X-Internal-Token。
 */
@Slf4j
@Component
public class SeckillMetaClient {

    private final RestTemplate restTemplate;
    private final String catalogBaseUrl;
    private final String internalToken;

    public SeckillMetaClient(@Value("${campus.catalog.uri:http://127.0.0.1:8082}") String catalogBaseUrl,
                             @Value("${campus.internal-token}") String internalToken) {
        this.catalogBaseUrl = catalogBaseUrl.endsWith("/")
                ? catalogBaseUrl.substring(0, catalogBaseUrl.length() - 1) : catalogBaseUrl;
        this.internalToken = internalToken;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(1500);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 查单个活动元数据：catalog 返回 success=false（活动不存在）时返回 null；
     * 网络错误/非 200/响应异常抛出 CatalogUnavailableException 由上层转成“服务暂时不可用”。
     */
    public SeckillVoucherMeta getVoucher(Long voucherId) {
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/seckill-vouchers/" + voucherId,
                    HttpMethod.GET, new HttpEntity<>(jsonHeaders()), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null) {
                throw new CatalogUnavailableException("catalog 秒杀元数据响应为空");
            }
            if (!root.path("success").asBoolean(false)) {
                return null;
            }
            return parseMeta(root.path("data"));
        } catch (CatalogUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn("查询 catalog 秒杀元数据失败 voucherId={}: {}", voucherId, e.toString());
            throw new CatalogUnavailableException("查询秒杀元数据失败: " + e.getMessage(), e);
        }
    }

    /** 列出全部秒杀活动元数据（服务启动预热 Redis 库存用）。 */
    public List<SeckillVoucherMeta> listVouchers() {
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/seckill-vouchers",
                    HttpMethod.GET, new HttpEntity<>(jsonHeaders()), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null || !root.path("success").asBoolean(false)) {
                throw new CatalogUnavailableException("查询秒杀活动列表失败");
            }
            List<SeckillVoucherMeta> list = new ArrayList<>();
            JsonNode data = root.path("data");
            if (data != null && data.isArray()) {
                for (JsonNode n : data) {
                    SeckillVoucherMeta meta = parseMeta(n);
                    if (meta != null) {
                        list.add(meta);
                    }
                }
            }
            return list;
        } catch (CatalogUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn("查询 catalog 秒杀活动列表失败: {}", e.toString());
            throw new CatalogUnavailableException("查询秒杀活动列表失败: " + e.getMessage(), e);
        }
    }

    private SeckillVoucherMeta parseMeta(JsonNode data) {
        if (data == null || data.isNull() || data.isMissingNode()) {
            return null;
        }
        SeckillVoucherMeta meta = new SeckillVoucherMeta();
        meta.setVoucherId(data.path("voucherId").asLong());
        meta.setShopId(data.path("shopId").asLong());
        meta.setTitle(data.path("title").asText(null));
        meta.setPrice(data.hasNonNull("price") ? data.path("price").asLong() : null);
        meta.setActualValue(data.hasNonNull("actualValue") ? data.path("actualValue").asLong() : null);
        meta.setStatus(data.hasNonNull("status") ? data.path("status").asInt() : null);
        meta.setStock(data.hasNonNull("stock") ? data.path("stock").asInt() : null);
        meta.setBeginTime(parseTime(data.path("beginTime").asText(null)));
        meta.setEndTime(parseTime(data.path("endTime").asText(null)));
        return meta;
    }

    private LocalDateTime parseTime(String text) {
        if (text == null || text.trim().isEmpty() || "null".equals(text)) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim());
        } catch (Exception e) {
            log.warn("无法解析时间字段: {}", text);
            return null;
        }
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        // 内部接口只认 X-Internal-Token，不认用户 token
        headers.set("X-Internal-Token", internalToken);
        return headers;
    }

    /** catalog 不可达/响应异常。 */
    public static class CatalogUnavailableException extends RuntimeException {
        public CatalogUnavailableException(String message) {
            super(message);
        }

        public CatalogUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
