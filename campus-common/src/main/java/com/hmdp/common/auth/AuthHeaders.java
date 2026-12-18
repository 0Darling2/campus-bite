package com.hmdp.common.auth;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 网关与下游服务之间传递身份/链路信息的内部请求头。
 * 客户端写入的同名头必须由网关清洗，下游只信任通过网关密钥校验的请求。
 */
public final class AuthHeaders {
    public static final String AUTHORIZATION = "authorization";
    public static final String USER_ID = "X-User-Id";
    public static final String USER_ROLE = "X-User-Role";
    public static final String USER_SHOP_ID = "X-User-Shop-Id";
    public static final String USER_NAME = "X-User-Name";
    public static final String USER_ICON = "X-User-Icon";
    public static final String REQUEST_ID = "X-Request-Id";
    public static final String GATEWAY_TOKEN = "X-Gateway-Token";
    public static final String INTERNAL_TOKEN = "X-Internal-Token";

    private AuthHeaders() {
    }

    /**
     * HTTP 头按 ISO-8859-1 传输，中文昵称直接放进 X-User-Name 会被容器替换成 "?????"。
     * 网关注入前做 UTF-8 URL 编码，下游拦截器还原，保证身份头只含 ASCII。
     */
    public static String encodeHeaderValue(String value) {
        if (value == null) {
            return null;
        }
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 还原 {@link #encodeHeaderValue(String)}；兼容历史/测试中未编码的明文，解码失败原样返回。 */
    public static String decodeHeaderValue(String value) {
        if (value == null) {
            return null;
        }
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException e) {
            return value;
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    /** 网关必须清洗的客户端可伪造内部头（大小写不敏感匹配由调用方处理）。 */
    public static boolean isInternalHeader(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase();
        return lower.startsWith("x-user-")
                || lower.equals("x-request-id")
                || lower.equals("x-gateway-token")
                || lower.equals("x-internal-token");
    }
}
