package com.hmdp.interceptor;

import com.hmdp.common.auth.RequireRole;
import com.hmdp.config.TenantContext;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.UserHolder;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 角色鉴权 + 租户上下文唯一注入点（替代旧 RoleInterceptor 的纯字符串前缀判断）。
 * 规则：方法/类上的 @RequireRole 优先；未标注时按 /merchant、/admin、/campus/orders、
 * /voucher-order/seckill 路径兜底。下游仍由网关先做粗粒度角色预检，这里做纵深防御。
 */
public class RoleAuthInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String path = request.getRequestURI();
        boolean merchantPath = matchesPrefix(path, "/merchant");
        boolean adminPath = matchesPrefix(path, "/admin");
        boolean studentOnlyPath = matchesPrefix(path, "/campus/orders")
                || matchesPrefix(path, "/voucher-order/seckill");

        int[] requiredRoles = resolveRequiredRoles(handler);
        boolean annotated = requiredRoles != null;

        UserDTO user = UserHolder.getUser();

        // 1) 显式 @RequireRole（value 为空 = 仅需登录）
        if (annotated) {
            if (user == null) {
                return reject(response, 401, "未登录或登录已过期");
            }
            if (requiredRoles.length > 0 && !hasRole(user, requiredRoles)) {
                return reject(response, 403, "当前账号无权访问该接口");
            }
        }

        // 2) 路径兜底（双保险）
        if (merchantPath) {
            if (user == null) {
                return reject(response, 401, "未登录或登录已过期");
            }
            if (roleOf(user) != 1 || user.getShopId() == null) {
                return reject(response, 403, "仅已绑定档口的商家可访问");
            }
        } else if (adminPath) {
            if (user == null) {
                return reject(response, 401, "未登录或登录已过期");
            }
            if (roleOf(user) != 2) {
                return reject(response, 403, "仅管理员可访问");
            }
        } else if (studentOnlyPath) {
            if (user == null) {
                return reject(response, 401, "未登录或登录已过期");
            }
            if (roleOf(user) != 0) {
                return reject(response, 403, "仅学生账号可访问");
            }
        }

        // 3) 注入租户上下文（唯一入口）
        if (merchantPath) {
            TenantContext.enterMerchant(user.getShopId());
        } else if (adminPath) {
            TenantContext.enterPlatform();
        } else {
            TenantContext.enterPublicReadonly();
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        TenantContext.clear();
    }

    private int[] resolveRequiredRoles(Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return null;
        }
        HandlerMethod hm = (HandlerMethod) handler;
        RequireRole methodAnnotation = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), RequireRole.class);
        if (methodAnnotation != null) {
            return methodAnnotation.value();
        }
        RequireRole classAnnotation = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), RequireRole.class);
        return classAnnotation == null ? null : classAnnotation.value();
    }

    private boolean hasRole(UserDTO user, int[] requiredRoles) {
        int role = roleOf(user);
        for (int required : requiredRoles) {
            if (role == required) {
                return true;
            }
        }
        return false;
    }

    /** 旧 token 无 role 字段按学生 0 处理（边界见设计文档 §5.4） */
    private int roleOf(UserDTO user) {
        return user.getRole() == null ? 0 : user.getRole();
    }

    private boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"success\":false,\"errorMsg\":\"" + message
                + "\",\"data\":null,\"total\":null}");
        return false;
    }
}
