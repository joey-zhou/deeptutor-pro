package io.github.joeyzhou.deeptutor.common;

import org.springframework.http.HttpStatus;

public class BizException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Object details;

    public BizException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public BizException(HttpStatus status, String code, String message, Object details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Object getDetails() {
        return details;
    }

    public static BizException badRequest(String code, String message) {
        return new BizException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static BizException unauthorized(String code, String message) {
        return new BizException(HttpStatus.UNAUTHORIZED, code, message);
    }

    public static BizException forbidden(String code, String message) {
        return new BizException(HttpStatus.FORBIDDEN, code, message);
    }

    public static BizException notFound(String code, String message) {
        return new BizException(HttpStatus.NOT_FOUND, code, message);
    }

    public static BizException tooManyRequests(String code, String message, Object details) {
        return new BizException(HttpStatus.TOO_MANY_REQUESTS, code, message, details);
    }
}
