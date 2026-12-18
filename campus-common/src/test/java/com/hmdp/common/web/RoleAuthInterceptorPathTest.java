package com.hmdp.common.web;

import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.common.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RoleAuthInterceptor 路径规范化回归测试：
 * 原始 URI 带矩阵参数时，必须与 Spring 路由匹配使用一致的规范路径做角色判定，
 * 不能出现“/merchant;x/dishes 被当成公开只读接口”的越权。
 */
class RoleAuthInterceptorPathTest {

    private final RoleAuthInterceptor interceptor = new RoleAuthInterceptor();

    static class PlainController {
        public void plain() {
        }
    }

    static class MerchantController {
        @RequireRole(1)
        public void merchantOnly() {
        }
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
        TenantContext.clear();
    }

    private UserDTO user(int role, Long shopId) {
        UserDTO u = new UserDTO();
        u.setId(1000L + role);
        u.setRole(role);
        u.setShopId(shopId);
        return u;
    }

    private HandlerMethod handler(Class<?> type, String methodName) throws Exception {
        return new HandlerMethod(type.getDeclaredConstructor().newInstance(),
                type.getMethod(methodName));
    }

    @Test
    void matrixParameterPathRejectedBeforeAnyRoleCheck() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/merchant;x/dishes");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        UserHolder.saveUser(user(0, null));

        assertFalse(interceptor.preHandle(req, resp, handler(PlainController.class, "plain")));
        assertEquals(400, resp.getStatus());
        assertNull(TenantContext.getShopId(), "非法路径不得注入租户上下文");
    }

    @Test
    void studentStillRejectedOnNormalMerchantPath() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/merchant/dishes");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        UserHolder.saveUser(user(0, null));

        assertFalse(interceptor.preHandle(req, resp, handler(PlainController.class, "plain")));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void classLevelRequireRoleCannotBeBypassedByPathFallback() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/campus/categories");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        UserHolder.saveUser(user(0, null));

        assertFalse(interceptor.preHandle(req, resp, handler(MerchantController.class, "merchantOnly")));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void merchantAllowedAndGetsTenantContext() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/merchant/dishes");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        UserHolder.saveUser(user(1, 1L));

        assertTrue(interceptor.preHandle(req, resp, handler(PlainController.class, "plain")));
        assertEquals(1L, Long.valueOf(TenantContext.getShopId()));
    }
}
