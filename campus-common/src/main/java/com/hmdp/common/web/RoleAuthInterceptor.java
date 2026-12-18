package com.hmdp.common.web;

import com.hmdp.common.auth.RequireRole;
import com.hmdp.common.auth.UserDTO;
import com.hmdp.common.auth.UserHolder;
import com.hmdp.common.tenant.TenantContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 角色鉴权 + 租户上下文注入（每个下游服务都保留的第二道防线）。
 * <p>
 * 网关已经做过粗粒度角色预检，但这里仍然要校验：万一网关规则漏配、或者内网有人绕过网关
 * 直连服务端口，服务自己也不能越权。规则分两层：
 * <ol>
 *   <li>方法/类上的 {@code @RequireRole} 优先：value 为空表示“仅需登录”，
 *       多个值表示“满足任一角色即可”；</li>
 *   <li>没有注解时按路径兜底：/merchant/** 需 role=1 且 shopId 非空；
 *       /admin/** 需 role=2；/campus/orders/** 与 /voucher-order/seckill/** 需 role=0。</li>
 * </ol>
 * 通过鉴权后注入租户上下文：/merchant/** → MERCHANT(shopId)，/admin/** → PLATFORM，
 * 其余 → PUBLIC_READONLY。afterCompletion 清理租户上下文，防止线程复用串号。
 */
public class RoleAuthInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        // 统一规范化原始 URI：含矩阵参数/编码分隔符/点段等无法安全归类的路径直接 400，
        // 与网关使用同一套规则，杜绝“网关按原始路径预检、Spring 按去分号路径路由”的错位。
        String path = RequestPaths.normalize(request.getRequestURI());
        if (path == null) {
            return reject(response, 400, "非法请求路径");
        }
        boolean merchantPath = matchesPrefix(path, "/merchant");
        boolean adminPath = matchesPrefix(path, "/admin");
        boolean studentOnlyPath = matchesPrefix(path, "/campus/orders")
                || matchesPrefix(path, "/voucher-order/seckill");

        int[] requiredRoles = resolveRequiredRoles(handler);
        boolean annotated = requiredRoles != null;
        UserDTO user = UserHolder.getUser();

        // 第一层：控制器显式声明的 @RequireRole
        if (annotated) {
            if (user == null) {
                return reject(response, 401, "未登录或登录已过期");
            }
            if (requiredRoles.length > 0 && !hasRole(user, requiredRoles)) {
                return reject(response, 403, "当前账号无权访问该接口");
            }
        }

        // 第二层：路径兜底（防止新接口忘记加注解）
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

        // 注入租户上下文：这是 MyBatis-Plus 租户插件判断“能不能跳过过滤”的唯一依据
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
        // 请求结束（含异常）必须清理，防止线程复用时把上一个商家/管理员的上下文带给下一个请求
        TenantContext.clear();
    }

    private int[] resolveRequiredRoles(Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return null;
        }
        HandlerMethod hm = (HandlerMethod) handler;
        // 方法上的注解优先于类上的注解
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

    /** 旧 token 没有 role 字段时按学生 0 处理。 */
    private int roleOf(UserDTO user) {
        return user.getRole() == null ? 0 : user.getRole();
    }

    private boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private boolean reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"success\":false,\"errorMsg\":\"" + message
                + "\",\"data\":null,\"total\":null}");
        return false;
    }
}
