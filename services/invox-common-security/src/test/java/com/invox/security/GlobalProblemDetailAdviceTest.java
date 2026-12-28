package com.invox.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalProblemDetailAdviceTest {

    private final GlobalProblemDetailAdvice advice = new GlobalProblemDetailAdvice();
    private final OptimisticLockingProblemDetailAdvice optimisticAdvice = new OptimisticLockingProblemDetailAdvice();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void handlesAccessDeniedAs403WithCorrelationId() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-403");

        ResponseEntity<ProblemDetail> response = advice.handleAccessDenied(new AccessDeniedException("secret rule"));

        assertProblem(response, HttpStatus.FORBIDDEN, "Access denied", "corr-403");
        assertThat(response.getBody().getDetail()).doesNotContain("secret rule");
    }

    @Test
    void handlesValidationFailureAs400WithFieldErrorMap() throws Exception {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-400-val");
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "invoice");
        bindingResult.addError(new FieldError("invoice", "currency", "must be ISO-4217"));
        bindingResult.addError(new FieldError("invoice", "amount", "must be positive"));
        Method method = GlobalProblemDetailAdviceTest.class.getDeclaredMethod("dummyTarget", String.class);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(new MethodParameter(method, 0), bindingResult);

        ResponseEntity<ProblemDetail> response = advice.handleValidation(ex);

        assertProblem(response, HttpStatus.BAD_REQUEST, "Validation failed", "corr-400-val");
        @SuppressWarnings("unchecked")
        Map<String, String> errors = (Map<String, String>) response.getBody().getProperties().get("errors");
        assertThat(errors)
                .containsEntry("currency", "must be ISO-4217")
                .containsEntry("amount", "must be positive");
    }

    @Test
    void handlesIllegalArgumentAs400() {
        ResponseEntity<ProblemDetail> response = advice.handleIllegalArgument(new IllegalArgumentException("Bad currency"));

        assertProblem(response, HttpStatus.BAD_REQUEST, "Bad currency", null);
    }

    @Test
    void handlesOptimisticLockingFailureAs409() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-409");

        ResponseEntity<ProblemDetail> response = optimisticAdvice.handleOptimisticLocking(
                new ObjectOptimisticLockingFailureException("Invoice", "inv-1")
        );

        assertProblem(response, HttpStatus.CONFLICT, "The resource was modified concurrently. Please retry.", "corr-409");
    }

    @Test
    void handlesUnexpectedExceptionAs500WithoutLeakingDetails() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-500");

        ResponseEntity<ProblemDetail> response = advice.handleUnexpected(
                new RuntimeException("SELECT * FROM secrets WHERE password = 'xyz'")
        );

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", "corr-500");
        assertThat(response.getBody().getDetail()).doesNotContain("SELECT").doesNotContain("secrets");
    }

    private void assertProblem(
            ResponseEntity<ProblemDetail> response,
            HttpStatus expectedStatus,
            String expectedDetail,
            String expectedCorrelationId
    ) {
        assertThat(response.getStatusCode()).isEqualTo(expectedStatus);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ProblemDetail body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getStatus()).isEqualTo(expectedStatus.value());
        assertThat(body.getTitle()).isEqualTo(expectedStatus.getReasonPhrase());
        assertThat(body.getDetail()).isEqualTo(expectedDetail);
        if (expectedCorrelationId != null) {
            assertThat(body.getProperties()).containsEntry(CorrelationIdFilter.MDC_KEY, expectedCorrelationId);
        } else {
            assertThat(body.getProperties()).isNullOrEmpty();
        }
    }

    @SuppressWarnings("unused")
    private void dummyTarget(String value) {
    }
}
