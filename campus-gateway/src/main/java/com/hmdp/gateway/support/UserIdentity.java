package com.hmdp.gateway.support;

/**
 * 网关从 Redis 登录态还原出的最小身份信息，用于角色预检与向下游注入身份头。
 */
public final class UserIdentity {
    private final Long id;
    private final Integer role;
    private final Long shopId;
    private final String nickName;
    private final String icon;

    public UserIdentity(Long id, Integer role, Long shopId, String nickName, String icon) {
        this.id = id;
        this.role = role;
        this.shopId = shopId;
        this.nickName = nickName;
        this.icon = icon;
    }

    public Long getId() {
        return id;
    }

    public Integer getRole() {
        return role;
    }

    /** 旧 token 无 role 字段按学生 0 处理。 */
    public int roleOrStudent() {
        return role == null ? 0 : role;
    }

    public Long getShopId() {
        return shopId;
    }

    public String getNickName() {
        return nickName;
    }

    public String getIcon() {
        return icon;
    }
}
