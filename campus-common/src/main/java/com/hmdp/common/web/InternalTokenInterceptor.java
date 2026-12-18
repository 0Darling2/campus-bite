package com.hmdp.common.web;

import com.hmdp.common.auth.AuthHeaders;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 服务间内部接口（/internal/**）的鉴权：只认共享密钥 {@code X-Internal-Token}，不认用户 token。
 * <p>
 * 为什么单独一套：内部接口（例如库存预占、用户批量查询）不是给浏览器用的，
 * 它们代表“服务对服务”的调用，不应该携带用户身份；网关也不会把 /internal/** 暴露到外部。
 * 密钥通过环境变量注入，缺失时一律拒绝（fail-closed）。
 */
public class InternalTokenInterceptor implements HandlerInterceptor {

    private final byte[] expectedToken;

    public InternalTokenInterceptor(String internalToken) {
        this.expectedToken = internalToken == null
                ? new byte[0] : internalToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String actual = request.getHeader(AuthHeaders.INTERNAL_TOKEN);
        if (actual == null || expectedToken.length == 0
                || !MessageDigest.isEqual(actual.getBytes(StandardCharsets.UTF_8), expectedToken)) {
            response.setStatus(401);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"success\":false,\"errorMsg\":\"内部令牌校验失败\","
                    + "\"data\":null,\"total\":null}");
            return false;
        }
        return true;
    }
}
