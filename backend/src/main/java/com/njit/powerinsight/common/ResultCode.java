package com.njit.powerinsight.common;

import lombok.Getter;

/**
 * 业务状态码枚举。
 *
 * <p>每个状态码同时携带对应的 HTTP 状态，便于 REST 语义化返回
 * （此前统一返回 HTTP 200，导致前端/网关无法基于状态码判断成败）。
 */
@Getter
public enum ResultCode {

    SUCCESS(0, "success", 200),
    PARAM_ERROR(400, "参数错误", 400),
    /** 未认证：未登录或令牌无效/过期 */
    UNAUTHORIZED(401, "未登录或会话已过期", 401),
    /** 已登录但角色权限不足 */
    FORBIDDEN(403, "权限不足", 403),
    NOT_FOUND(404, "资源不存在", 404),
    /** 状态机冲突：当前状态不允许执行该操作（如已闭环工单再流转） */
    CONFLICT(409, "当前状态不允许该操作", 409),
    TOO_MANY_REQUESTS(429, "请求过于频繁", 429),
    /** 需要 TOTP 动态验证码；业务码单独区分，HTTP 使用 428 */
    MFA_REQUIRED(4281, "需要动态验证码", 428),
    /** 连续失败后需要人机验证；不参与密码失败计数，避免攻击者锁死账号 */
    CAPTCHA_REQUIRED(4282, "需要人机验证", 428),
    BUSINESS_ERROR(500, "业务处理失败", 500),
    AI_SERVICE_UNAVAILABLE(503, "AI 服务暂不可用", 503);

    /** 业务状态码（body.code） */
    private final int code;

    /** 提示信息 */
    private final String message;

    /** 对应的 HTTP 状态码 */
    private final int httpStatus;

    ResultCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    /** 按业务码反查枚举，未知时按系统错误处理。 */
    public static ResultCode fromCode(int code) {
        for (ResultCode rc : values()) {
            if (rc.code == code) {
                return rc;
            }
        }
        return BUSINESS_ERROR;
    }

    /** 按业务码映射 HTTP 状态。 */
    public static int httpStatusOf(int code) {
        return fromCode(code).httpStatus;
    }
}