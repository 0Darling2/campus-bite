package com.hmdp.gateway.support;

import org.springframework.http.HttpMethod;

/**
 * 网关匿名白名单与路径级角色预检规则（纯函数，便于单元测试）。
 */
public final class AuthRules {

    private AuthRules() {
    }

    /** 是否需要鉴权（false = 匿名白名单）。 */
    public static boolean requiresAuth(HttpMethod method, String path) {
        if (method != null && HttpMethod.OPTIONS.equals(method)) {
            return false;
        }
        if (isBlank(path)) {
            return true;
        }
        if (path.startsWith("/portal") || path.equals("/favicon.ico") || path.equals("/")) {
            return false;
        }
        if (path.equals("/user/login") || path.equals("/user/code")) {
            return !(HttpMethod.POST.equals(method));
        }
        if (isCampusRead(method, path)) {
            return false;
        }
        if (HttpMethod.GET.equals(method) && path.equals("/blog/hot")) {
            return false;
        }
        if (path.equals("/shop") || path.startsWith("/shop/")
                || path.equals("/shop-type") || path.startsWith("/shop-type/")
                || path.startsWith("/upload/")) {
            return false;
        }
        if (HttpMethod.GET.equals(method) && path.startsWith("/voucher/")) {
            return false;
        }
        if (HttpMethod.GET.equals(method) && path.equals("/api/agent/health")) {
            return false;
        }
        return true;
    }

    private static boolean isCampusRead(HttpMethod method, String path) {
        if (!HttpMethod.GET.equals(method)) {
            return false;
        }
        boolean campus = path.equals("/campus") || path.startsWith("/campus/");
        return campus && !isOrderPath(path);
    }

    public static boolean isOrderPath(String path) {
        return path.equals("/campus/orders") || path.startsWith("/campus/orders/");
    }

    /** 内部接口禁止从外部网关访问。 */
    public static boolean isInternalPath(String path) {
        return path != null && (path.equals("/internal") || path.startsWith("/internal/"));
    }

    /**
     * 路径级角色预检（网关第一道防线；下游 @RequireRole 仍是权威校验）。
     * 前置条件：用户已通过 token 认证且 identity 非空。
     *
     * @return null 表示放行；否则返回应拒绝的 HTTP 状态码（403）
     */
    public static Integer precheckRole(HttpMethod method, String path, UserIdentity identity) {
        if (identity == null || isBlank(path)) {
            return 403;
        }
        if (matchesPrefix(path, "/merchant")) {
            return (identity.roleOrStudent() == 1 && identity.getShopId() != null) ? null : 403;
        }
        if (matchesPrefix(path, "/admin")) {
            return identity.roleOrStudent() == 2 ? null : 403;
        }
        if (isOrderPath(path) || matchesPrefix(path, "/voucher-order/seckill")) {
            return identity.roleOrStudent() == 0 ? null : 403;
        }
        return null;
    }

    public static boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
