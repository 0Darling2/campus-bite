package com.hmdp.common.web;

import com.hmdp.common.api.Result;
import com.hmdp.common.error.BusinessException;
import com.hmdp.common.error.ErrorCode;
import com.hmdp.common.tenant.TenantContextMissingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import javax.validation.ConstraintViolationException;

/**
 * 全局异常处理：把不同类型的异常翻译成“真实 HTTP 状态码 + 统一 Result 包络”，
 * 不把异常堆栈返回给前端（堆栈只写日志）。
 */
@RestControllerAdvice
public class GlobalExceptionAdvice {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionAdvice.class);

    /** 主动抛出的业务异常：使用异常自带的错误码和 HTTP 状态。 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        log.warn("业务异常 code={} msg={}", code.getCode(), e.getMessage());
        return ResponseEntity.status(code.getHttpStatus()).body(Result.fail(e.getMessage()));
    }

    /**
     * 租户上下文缺失（fail-closed）：这是服务端 bug 或越权尝试，必须 500 拒绝，
     * 绝不能把没有租户过滤的数据返回出去。
     */
    @ExceptionHandler(TenantContextMissingException.class)
    public ResponseEntity<Result<Void>> handleTenantContextMissing(TenantContextMissingException e) {
        log.error("租户上下文缺失(fail-closed): {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail("租户上下文缺失，请求被拒绝"));
    }

    /** 请求参数问题统一 400，不返回具体内部细节。 */
    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            BindException.class,
            ConstraintViolationException.class,
            IllegalArgumentException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<Result<Void>> handleBadRequest(Exception e) {
        log.warn("请求参数错误: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail("请求参数错误"));
    }

    /** 兜底：未预期的运行时异常统一 500，日志里保留堆栈方便排查。 */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Result<Void>> handleRuntimeException(RuntimeException e) {
        log.error(e.toString(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail("服务器异常"));
    }
}
