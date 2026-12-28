package com.invox.invoice.service;

import com.invox.security.CorrelationIdFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.UUID;

@Slf4j
@Service
public class TenantCurrencyLockClient {

    private static final String HEADER_APIM_ASSERTION = "X-JWT-Assertion";
    private static final String HEADER_WORKSPACE_TOKEN = "X-Workspace-Token";

    private final String tenantServiceUrl;
    private final RestClient restClient;

    public TenantCurrencyLockClient(
            @Value("${invox.services.tenant-url:http://localhost:8081}") String tenantServiceUrl,
            @Value("${invox.services.tenant-connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${invox.services.tenant-read-timeout-ms:2000}") int readTimeoutMs
    ) {
        this.tenantServiceUrl = normalizeBaseUrl(tenantServiceUrl);
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Best-effort notification to tenant-service to lock the workspace currency after issuing an invoice.
     * Failures are logged as warnings and never fail or roll back the issued invoice.
     */
    public void lockCurrencyBestEffort(
            UUID invoiceId,
            UUID tenantId,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
        if (tenantServiceUrl.isEmpty()) {
            log.debug("Skipping currency-lock call for invoiceId={} because tenant-url is blank", invoiceId);
            return;
        }
        try {
            RestClient.RequestBodySpec request = restClient.post()
                    .uri(tenantServiceUrl + "/api/v1/tenants/current/currency-lock");
            if (hasText(apimAssertion)) {
                request.header(HEADER_APIM_ASSERTION, apimAssertion);
            }
            if (hasText(workspaceToken)) {
                request.header(HEADER_WORKSPACE_TOKEN, workspaceToken);
            }
            if (hasText(correlationId)) {
                request.header(CorrelationIdFilter.HEADER, correlationId);
            }
            request.retrieve().toBodilessEntity();
            log.debug("Currency lock notified for tenantId={} invoiceId={} correlationId={}",
                    tenantId, invoiceId, correlationId);
        } catch (Exception ex) {
            log.warn("Best-effort currency-lock call failed for tenantId={} invoiceId={} correlationId={} url={}: {}",
                    tenantId, invoiceId, correlationId, tenantServiceUrl, ex.getMessage());
        }
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
