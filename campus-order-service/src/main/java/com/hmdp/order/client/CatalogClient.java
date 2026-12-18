package com.hmdp.order.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmdp.order.dto.CreateOrderRequest;
import com.hmdp.order.dto.StockItemSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * order-service 调用 catalog-service 内部接口的客户端（D3 Saga 的跨服务调用）。
 * <p>
 * 为什么用 RestTemplate 而不是直接查库：数据所有权原则——tb_dish/tb_stock_reservation 只能由 catalog-service 读写。
 * 调用约定（§3.6.2）：
 * <ul>
 *   <li>连接超时 500ms / 读取超时 1500ms：避免 catalog 慢把 order-service 线程池拖垮；</li>
 *   <li>携带共享密钥 X-Internal-Token，catalog 的 InternalTokenInterceptor 会校验；</li>
 *   <li>stock/reserve 以 orderId 为幂等键：超时后重试同一 orderId 是安全的；</li>
 *   <li>区分两类失败：HTTP 200 + success=false 表示确定性业务拒绝（可删除临时订单并告知用户）；
 *       抛出 {@link CatalogUnavailableException} 表示网络/5xx/超时（结果未知，订单保留 status=0 交给对账）。</li>
 * </ul>
 */
@Slf4j
@Component
public class CatalogClient {

    private final RestTemplate restTemplate;
    private final String catalogBaseUrl;
    private final String internalToken;

    public CatalogClient(@Value("${campus.catalog.uri:http://127.0.0.1:8082}") String catalogBaseUrl,
                         @Value("${campus.internal-token}") String internalToken) {
        this.catalogBaseUrl = catalogBaseUrl.endsWith("/")
                ? catalogBaseUrl.substring(0, catalogBaseUrl.length() - 1) : catalogBaseUrl;
        this.internalToken = internalToken;
        // 自定义连接/读取超时：默认 RestTemplate 没有超时，catalog 卡住会导致订单线程永久阻塞
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(1500);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 请求 catalog 预占库存（内部 POST /internal/catalog/stock/reserve）。
     *
     * @return 预占结果（success=false 为确定性拒绝，携带 errorMsg）
     * @throws CatalogUnavailableException 网络错误/超时/非 200 响应，结果未知
     */
    public ReserveResult reserve(Long orderId, Long userId, Long stallId, List<CreateOrderRequest.Item> items) {
        Map<String, Object> body = new HashMap<>();
        body.put("orderId", orderId);
        body.put("userId", userId);
        body.put("stallId", stallId);
        List<Map<String, Object>> itemList = new ArrayList<>();
        for (CreateOrderRequest.Item item : items) {
            Map<String, Object> m = new HashMap<>();
            m.put("dishId", item.getDishId());
            m.put("quantity", item.getQuantity());
            itemList.add(m);
        }
        body.put("items", itemList);

        HttpHeaders headers = jsonHeaders();
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/stock/reserve",
                    HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null) {
                throw new CatalogUnavailableException("catalog 预占响应为空");
            }
            boolean success = root.path("success").asBoolean(false);
            ReserveResult result = new ReserveResult();
            result.setSuccess(success);
            if (!success) {
                result.setErrorMsg(root.path("errorMsg").asText("下单失败"));
                return result;
            }
            JsonNode data = root.path("data");
            result.setOrderId(data.path("orderId").asLong());
            result.setStallId(data.path("stallId").asLong());
            result.setAmount(data.path("amount").asLong());
            result.setItems(parseItems(data.path("items")));
            return result;
        } catch (RestClientException e) {
            // 包含连接拒绝、超时、4xx/5xx：结果未知，不能当作“库存不足”直接删单
            log.warn("调用 catalog 预占失败(结果未知) orderId={}: {}", orderId, e.toString());
            throw new CatalogUnavailableException("调用 catalog 预占失败: " + e.getMessage(), e);
        }
    }

    /**
     * 请求 catalog 释放预占（本地 MQ 关闭或 MQ 发送失败时的补偿路径）。
     * 幂等由 catalog 预占状态机保证，所以失败后可以安全重试。
     *
     * @return true 表示调用成功（catalog 返回 success=true）；false 表示失败（调用方记日志）
     */
    public boolean releaseStock(Long orderId) {
        Map<String, Object> body = new HashMap<>();
        body.put("orderId", orderId);
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/stock/release",
                    HttpMethod.POST, new HttpEntity<>(body, jsonHeaders()), JsonNode.class);
            JsonNode root = resp.getBody();
            boolean ok = root != null && root.path("success").asBoolean(false);
            if (!ok) {
                log.warn("调用 catalog 释放预占返回失败 orderId={} resp={}", orderId, root);
            }
            return ok;
        } catch (Exception e) {
            log.error("调用 catalog 释放预占异常 orderId={}: {}", orderId, e.toString());
            return false;
        }
    }

    /**
     * 查询预占记录（对账任务用：status=0 订单是否已完成预占）。
     *
     * @return 预占信息；不存在返回 null
     * @throws CatalogUnavailableException 网络/服务错误，调用方本轮跳过该订单
     */
    public ReservationInfo getReservation(Long orderId) {
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/stock/reservation/" + orderId,
                    HttpMethod.GET, new HttpEntity<>(jsonHeaders()), JsonNode.class);
            JsonNode root = resp.getBody();
            if (root == null || !root.path("success").asBoolean(false)) {
                throw new CatalogUnavailableException("查询预占记录失败 orderId=" + orderId);
            }
            JsonNode data = root.path("data");
            if (data == null || data.isNull() || data.isMissingNode()) {
                return null;
            }
            ReservationInfo info = new ReservationInfo();
            info.setOrderId(data.path("orderId").asLong());
            info.setShopId(data.path("shopId").asLong());
            info.setStatus(data.path("status").asInt());
            info.setAmount(data.path("amount").asLong());
            info.setItems(parseItems(data.path("items")));
            return info;
        } catch (CatalogUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn("查询 catalog 预占记录异常 orderId={}: {}", orderId, e.toString());
            throw new CatalogUnavailableException("查询预占记录异常: " + e.getMessage(), e);
        }
    }

    /**
     * D4：通知 catalog 扣减秒杀 DB 库存（MQ 发送失败/关闭时的内部 HTTP 兜底）。
     * 幂等由 catalog 的 tb_seckill_deduction 主键保证，重复调用安全。
     *
     * @return true 表示 catalog 返回 success=true（本次扣减成功或幂等命中）；false 表示失败
     */
    public boolean deductSeckill(Long orderId, Long voucherId) {
        Map<String, Object> body = new HashMap<>();
        body.put("orderId", orderId);
        body.put("voucherId", voucherId);
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    catalogBaseUrl + "/internal/catalog/seckill/deduct",
                    HttpMethod.POST, new HttpEntity<>(body, jsonHeaders()), JsonNode.class);
            JsonNode root = resp.getBody();
            boolean ok = root != null && root.path("success").asBoolean(false);
            if (!ok) {
                log.warn("调用 catalog 扣减秒杀库存返回失败 orderId={} voucherId={} resp={}", orderId, voucherId, root);
            }
            return ok;
        } catch (Exception e) {
            log.error("调用 catalog 扣减秒杀库存异常 orderId={} voucherId={}: {}", orderId, voucherId, e.toString());
            return false;
        }
    }

    private List<StockItemSnapshot> parseItems(JsonNode itemsNode) {
        List<StockItemSnapshot> list = new ArrayList<>();
        if (itemsNode == null || !itemsNode.isArray()) {
            return list;
        }
        for (JsonNode n : itemsNode) {
            StockItemSnapshot s = new StockItemSnapshot();
            s.setDishId(n.path("dishId").asLong());
            s.setDishName(n.path("dishName").asText());
            s.setPrice(n.path("price").asLong());
            s.setQuantity(n.path("quantity").asInt());
            s.setSubtotal(n.path("subtotal").asLong());
            list.add(s);
        }
        return list;
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        // 服务间内部密钥：catalog 的 /internal/** 只认这个头，不认用户 token
        headers.set("X-Internal-Token", internalToken);
        return headers;
    }

    /** 预占结果（对应 catalog Result<StockReserveResponse>）。 */
    public static class ReserveResult {
        private boolean success;
        private String errorMsg;
        private Long orderId;
        private Long stallId;
        private Long amount;
        private List<StockItemSnapshot> items;

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public String getErrorMsg() { return errorMsg; }
        public void setErrorMsg(String errorMsg) { this.errorMsg = errorMsg; }
        public Long getOrderId() { return orderId; }
        public void setOrderId(Long orderId) { this.orderId = orderId; }
        public Long getStallId() { return stallId; }
        public void setStallId(Long stallId) { this.stallId = stallId; }
        public Long getAmount() { return amount; }
        public void setAmount(Long amount) { this.amount = amount; }
        public List<StockItemSnapshot> getItems() { return items; }
        public void setItems(List<StockItemSnapshot> items) { this.items = items; }
    }

    /** 预占记录信息（对账用）。items 由 catalog 把 items_json 解析后返回。 */
    public static class ReservationInfo {
        private Long orderId;
        private Long shopId;
        private Integer status;
        private Long amount;
        private List<StockItemSnapshot> items;

        public Long getOrderId() { return orderId; }
        public void setOrderId(Long orderId) { this.orderId = orderId; }
        public Long getShopId() { return shopId; }
        public void setShopId(Long shopId) { this.shopId = shopId; }
        public Integer getStatus() { return status; }
        public void setStatus(Integer status) { this.status = status; }
        public Long getAmount() { return amount; }
        public void setAmount(Long amount) { this.amount = amount; }
        public List<StockItemSnapshot> getItems() { return items; }
        public void setItems(List<StockItemSnapshot> items) { this.items = items; }
    }

    /** catalog 不可达/超时/响应异常：结果未知，订单应保持 status=0 等待对账。 */
    public static class CatalogUnavailableException extends RuntimeException {
        public CatalogUnavailableException(String message) {
            super(message);
        }

        public CatalogUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
