package com.hmdp.common.web;

import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 请求路径规范化工具：网关角色预检与下游 RoleAuthInterceptor 必须使用同一套规范路径，
 * 否则会出现“网关看到的是 /merchant;x/...，Spring MVC 匹配时却去掉 ;x 路由到 /merchant/...”的判定错位。
 * <p>
 * 规则：
 * <ol>
 *   <li>原始路径里出现编码后的路径分隔符/分号/空字节（%2f、%5c、%3b、%00）直接拒绝；</li>
 *   <li>按 UTF-8 解码一次（与 Servlet/Spring 的 UrlPathHelper 解码次数一致）；</li>
 *   <li>解码后含分号（矩阵参数）、反斜杠、空字节、控制字符或 . / .. 段的一律拒绝；</li>
 *   <li>合并重复斜杠，去掉尾部斜杠，得到与 Spring MVC 路由匹配一致的规范路径。</li>
 * </ol>
 * 非法路径返回 {@code null}，由调用方返回 400，绝不回退到“按原始路径放行”。
 */
public final class RequestPaths {

    private RequestPaths() {
    }

    /**
     * @param rawPath 原始（未解码）请求路径，例如 servlet 的 getRequestURI() 或 URI.getRawPath()
     * @return 规范化路径（至少为 "/"）；非法路径返回 null
     */
    public static String normalize(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return null;
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.contains("%2f") || lower.contains("%5c")
                || lower.contains("%3b") || lower.contains("%00")) {
            return null;
        }
        String decoded;
        try {
            decoded = UriUtils.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (decoded.indexOf(';') >= 0 || decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0
                || decoded.indexOf('\r') >= 0 || decoded.indexOf('\n') >= 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(decoded.length());
        for (String part : decoded.split("/", -1)) {
            if (part.isEmpty()) {
                continue;
            }
            if (".".equals(part) || "..".equals(part)) {
                return null;
            }
            sb.append('/').append(part);
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }
}
