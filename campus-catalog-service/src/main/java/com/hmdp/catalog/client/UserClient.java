package com.hmdp.catalog.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.auth.UserDTO;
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
 * 调用 user-service 内部接口的轻量客户端。
 * 用途：热门评价需要显示作者昵称/头像，但 tb_user 在 campus_user schema，不能跨库 JOIN，
 * 所以通过 /internal/user/batch（只带 X-Internal-Token）批量获取，失败时降级不显示作者信息。
 */
@Slf4j
@Component
public class UserClient {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String userServiceBaseUrl;
    private final String internalToken;

    public UserClient(@Value("${campus.user-service.uri:http://127.0.0.1:8081}") String userServiceBaseUrl,
                      @Value("${campus.internal-token}") String internalToken) {
        this.userServiceBaseUrl = userServiceBaseUrl.endsWith("/")
                ? userServiceBaseUrl.substring(0, userServiceBaseUrl.length() - 1) : userServiceBaseUrl;
        this.internalToken = internalToken;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(1500);
        this.restTemplate = new RestTemplate(factory);
    }

    /** 批量查询用户公开信息，返回 userId → UserDTO；下游不可用时返回空 Map（降级）。 */
    public Map<Long, UserDTO> batchUsers(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String ids = userIds.stream().distinct().map(String::valueOf).collect(Collectors.joining(","));
        String url = userServiceBaseUrl + "/internal/user/batch?ids=" + ids;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(AuthHeaders.INTERNAL_TOKEN, internalToken);
            ResponseEntity<String> resp = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<Void>(headers), String.class);
            String body = resp.getBody();
            if (body == null) {
                return Collections.emptyMap();
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode data = root.path("data");
            Map<Long, UserDTO> result = new HashMap<>();
            if (data != null && data.isArray()) {
                for (JsonNode node : data) {
                    UserDTO dto = new UserDTO();
                    if (node.hasNonNull("id")) {
                        dto.setId(node.get("id").asLong());
                    }
                    if (node.hasNonNull("nickName")) {
                        dto.setNickName(node.get("nickName").asText());
                    }
                    if (node.hasNonNull("icon")) {
                        dto.setIcon(node.get("icon").asText());
                    }
                    if (node.hasNonNull("role")) {
                        dto.setRole(node.get("role").asInt());
                    }
                    if (node.hasNonNull("shopId")) {
                        dto.setShopId(node.get("shopId").asLong());
                    }
                    if (dto.getId() != null) {
                        result.put(dto.getId(), dto);
                    }
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("调用 user-service 批量查询用户失败，降级不展示作者信息: {}", e.toString());
            return Collections.emptyMap();
        }
    }
}
