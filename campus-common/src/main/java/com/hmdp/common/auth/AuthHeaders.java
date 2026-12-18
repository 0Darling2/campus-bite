package com.hmdp.common.auth;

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
