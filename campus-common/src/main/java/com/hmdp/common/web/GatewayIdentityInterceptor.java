package com.hmdp.common.web;

import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 下游服务的第一道防线：校验请求确实来自 campus-gateway，并还原用户身份。
 * <p>
 * 为什么不能直接相信 {@code X-User-*}：任何能访问服务端口的人都可以随手伪造这些头。
 * 所以网关会在转发前清掉客户端伪造的同名头，并注入共享密钥 {@code X-Gateway-Token}；
 * 本拦截器用常数时间比较校验这个密钥，失败一律 401，连匿名只读接口也拒绝直连，
 * 从而保证“所有外部流量必须经过网关”。
 * <p>
 * 通过校验后，把 {@code X-User-*} 还原为 UserDTO 放进 UserHolder；
 * 后续的 RoleAuthInterceptor 再做角色校验和租户上下文注入。
 * 请求结束的清理也由本拦截器在 afterCompletion 中完成。
 */
public class GatewayIdentityInterceptor implements HandlerInterceptor {

    private final byte[] expectedGatewayToken;

    public GatewayIdentityInterceptor(String gatewayToken) {
        this.expectedGatewayToken = gatewayToken == null
                ? new byte[0] : gatewayToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String actual = request.getHeader(AuthHeaders.GATEWAY_TOKEN);
        // 密钥为空或长度不一致时直接拒绝，避免把“未配置”变成“默认放行”
        if (actual == null || expectedGatewayToken.length == 0) {
            return reject(response, 401, "请求来源校验失败，请通过网关访问");
        }
        boolean ok = MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8), expectedGatewayToken);
        if (!ok) {
            return reject(response, 401, "请求来源校验失败，请通过网关访问");
        }

        // 网关对匿名请求不会注入 X-User-Id，此时保持“未登录”状态即可
        String userIdHeader = request.getHeader(AuthHeaders.USER_ID);
        if (userIdHeader != null && !userIdHeader.trim().isEmpty()) {
            Long userId;
            try {
                userId = Long.valueOf(userIdHeader.trim());
            } catch (NumberFormatException e) {
                return reject(response, 401, "身份信息格式错误");
            }
            UserDTO user = new UserDTO();
            user.setId(userId);
            user.setRole(parseInt(request.getHeader(AuthHeaders.USER_ROLE), 0));
            user.setShopId(parseLong(request.getHeader(AuthHeaders.USER_SHOP_ID)));
            user.setNickName(AuthHeaders.decodeHeaderValue(request.getHeader(AuthHeaders.USER_NAME)));
            user.setIcon(AuthHeaders.decodeHeaderValue(request.getHeader(AuthHeaders.USER_ICON)));
            UserHolder.saveUser(user);
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        // 无论请求成功还是抛异常，都必须清理 ThreadLocal，避免线程复用串号
        UserHolder.removeUser();
    }

    private Integer parseInt(String value, int defaultValue) {
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private Long parseLong(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"success\":false,\"errorMsg\":\"" + message
                + "\",\"data\":null,\"total\":null}");
        return false;
    }
}
