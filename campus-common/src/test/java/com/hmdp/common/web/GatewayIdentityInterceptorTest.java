package com.hmdp.common.web;

import com.hmdp.common.auth.AuthHeaders;
import com.hmdp.common.auth.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 下游服务网关身份校验拦截器的单元测试：
 * 重点验证“绕过网关直连服务端口（伪造 X-User-* / 错误密钥）”必须被 401 拒绝。
 */
class GatewayIdentityInterceptorTest {

    private static final String GATEWAY_TOKEN = "test-gateway-token";

    private final GatewayIdentityInterceptor interceptor = new GatewayIdentityInterceptor(GATEWAY_TOKEN);

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    private MockHttpServletRequest gatewayRequest() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/merchant/dishes");
        req.addHeader(AuthHeaders.GATEWAY_TOKEN, GATEWAY_TOKEN);
        req.addHeader(AuthHeaders.USER_ID, "1012");
        req.addHeader(AuthHeaders.USER_ROLE, "1");
        req.addHeader(AuthHeaders.USER_SHOP_ID, "1");
        req.addHeader(AuthHeaders.USER_NAME, "商家A");
        return req;
    }

    @Test
    void validGatewayTokenRestoresIdentity() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(gatewayRequest(), resp, new Object()));
        assertNotNull(UserHolder.getUser());
        assertEquals(1012L, UserHolder.getUser().getId());
        assertEquals(1, UserHolder.getUser().getRole());
        assertEquals(1L, UserHolder.getUser().getShopId());

        interceptor.afterCompletion(gatewayRequest(), resp, new Object(), null);
        assertNull(UserHolder.getUser());
    }

    @Test
    void missingGatewayTokenRejectedEvenForAnonymous() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/campus/categories");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req, resp, new Object()));
        assertEquals(401, resp.getStatus());
        assertTrue(resp.getContentAsString().contains("\"success\":false"));
    }

    @Test
    void forgedIdentityHeadersWithoutGatewayTokenRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/admin/merchants");
        req.addHeader(AuthHeaders.USER_ID, "1011");
        req.addHeader(AuthHeaders.USER_ROLE, "2");
        req.addHeader(AuthHeaders.USER_SHOP_ID, "1");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req, resp, new Object()));
        assertEquals(401, resp.getStatus());
        assertNull(UserHolder.getUser());
    }

    @Test
    void wrongGatewayTokenRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/merchant/dishes");
        req.addHeader(AuthHeaders.GATEWAY_TOKEN, "forged-token");
        req.addHeader(AuthHeaders.USER_ID, "1012");
        req.addHeader(AuthHeaders.USER_ROLE, "1");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req, resp, new Object()));
        assertEquals(401, resp.getStatus());
        assertNull(UserHolder.getUser());
    }

    @Test
    void anonymousRequestFromGatewayAllowedWithoutUser() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/campus/categories");
        req.addHeader(AuthHeaders.GATEWAY_TOKEN, GATEWAY_TOKEN);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req, resp, new Object()));
        assertNull(UserHolder.getUser());
    }

    @Test
    void invalidUserIdFormatRejected() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/user/me");
        req.addHeader(AuthHeaders.GATEWAY_TOKEN, GATEWAY_TOKEN);
        req.addHeader(AuthHeaders.USER_ID, "not-a-number");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req, resp, new Object()));
        assertEquals(401, resp.getStatus());
    }

    @Test
    void missingServerSideTokenConfigFailsClosed() throws Exception {
        GatewayIdentityInterceptor unconfigured = new GatewayIdentityInterceptor("");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/user/me");
        req.addHeader(AuthHeaders.GATEWAY_TOKEN, "");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(unconfigured.preHandle(req, resp, new Object()));
        assertEquals(401, resp.getStatus());
    }

    @Test
    void urlEncodedChineseNickNameIsDecoded() throws Exception {
        MockHttpServletRequest req = gatewayRequest();
        req.removeHeader(AuthHeaders.USER_NAME);
        req.addHeader(AuthHeaders.USER_NAME, AuthHeaders.encodeHeaderValue("平台管理员"));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req, resp, new Object()));
        assertEquals("平台管理员", UserHolder.getUser().getNickName());
    }
}
