package com.invox.tenant.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an invitation has passed its expiration timestamp.
 * Separated so {@code @Transactional(noRollbackFor = InvitationExpiredException.class)}
 * can persist the {@code EXPIRED} status transition without suppressing rollback for other errors.
 */
public class InvitationExpiredException extends TenantApiException {

    public InvitationExpiredException(String message) {
        super(HttpStatus.GONE, message);
    }
}
