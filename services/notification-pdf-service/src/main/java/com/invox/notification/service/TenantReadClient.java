package com.invox.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.config.RestClientConfig;
import com.invox.security.CorrelationIdFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;

/**
 * Fault-tolerant client resolving the authoritative workspace display name from {@code tenant-service}
 * using the caller's live dual tokens ({@code GET /api/v1/tenants/current}, allowed for all workspace roles
 * via {@code members:read}). Every failure mode returns {@link Optional#empty()} so a slow or unreachable
 * {@code tenant-service} never blocks invoice emailing or PDF generation.
 */
@Slf4j
@Service
public class TenantReadClient {

    private final RestClient tenantRestClient;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    @Autowired
    public TenantReadClient(
            ObjectMapper objectMapper,
            @Value("${invox.services.tenant-url:http://localhost:8081}") String tenantServiceUrl,
            @Value("${invox.services.tenant-connect-timeout-ms:1000}") int connectTimeoutMs,
            @Value("${invox.services.tenant-read-timeout-ms:2000}") int readTimeoutMs
    ) {
        this.objectMapper = objectMapper;
        String normalized = RestClientConfig.normalizeBaseUrl(tenantServiceUrl);
        if (normalized.isEmpty()) {
            this.tenantRestClient = null;
            this.enabled = false;
        } else {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Duration.ofMillis(Math.max(250, connectTimeoutMs)));
            requestFactory.setReadTimeout(Duration.ofMillis(Math.max(250, readTimeoutMs)));
            this.tenantRestClient = RestClient.builder()
                    .baseUrl(normalized)
                    .requestFactory(requestFactory)
                    .build();
            this.enabled = true;
        }
    }

    TenantReadClient(RestClient tenantRestClient, ObjectMapper objectMapper, boolean enabled) {
        this.tenantRestClient = tenantRestClient;
        this.objectMapper = objectMapper;
        this.enabled = enabled && tenantRestClient != null;
    }

    public Optional<String> resolveWorkspaceName(String apimAssertion, String workspaceToken, String correlationId) {
        if (!enabled || tenantRestClient == null) {
            return Optional.empty();
        }
        try {
            RestClient.RequestHeadersSpec<?> request = tenantRestClient.get()
                    .uri("/api/v1/tenants/current");
            if (hasText(apimAssertion)) {
                request.header(InvoiceReadClient.HEADER_APIM_ASSERTION, apimAssertion);
            }
            if (hasText(workspaceToken)) {
                request.header(InvoiceReadClient.HEADER_WORKSPACE_TOKEN, workspaceToken);
            }
            if (hasText(correlationId)) {
                request.header(CorrelationIdFilter.HEADER, correlationId);
            }
            String rawJson = request.retrieve().body(String.class);
            if (!hasText(rawJson)) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(rawJson);
            String name = root.path("name").asText("").trim();
            return name.isEmpty() ? Optional.empty() : Optional.of(name);
        } catch (Exception ex) {
            log.warn("Could not resolve authoritative workspace name from tenant-service [correlationId={}]: {}",
                    correlationId, ex.getMessage());
            return Optional.empty();
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
