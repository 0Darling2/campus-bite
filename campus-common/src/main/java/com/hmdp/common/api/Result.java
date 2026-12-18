package com.hmdp.common.api;

import java.io.Serializable;

/**
 * 统一响应包络（与旧单体 DTO.Result 字段完全一致，前端无需改动）。
 * <p>
 * JSON 形态：{"success":true,"errorMsg":null,"data":...,"total":null}
 * 说明：HTTP 状态码与包络是两套信息——业务失败通常返回 HTTP 200 + success=false，
 * 网关/拦截器层拒绝则使用 401/403/429 等真实状态码 + 同样的包络，方便前端统一判断。
 */
public class Result<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 业务是否成功 */
    private Boolean success;
    /** 失败原因（中文，可直接展示给用户）；成功时为 null */
    private String errorMsg;
    /** 业务数据 */
    private T data;
    /** 分页总数（列表接口使用，其他情况为 null） */
    private Long total;

    public Result() {
    }

    public Result(Boolean success, String errorMsg, T data, Long total) {
        this.success = success;
        this.errorMsg = errorMsg;
        this.data = data;
        this.total = total;
    }

    public static <T> Result<T> ok() {
        return new Result<>(true, null, null, null);
    }

    public static <T> Result<T> ok(T data) {
        return new Result<>(true, null, data, null);
    }

    public static <T> Result<T> ok(T data, Long total) {
        return new Result<>(true, null, data, total);
    }

    public static <T> Result<T> fail(String errorMsg) {
        return new Result<>(false, errorMsg, null, null);
    }

    public Boolean getSuccess() {
        return success;
    }

    public void setSuccess(Boolean success) {
        this.success = success;
    }

    public String getErrorMsg() {
        return errorMsg;
    }

    public void setErrorMsg(String errorMsg) {
        this.errorMsg = errorMsg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }
}
