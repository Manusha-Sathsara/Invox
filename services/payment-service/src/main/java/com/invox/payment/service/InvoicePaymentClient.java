package com.invox.payment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.payment.dto.InvoiceRecordPaymentRequest;
import com.invox.payment.entity.PaymentMethod;
import com.invox.security.CorrelationIdFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoicePaymentClient {

    static final String HEADER_APIM_ASSERTION = "X-JWT-Assertion";
    static final String HEADER_WORKSPACE_TOKEN = "X-Workspace-Token";
    static final String HEADER_IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_ERROR_LENGTH = 500;

    private final RestClient invoiceRestClient;
    private final ObjectMapper objectMapper;

    public SyncResult syncPayment(
            UUID invoiceId,
            BigDecimal amount,
            PaymentMethod method,
            String reference,
            String idempotencyKey,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        InvoiceRecordPaymentRequest payload = new InvoiceRecordPaymentRequest(
                amount,
                method.name(),
                reference
        );

        try {
            RestClient.RequestBodySpec request = invoiceRestClient.post()
                    .uri("/api/v1/invoices/{invoiceId}/record-payment", invoiceId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HEADER_IDEMPOTENCY_KEY, idempotencyKey);

            if (hasText(apimAssertion)) {
                request.header(HEADER_APIM_ASSERTION, apimAssertion);
            }
            if (hasText(workspaceToken)) {
                request.header(HEADER_WORKSPACE_TOKEN, workspaceToken);
            }
            if (hasText(correlationId)) {
                request.header(CorrelationIdFilter.HEADER, correlationId);
            }

            request.body(payload).retrieve().toBodilessEntity();
            log.info("Synced payment with invoice-service invoiceId={} idempotencyKey={} correlationId={}",
                    invoiceId, idempotencyKey, correlationId);
            return new SyncResult.Applied();
        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();
            if (status.value() == HttpStatus.REQUEST_TIMEOUT.value()
                    || status.value() == HttpStatus.TOO_MANY_REQUESTS.value()) {
                String sanitized = sanitizeError("invoice-service returned HTTP " + status.value());
                log.warn("Transient upstream failure syncing payment invoiceId={} status={} correlationId={}",
                        invoiceId, status.value(), correlationId);
                return new SyncResult.TransientFailure(sanitized);
            }
            if (status.is4xxClientError()) {
                ProblemDetail problem = toProblemDetail(status, ex.getResponseBodyAsString());
                log.warn("invoice-service rejected payment invoiceId={} status={} correlationId={} detail={}",
                        invoiceId, status.value(), correlationId, sanitizeError(problem.getDetail()));
                return new SyncResult.ClientRejected(status, problem);
            }
            String sanitized = sanitizeError("invoice-service returned HTTP " + status.value());
            log.warn("Transient upstream failure syncing payment invoiceId={} status={} correlationId={}",
                    invoiceId, status.value(), correlationId);
            return new SyncResult.TransientFailure(sanitized);
        } catch (ResourceAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            String causeType = root != null ? root.getClass().getSimpleName() : ex.getClass().getSimpleName();
            String sanitized = sanitizeError("invoice-service unavailable: " + causeType);
            log.warn("invoice-service unreachable syncing payment invoiceId={} correlationId={} cause={}",
                    invoiceId, correlationId, causeType);
            return new SyncResult.TransientFailure(sanitized);
        } catch (RestClientException ex) {
            String sanitized = sanitizeError("invoice-service communication error: " + ex.getClass().getSimpleName());
            log.warn("Unexpected RestClient failure syncing payment invoiceId={} correlationId={} type={}",
                    invoiceId, correlationId, ex.getClass().getSimpleName());
            return new SyncResult.TransientFailure(sanitized);
        }
    }

    private ProblemDetail toProblemDetail(HttpStatusCode status, String responseBody) {
        HttpStatus resolved = HttpStatus.resolve(status.value());
        String defaultTitle = resolved != null ? resolved.getReasonPhrase() : "Client Error";
        String defaultDetail = "Invoice service rejected the payment (HTTP " + status.value() + ")";

        if (!hasText(responseBody)) {
            ProblemDetail fallback = ProblemDetail.forStatusAndDetail(status, defaultDetail);
            fallback.setTitle(defaultTitle);
            return fallback;
        }

        try {
            JsonNode root = objectMapper.readTree(responseBody);
            if (root != null && root.isObject()) {
                String detail = root.hasNonNull("detail") ? sanitizeError(root.get("detail").asText()) : defaultDetail;
                String title = root.hasNonNull("title") ? sanitizeError(root.get("title").asText()) : defaultTitle;
                ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
                problem.setTitle(title);
                if (root.has("errors") && root.get("errors").isObject()) {
                    problem.setProperty("errors", objectMapper.convertValue(root.get("errors"), Object.class));
                }
                return problem;
            }
        } catch (Exception ignored) {
            // Fall through to safe sanitized fallback if upstream body is not JSON.
        }

        ProblemDetail fallback = ProblemDetail.forStatusAndDetail(status, defaultDetail);
        fallback.setTitle(defaultTitle);
        return fallback;
    }

    public static String sanitizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Upstream sync error";
        }
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (cleaned.length() > MAX_ERROR_LENGTH) {
            return cleaned.substring(0, MAX_ERROR_LENGTH);
        }
        return cleaned;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public sealed interface SyncResult permits SyncResult.Applied, SyncResult.ClientRejected, SyncResult.TransientFailure {
        record Applied() implements SyncResult {
        }

        record ClientRejected(HttpStatusCode status, ProblemDetail problemDetail) implements SyncResult {
        }

        record TransientFailure(String sanitizedError) implements SyncResult {
        }
    }
}
