package com.invox.tenant.exception;

import org.springframework.http.HttpStatus;

public class TenantApiException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    public TenantApiException(HttpStatus status, String message) {
        this(status, message, null);
    }

    public TenantApiException(HttpStatus status, String message, String errorCode) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
