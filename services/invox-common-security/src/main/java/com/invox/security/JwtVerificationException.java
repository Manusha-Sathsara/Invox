package com.invox.security;

/**
 * Thrown when an incoming gateway or workspace JWT fails structural, algorithm,
 * signature, issuer, temporal, or subject verification.
 */
public class JwtVerificationException extends RuntimeException {

    public JwtVerificationException(String message) {
        super(message);
    }

    public JwtVerificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
