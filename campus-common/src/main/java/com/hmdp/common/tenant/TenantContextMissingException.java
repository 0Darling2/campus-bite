package com.hmdp.common.tenant;

/**
 * 租户上下文缺失时访问租户表抛出的 fail-closed 异常。
 */
public class TenantContextMissingException extends RuntimeException {
    public TenantContextMissingException(String message) {
        super(message);
    }
}
