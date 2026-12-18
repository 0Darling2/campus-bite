package com.hmdp.common.auth;

/**
 * 当前请求的登录用户（ThreadLocal）。
 * <p>
 * Tomcat 会复用线程，所以必须在请求结束时 removeUser()（由拦截器 afterCompletion 保证），
 * 否则下一个请求可能“继承”上一个请求的用户身份，造成串号/越权。
 */
public final class UserHolder {

    private static final ThreadLocal<UserDTO> HOLDER = new ThreadLocal<>();

    private UserHolder() {
    }

    public static void saveUser(UserDTO user) {
        HOLDER.set(user);
    }

    public static UserDTO getUser() {
        return HOLDER.get();
    }

    public static void removeUser() {
        HOLDER.remove();
    }
}
