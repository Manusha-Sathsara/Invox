package com.invox.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Companion advice activated only when {@code spring-orm} is on the classpath,
 * mapping optimistic locking conflicts to HTTP 409 ProblemDetail responses before
 * {@link GlobalProblemDetailAdvice}'s catch-all exception handler runs.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@ConditionalOnClass(name = "org.springframework.orm.ObjectOptimisticLockingFailureException")
public class OptimisticLockingProblemDetailAdvice {

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLocking(ObjectOptimisticLockingFailureException ex) {
        return GlobalProblemDetailAdvice.problemResponse(
                HttpStatus.CONFLICT,
                "The resource was modified concurrently. Please retry."
        );
    }
}
