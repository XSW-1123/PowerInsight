package com.njit.powerinsight.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 全局异常处理器：统一异常出口，避免堆栈直接暴露给前端。
 *
 * <p>按业务码映射 HTTP 状态码，使客户端可基于状态码做统一处理。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusiness(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        return ResponseEntity.status(ResultCode.httpStatusOf(e.getCode()))
                .body(Result.fail(e.getCode(), e.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    public ResponseEntity<Result<Void>> handleValid(BindException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String msg = fieldError == null ? "参数校验失败" : fieldError.getDefaultMessage();
        log.warn("参数校验失败: {}", msg);
        return ResponseEntity.status(ResultCode.PARAM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), msg));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少请求参数: {}", e.getParameterName());
        return ResponseEntity.status(ResultCode.PARAM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), "缺少参数：" + e.getParameterName()));
    }

    /** 请求参数类型不匹配（如 ?days=abc），此前落入兜底 500「系统繁忙」。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        Class<?> required = e.getRequiredType();
        String expect = required == null ? "指定类型" : required.getSimpleName();
        String msg = "参数 " + e.getName() + " 类型错误，应为 " + expect;
        log.warn("参数类型不匹配: {}", msg);
        return ResponseEntity.status(ResultCode.PARAM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), msg));
    }

    /** 请求体不可解析（非法 JSON / 类型错乱），同样应归为 400 而非 500。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return ResponseEntity.status(ResultCode.PARAM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), "请求体格式错误，请检查 JSON 字段类型"));
    }

    /** 库表约束冲突（字段超长 / 唯一键重复），给用户可理解的提示而非「系统繁忙」。 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Result<Void>> handleDataIntegrity(DataIntegrityViolationException e) {
        log.warn("数据约束冲突: {}", e.getMostSpecificCause().getMessage());
        String msg = e.getMostSpecificCause().getMessage() != null
                && e.getMostSpecificCause().getMessage().contains("Duplicate")
                ? "记录已存在（编号重复），请刷新后重试"
                : "字段内容超出长度限制或违反唯一性约束，请检查后重试";
        return ResponseEntity.status(ResultCode.PARAM_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), msg));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleOther(Exception e) {
        log.error("系统异常", e);
        return ResponseEntity.status(ResultCode.BUSINESS_ERROR.getHttpStatus())
                .body(Result.fail(ResultCode.BUSINESS_ERROR.getCode(), "系统繁忙，请稍后重试"));
    }
}