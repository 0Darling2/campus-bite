package com.hmdp.interceptor;

import com.hmdp.config.TenantContext;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.UserHolder;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 角色鉴权 + 租户上下文唯一注入点。
 * 租户ID取自登录态 UserDTO（Redis Hash 下发），绝不读取请求参数/请求体。
 */
public class RoleInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        boolean admin = path.startsWith("/admin/");
        boolean merchant = path.startsWith("/merchant/");
        if (!admin && !merchant) {
            return true;
        }

        UserDTO user = UserHolder.getUser();
        if (user == null) {
            response.setStatus(401);
            return false;
        }
        Integer role = user.getRole();

        if (admin) {
            if (role == null || role != 2) {
                response.setStatus(403);
                return false;
            }
            // 管理员不设租户上下文，可查看全平台数据
            return true;
        }

        // 商家：必须是 role=1 且已由管理员绑定档口
        if (role == null || role != 1 || user.getShopId() == null) {
            response.setStatus(403);
            return false;
        }
        TenantContext.setShopId(user.getShopId());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        TenantContext.clear();
    }
}
