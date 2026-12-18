package com.hmdp.common.web;

import com.hmdp.common.auth.AuthHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * /internal/** 内部接口令牌校验测试。
 */
class InternalTokenInterceptorTest {

    private final InternalTokenInterceptor interceptor = new InternalTokenInterceptor("internal-secret");

    @Test
    void correctInternalTokenPasses() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/internal/user/batch");
        req.addHeader(AuthHeaders.INTERNAL_TOKEN, "internal-secret");
        assertTrue(interceptor.preHandle(req, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void missingOrWrongInternalTokenRejected() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(new MockHttpServletRequest("GET", "/internal/user/batch"), resp, new Object()));
        assertEquals(401, resp.getStatus());

        MockHttpServletRequest wrong = new MockHttpServletRequest("GET", "/internal/user/batch");
        wrong.addHeader(AuthHeaders.INTERNAL_TOKEN, "wrong");
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(wrong, resp, new Object()));
        assertEquals(401, resp.getStatus());

        // 服务端未配置密钥时 fail-closed
        InternalTokenInterceptor unconfigured = new InternalTokenInterceptor(null);
        MockHttpServletRequest any = new MockHttpServletRequest("GET", "/internal/user/batch");
        any.addHeader(AuthHeaders.INTERNAL_TOKEN, "anything");
        assertFalse(unconfigured.preHandle(any, new MockHttpServletResponse(), new Object()));
    }
}
