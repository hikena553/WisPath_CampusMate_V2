package com.mian02.campus.common.exception;

import lombok.Getter;

/**
 * 业务异常：携带 HTTP 状态码与中文 detail，统一由全局异常处理器转成
 * FastAPI 风格的 {"detail": "..."} 响应体，保证前端（读取 detail）兼容。
 */
@Getter
public class BizException extends RuntimeException {

    private final int status;

    public BizException(int status, String detail) {
        super(detail);
        this.status = status;
    }

    public static BizException badRequest(String detail) {
        return new BizException(400, detail);
    }

    public static BizException unauthorized(String detail) {
        return new BizException(401, detail);
    }

    public static BizException forbidden(String detail) {
        return new BizException(403, detail);
    }

    public static BizException notFound(String detail) {
        return new BizException(404, detail);
    }

    public static BizException conflict(String detail) {
        return new BizException(409, detail);
    }

    public static BizException unprocessable(String detail) {
        return new BizException(422, detail);
    }

    public static BizException tooManyRequests(String detail) {
        return new BizException(429, detail);
    }
}
