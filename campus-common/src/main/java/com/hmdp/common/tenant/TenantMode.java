package com.hmdp.common.tenant;

/**
 * 租户上下文模式（fail-closed）：
 * - MERCHANT：商家请求，租户表强制追加 shop_id 条件；
 * - PLATFORM：管理员全平台查看，租户表忽略租户过滤；
 * - PUBLIC_READONLY：公开只读/学生跨商家查询，租户表忽略过滤；
 * - NONE：上下文缺失（编程错误），访问租户表直接拒绝（抛 TenantContextMissingException）。
 */
public enum TenantMode {
    MERCHANT,
    PLATFORM,
    PUBLIC_READONLY,
    NONE
}
