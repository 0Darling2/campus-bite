package com.hmdp.common.error;

/**
 * 统一错误码与 HTTP 状态映射（仅覆盖后端通用错误；业务细节仍可用 errorMsg 表达）。
 */
public enum ErrorCode {
    BAD_REQUEST(40000, 400, "请求参数错误"),
    UNAUTHORIZED(40100, 401, "未登录或登录已过期"),
    FORBIDDEN(40300, 403, "无权访问"),
    NOT_FOUND(40400, 404, "资源不存在"),
    CONFLICT(40900, 409, "状态冲突或资源重复"),
    TOO_MANY_REQUESTS(42900, 429, "操作过于频繁，请稍后再试"),
    INTERNAL_ERROR(50000, 500, "服务器内部错误"),
    TENANT_CONTEXT_MISSING(50001, 500, "租户上下文缺失"),
    SERVICE_UNAVAILABLE(50300, 503, "服务暂时不可用，请稍后重试");

    private final int code;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int code, int httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int getCode() {
        return code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
