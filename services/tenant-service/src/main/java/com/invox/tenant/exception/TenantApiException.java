package com.invox.tenant.exception;

import org.springframework.http.HttpStatus;

public class TenantApiException extends RuntimeException {

    private final HttpStatus status;

    public TenantApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
