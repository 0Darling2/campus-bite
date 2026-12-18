package com.hmdp.common.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 请求路径规范化单测：重点覆盖矩阵参数、编码分隔符、点段和重复斜杠，
 * 防止网关/下游鉴权与 Spring MVC 路由匹配出现判定错位。
 */
class RequestPathsTest {

    @Test
    void normalPathIsPreserved() {
        assertEquals("/merchant/dishes", RequestPaths.normalize("/merchant/dishes"));
        assertEquals("/", RequestPaths.normalize("/"));
        assertEquals("/voucher-order/seckill/1", RequestPaths.normalize("/voucher-order/seckill/1"));
    }

    @Test
    void duplicateAndTrailingSlashesAreCollapsed() {
        assertEquals("/merchant/dishes", RequestPaths.normalize("/merchant//dishes/"));
        assertEquals("/portal/index.html", RequestPaths.normalize("/portal/index.html"));
    }

    @Test
    void matrixParametersAreRejected() {
        assertNull(RequestPaths.normalize("/merchant;x/dishes"));
        assertNull(RequestPaths.normalize("/merchant/dishes;jsessionid=1"));
        assertNull(RequestPaths.normalize("/merchant%3Bx/dishes"));
    }

    @Test
    void encodedSeparatorsAndBackslashesAreRejected() {
        assertNull(RequestPaths.normalize("/merchant%2Fdishes"));
        assertNull(RequestPaths.normalize("/merchant%5cdishes"));
        assertNull(RequestPaths.normalize("/merchant\\dishes"));
        assertNull(RequestPaths.normalize("/merchant/dishes%00"));
    }

    @Test
    void dotSegmentsAreRejected() {
        assertNull(RequestPaths.normalize("/merchant/../admin/users"));
        assertNull(RequestPaths.normalize("/merchant/./dishes"));
        assertNull(RequestPaths.normalize("/merchant/%2e%2e/admin/users"));
    }

    @Test
    void encodedAlphaCharactersDecodeOnce() {
        // %6d = m：Spring 解码后会匹配到 /merchant，因此规范路径必须同样还原
        assertEquals("/merchant/dishes", RequestPaths.normalize("/%6derchant/dishes"));
    }

    @Test
    void nullOrEmptyIsInvalid() {
        assertNull(RequestPaths.normalize(null));
        assertNull(RequestPaths.normalize(""));
    }
}
