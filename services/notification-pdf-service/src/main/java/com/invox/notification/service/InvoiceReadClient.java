package com.invox.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.exception.ResourceNotFoundException;
import com.invox.notification.exception.UpstreamClientException;
import com.invox.security.CorrelationIdFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceReadClient {

    public static final String HEADER_APIM_ASSERTION = "X-JWT-Assertion";
    public static final String HEADER_WORKSPACE_TOKEN = "X-Workspace-Token";
    private static final int MAX_ERROR_LENGTH = 500;

    private final RestClient invoiceRestClient;
    private final ObjectMapper objectMapper;

    public InvoiceSnapshot fetchInvoice(
            UUID invoiceId,
            UUID expectedTenantId,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        try {
            RestClient.RequestHeadersSpec<?> request = invoiceRestClient.get()
                    .uri("/api/v1/invoices/{invoiceId}", invoiceId);

            if (hasText(apimAssertion)) {
                request.header(HEADER_APIM_ASSERTION, apimAssertion);
            }
            if (hasText(workspaceToken)) {
                request.header(HEADER_WORKSPACE_TOKEN, workspaceToken);
            }
            if (hasText(correlationId)) {
                request.header(CorrelationIdFilter.HEADER, correlationId);
            }

            String rawJson = request.retrieve().body(String.class);
            if (!hasText(rawJson)) {
                throw badGateway("Invoice service returned an empty response");
            }
            InvoiceSnapshot snapshot = objectMapper.readValue(rawJson, InvoiceSnapshot.class);
            if (snapshot == null) {
                throw badGateway("Invoice service returned an invalid payload");
            }
            if (snapshot.getTenantId() != null && !snapshot.getTenantId().equals(expectedTenantId)) {
                log.warn("Blocked cross-tenant invoice payload invoiceId={} expectedTenant={} actualTenant={} correlationId={}",
                        invoiceId, expectedTenantId, snapshot.getTenantId(), correlationId);
                throw new ResourceNotFoundException("Invoice not found");
            }
            if (snapshot.getId() != null && !snapshot.getId().equals(invoiceId)) {
                throw badGateway("Invoice service returned mismatched invoice identifier");
            }
            if (snapshot.getId() == null) {
                snapshot.setId(invoiceId);
            }
            if (snapshot.getTenantId() == null) {
                snapshot.setTenantId(expectedTenantId);
            }
            if (snapshot.getVersion() == null) {
                throw badGateway("Invoice service response is missing invoice version");
            }
            return snapshot;
        } catch (ResourceNotFoundException | UpstreamClientException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();
            if (status.value() == HttpStatus.NOT_FOUND.value()) {
                throw new ResourceNotFoundException("Invoice not found");
            }
            if (status.value() == HttpStatus.UNAUTHORIZED.value()
                    || status.value() == HttpStatus.FORBIDDEN.value()) {
                ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                        status,
                        "Invoice service denied access (HTTP " + status.value() + ")"
                );
                problem.setTitle(status.value() == 401 ? "Unauthorized" : "Forbidden");
                throw new UpstreamClientException(status, problem);
            }
            log.warn("Upstream failure fetching invoice invoiceId={} status={} correlationId={}",
                    invoiceId, status.value(), correlationId);
            throw badGateway("Invoice service returned HTTP " + status.value());
        } catch (ResourceAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            String causeType = root != null ? root.getClass().getSimpleName() : ex.getClass().getSimpleName();
            log.warn("Invoice service unreachable invoiceId={} correlationId={} cause={}",
                    invoiceId, correlationId, causeType);
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Invoice service unavailable: " + sanitize(causeType)
            );
            problem.setTitle("Service Unavailable");
            throw new UpstreamClientException(HttpStatus.SERVICE_UNAVAILABLE, problem);
        } catch (RestClientException ex) {
            log.warn("Unexpected RestClient error fetching invoice invoiceId={} correlationId={} type={}",
                    invoiceId, correlationId, ex.getClass().getSimpleName());
            throw badGateway("Invoice service communication error");
        } catch (Exception ex) {
            log.warn("Failed to deserialize invoice response invoiceId={} correlationId={} type={}",
                    invoiceId, correlationId, ex.getClass().getSimpleName());
            throw badGateway("Invoice service returned an unreadable response");
        }
    }

    private static UpstreamClientException badGateway(String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, sanitize(detail));
        problem.setTitle("Bad Gateway");
        return new UpstreamClientException(HttpStatus.BAD_GATEWAY, problem);
    }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Upstream error";
        }
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        return cleaned.length() <= MAX_ERROR_LENGTH ? cleaned : cleaned.substring(0, MAX_ERROR_LENGTH);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
