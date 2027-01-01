package com.invox.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.security.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class TenantReadClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void resolvesAuthoritativeWorkspaceNameFromTenantService() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://tenant-service.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        TenantReadClient client = new TenantReadClient(builder.build(), objectMapper, true);

        server.expect(requestTo("http://tenant-service.test/api/v1/tenants/current"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(InvoiceReadClient.HEADER_APIM_ASSERTION, "apim-jwt"))
                .andExpect(header(InvoiceReadClient.HEADER_WORKSPACE_TOKEN, "ws-jwt"))
                .andExpect(header(CorrelationIdFilter.HEADER, "corr-123"))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"11111111-1111-4111-8111-111111111111\",\"name\":\"Acme Studio\",\"slug\":\"acme\"}"));

        Optional<String> name = client.resolveWorkspaceName("apim-jwt", "ws-jwt", "corr-123");

        assertThat(name).contains("Acme Studio");
        server.verify();
    }

    @Test
    void returnsEmptyGracefullyOn403Or500OrTimeoutOrDisabled() {
        // 1. Disabled client (blank tenant-url) never performs HTTP call
        TenantReadClient disabled = new TenantReadClient(null, objectMapper, false);
        assertThat(disabled.resolveWorkspaceName("apim", "ws", "corr")).isEmpty();

        // 2. 403 Forbidden falls back cleanly
        RestClient.Builder b403 = RestClient.builder().baseUrl("http://tenant-service.test");
        MockRestServiceServer s403 = MockRestServiceServer.bindTo(b403).build();
        s403.expect(requestTo("http://tenant-service.test/api/v1/tenants/current"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThat(new TenantReadClient(b403.build(), objectMapper, true)
                .resolveWorkspaceName("apim", "ws", "corr")).isEmpty();
        s403.verify();

        // 3. 500 Server Error falls back cleanly
        RestClient.Builder b500 = RestClient.builder().baseUrl("http://tenant-service.test");
        MockRestServiceServer s500 = MockRestServiceServer.bindTo(b500).build();
        s500.expect(requestTo("http://tenant-service.test/api/v1/tenants/current"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThat(new TenantReadClient(b500.build(), objectMapper, true)
                .resolveWorkspaceName("apim", "ws", "corr")).isEmpty();
        s500.verify();

        // 4. Connection timeout / I/O failure falls back cleanly
        RestClient.Builder bTimeout = RestClient.builder()
                .baseUrl("http://tenant-service.test")
                .requestInterceptor((req, body, exec) -> {
                    throw new ResourceAccessException("Read timed out");
                });
        assertThat(new TenantReadClient(bTimeout.build(), objectMapper, true)
                .resolveWorkspaceName("apim", "ws", "corr")).isEmpty();
    }
}
