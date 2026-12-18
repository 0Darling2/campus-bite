package com.hmdp.common.auth;

import java.io.Serializable;

/**
 * 登录用户的最小身份快照。
 * <p>
 * 数据来源只有两个：
 * 1) user-service 登录时写入 Redis Hash {@code login:token:{token}}；
 * 2) 网关从 Redis 还原后，通过 {@code X-User-*} 请求头传给下游服务，
 *    由 GatewayIdentityInterceptor 还原成这个对象放进 UserHolder。
 * 业务代码永远不要从请求 body/query 里读取 role / shopId（防止自报身份越权）。
 */
public class UserDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String nickName;
    private String icon;
    /** 0 学生 / 1 商家 / 2 管理员；旧 token 可能没有该字段，按学生 0 处理 */
    private Integer role;
    /** 商家归属档口（租户 ID），只有 role=1 的商家才应该有值 */
    private Long shopId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNickName() {
        return nickName;
    }

    public void setNickName(String nickName) {
        this.nickName = nickName;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public Integer getRole() {
        return role;
    }

    public void setRole(Integer role) {
        this.role = role;
    }

    public Long getShopId() {
        return shopId;
    }

    public void setShopId(Long shopId) {
        this.shopId = shopId;
    }
}
