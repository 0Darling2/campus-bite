package com.hmdp.interceptor;

import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.tenant.TenantMode;
import com.hmdp.config.TenantContext;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

class RoleAuthInterceptorTest {

    private final RoleAuthInterceptor interceptor = new RoleAuthInterceptor();

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
        TenantContext.clear();
    }

    // ---- 测试用 Controller ----
    static class TestController {
        public void plain() {
        }

        @RequireRole
        public void loginOnly() {
        }

        @RequireRole({1, 2})
        public void merchantOrAdmin() {
        }

        @RequireRole(0)
        public void studentOnly() {
        }
    }

    @RequireRole(2)
    static class AdminOnlyController {
        public void any() {
        }

        @RequireRole(0)
        public void studentOverride() {
        }
    }

    private HandlerMethod handlerOf(String methodName) throws NoSuchMethodException {
        Method m = TestController.class.getMethod(methodName);
        return new HandlerMethod(new TestController(), m);
    }

    private MockHttpServletRequest req(String uri) {
        return new MockHttpServletRequest("GET", uri);
    }

    private UserDTO user(int role, Long shopId) {
        UserDTO u = new UserDTO();
        u.setId(1000L + role);
        u.setRole(role);
        u.setShopId(shopId);
        return u;
    }

    @Test
    void unauthenticatedRejectedOnProtectedPaths() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/merchant/dishes"), resp, handlerOf("plain")));
        assertEquals(401, resp.getStatus());
        assertTrue(resp.getContentAsString().contains("\"success\":false"));

        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/admin/users"), resp, handlerOf("plain")));
        assertEquals(401, resp.getStatus());

        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/campus/orders"), resp, handlerOf("plain")));
        assertEquals(401, resp.getStatus());

        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/other"), resp, handlerOf("loginOnly")));
        assertEquals(401, resp.getStatus());
    }

    @Test
    void merchantPathRequiresRole1AndShopId() throws Exception {
        UserHolder.saveUser(user(1, 1L));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/merchant/dishes"), resp, handlerOf("plain")));
        assertEquals(TenantMode.MERCHANT, TenantContext.mode());
        assertEquals(1L, TenantContext.getShopId());
        interceptor.afterCompletion(req("/merchant/dishes"), resp, handlerOf("plain"), null);
        assertEquals(TenantMode.NONE, TenantContext.mode());

        UserHolder.saveUser(user(1, null));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/merchant/dishes"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());

        UserHolder.saveUser(user(0, null));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/merchant/dishes"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());

        // 前缀边界：/merchantx 不属于商家路径
        UserHolder.saveUser(user(0, null));
        resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/merchantx"), resp, handlerOf("plain")));
        assertEquals(TenantMode.PUBLIC_READONLY, TenantContext.mode());
    }

    @Test
    void adminPathRequiresRole2AndEntersPlatform() throws Exception {
        UserHolder.saveUser(user(2, null));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/admin/users"), resp, handlerOf("plain")));
        assertEquals(TenantMode.PLATFORM, TenantContext.mode());
        assertNull(TenantContext.getShopId());

        UserHolder.saveUser(user(1, 1L));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/admin/users"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void studentOnlyPathsRequireRole0() throws Exception {
        UserHolder.saveUser(user(0, null));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/campus/orders"), resp, handlerOf("plain")));
        assertTrue(interceptor.preHandle(req("/voucher-order/seckill/5"), resp, handlerOf("plain")));
        assertEquals(TenantMode.PUBLIC_READONLY, TenantContext.mode());

        UserHolder.saveUser(user(1, 1L));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/campus/orders"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());

        UserHolder.saveUser(user(2, null));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/voucher-order/seckill/5"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void annotatedLoginOnlyPassesAnyLoggedInRole() throws Exception {
        UserHolder.saveUser(user(2, null));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/other"), resp, handlerOf("loginOnly")));
        assertEquals(TenantMode.PUBLIC_READONLY, TenantContext.mode());
    }

    @Test
    void methodAnnotationTakesPrecedenceOverClass() throws Exception {
        Method m = AdminOnlyController.class.getMethod("any");
        HandlerMethod hm = new HandlerMethod(new AdminOnlyController(), m);

        UserHolder.saveUser(user(1, 1L));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/other"), resp, hm));
        assertEquals(403, resp.getStatus());

        UserHolder.saveUser(user(2, null));
        resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/other"), resp, hm));

        // 方法上的 @RequireRole 覆盖类上的 @RequireRole
        Method override = AdminOnlyController.class.getMethod("studentOverride");
        HandlerMethod overrideHm = new HandlerMethod(new AdminOnlyController(), override);
        UserHolder.saveUser(user(0, null));
        assertTrue(interceptor.preHandle(req("/other"), new MockHttpServletResponse(), overrideHm));
        UserHolder.saveUser(user(2, null));
        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/other"), resp, overrideHm));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void annotationRequiresOneOfRoles() throws Exception {
        UserHolder.saveUser(user(2, null));
        assertTrue(interceptor.preHandle(req("/other"), new MockHttpServletResponse(), handlerOf("merchantOrAdmin")));

        UserHolder.saveUser(user(0, null));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/other"), resp, handlerOf("merchantOrAdmin")));
        assertEquals(403, resp.getStatus());

        UserHolder.saveUser(user(1, 1L));
        assertTrue(interceptor.preHandle(req("/other"), new MockHttpServletResponse(), handlerOf("merchantOrAdmin")));
    }

    @Test
    void legacyTokenWithoutRoleTreatedAsStudent() throws Exception {
        UserDTO legacy = new UserDTO();
        legacy.setId(1234L);
        // role == null
        UserHolder.saveUser(legacy);

        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/campus/orders"), resp, handlerOf("plain")));

        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/merchant/dishes"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());

        resp = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(req("/admin/users"), resp, handlerOf("plain")));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void publicReadPathEntersPublicReadonlyWithoutUser() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(req("/campus/categories"), resp, handlerOf("plain")));
        assertEquals(TenantMode.PUBLIC_READONLY, TenantContext.mode());
    }
}
