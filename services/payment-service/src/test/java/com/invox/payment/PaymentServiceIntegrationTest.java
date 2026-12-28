package com.invox.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.payment.dto.PaymentResponse;
import com.invox.payment.entity.PaymentMethod;
import com.invox.payment.entity.PaymentStatus;
import com.invox.payment.service.PaymentPersistenceService;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentServiceIntegrationTest {

    private static final String INVOICE_SERVICE_URL = "http://invoice-service.test";
    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair WORKSPACE_KEY_PAIR = generateRsaKeyPair();

    private static final UUID TENANT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TENANT_2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID NIL_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @TestConfiguration
    static class MockInvoiceClientConfig {

        @Bean
        RestClient.Builder testInvoiceRestClientBuilder() {
            return RestClient.builder().baseUrl(INVOICE_SERVICE_URL);
        }

        @Bean
        MockRestServiceServer mockInvoiceServer(
                @Qualifier("testInvoiceRestClientBuilder") RestClient.Builder builder
        ) {
            return MockRestServiceServer.bindTo(builder).build();
        }

        @Bean
        @Primary
        RestClient testInvoiceRestClient(
                @Qualifier("testInvoiceRestClientBuilder") RestClient.Builder builder,
                MockRestServiceServer mockInvoiceServer
        ) {
            return builder.build();
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("invox.security.apim-assertion.issuer", () -> APIM_ISSUER);
        registry.add("invox.security.apim-assertion.public-key-pem", () -> toPem(APIM_KEY_PAIR));
        registry.add("invox.security.workspace-token.issuer", () -> WORKSPACE_ISSUER);
        registry.add("invox.security.workspace-token.public-key-pem", () -> toPem(WORKSPACE_KEY_PAIR));
        registry.add("invox.services.invoice-url", () -> INVOICE_SERVICE_URL);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockRestServiceServer mockServer;

    @Autowired
    private PaymentPersistenceService persistenceService;

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("DELETE FROM payment.payments");
        mockServer.reset();
    }

    @Test
    void happyPathForwardsDualTokensIdempotencyKeyCorrelationIdAndMatchesInvoiceContract() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String idempotencyKey = "pay-happy-001";
        String correlationId = "corr-happy-001";
        LocalDate paymentDate = LocalDate.of(2026, 12, 20);

        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(MockRestRequestMatchers.header("X-JWT-Assertion", apim))
                .andExpect(MockRestRequestMatchers.header("X-Workspace-Token", ws))
                .andExpect(MockRestRequestMatchers.header("Idempotency-Key", idempotencyKey))
                .andExpect(MockRestRequestMatchers.header("X-Correlation-Id", correlationId))
                .andExpect(headerDoesNotExist("X-Tenant-Id"))
                .andExpect(MockRestRequestMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(MockRestRequestMatchers.jsonPath("$.amount").value(125.5))
                .andExpect(MockRestRequestMatchers.jsonPath("$.paymentMethod").value("BANK_TRANSFER"))
                .andExpect(MockRestRequestMatchers.jsonPath("$.transactionRef").value("WIRE-9988"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        Map<String, Object> payload = paymentPayload(
                invoiceId, new BigDecimal("125.50"), PaymentMethod.BANK_TRANSFER, "WIRE-9988", paymentDate, "Invoice partial"
        );

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", idempotencyKey)
                        .header("X-Correlation-Id", correlationId)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("X-Correlation-Id", correlationId))
                .andExpect(jsonPath("$.tenantId").value(TENANT_1.toString()))
                .andExpect(jsonPath("$.invoiceId").value(invoiceId.toString()))
                .andExpect(jsonPath("$.idempotencyKey").value(idempotencyKey))
                .andExpect(jsonPath("$.amount").value(125.5))
                .andExpect(jsonPath("$.method").value("BANK_TRANSFER"))
                .andExpect(jsonPath("$.reference").value("WIRE-9988"))
                .andExpect(jsonPath("$.paymentDate").value("2026-12-20"))
                .andExpect(jsonPath("$.notes").value("Invoice partial"))
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(1))
                .andExpect(jsonPath("$.lastSyncError").isEmpty())
                .andExpect(jsonPath("$.createdBySub").value("acct-1"))
                .andExpect(jsonPath("$.version").value(0));

        mockServer.verify();
    }

    @Test
    void missingBlankOrInvalidIdempotencyKeyReturns400() throws Exception {
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String body = objectMapper.writeValueAsString(paymentPayload(
                UUID.randomUUID(), new BigDecimal("50.00"), PaymentMethod.CARD, "REF-1", LocalDate.now(), null
        ));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "k".repeat(129))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(countPayments()).isZero();
        mockServer.verify();
    }

    @Test
    void duplicateIdempotencyKeyReplaysWithoutSecondCallAndDifferentHashReturns409() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String key = "pay-dup-001";
        LocalDate date = LocalDate.of(2026, 12, 21);

        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        Map<String, Object> first = paymentPayload(
                invoiceId, new BigDecimal("100.00"), PaymentMethod.CARD, "CH-1", date, "Same payload"
        );
        MvcResult created = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(first)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andReturn();
        String paymentId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        // Equivalent numeric scale (100 vs 100.00) replays existing APPLIED row with zero second HTTP call.
        Map<String, Object> replay = paymentPayload(
                invoiceId, new BigDecimal("100"), PaymentMethod.CARD, "CH-1", date, "Same payload"
        );
        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(replay)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(paymentId))
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(1));

        // Different payload with same Idempotency-Key -> 409 Conflict.
        Map<String, Object> mutated = paymentPayload(
                invoiceId, new BigDecimal("101.00"), PaymentMethod.CARD, "CH-1", date, "Same payload"
        );
        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mutated)))
                .andExpect(status().isConflict())
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(countPayments()).isEqualTo(1);
        mockServer.verify();
    }

    @Test
    void upstream4xxPropagatesProblemDetailWithoutPersistingRow() throws Exception {
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);

        assertUpstream4xx(apim, ws, HttpStatus.BAD_REQUEST, "Overpayment not allowed", "k-400");
        assertUpstream4xx(apim, ws, HttpStatus.CONFLICT, "Payments cannot be recorded on a VOID invoice", "k-409");
        assertUpstream4xx(apim, ws, HttpStatus.NOT_FOUND, "Invoice not found", "k-404");

        assertThat(countPayments()).isZero();
        mockServer.verify();
    }

    @Test
    void upstream503PersistsPendingSyncReturns202AndRetrySyncTransitionsToApplied() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String key = "pay-retry-001";
        String corr1 = "corr-503-1";
        String corr2 = "corr-503-2";
        String corr3 = "corr-200-3";

        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(MockRestRequestMatchers.header("Idempotency-Key", key))
                .andExpect(MockRestRequestMatchers.header("X-Correlation-Id", corr1))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"detail\":\"Service temporarily down\"}"));

        Map<String, Object> payload = paymentPayload(
                invoiceId, new BigDecimal("75.00"), PaymentMethod.CASH, "CASH-42", LocalDate.of(2026, 12, 22), "Counter payment"
        );
        MvcResult pendingResult = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", key)
                        .header("X-Correlation-Id", corr1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(1))
                .andExpect(jsonPath("$.lastSyncError", containsString("503")))
                .andExpect(jsonPath("$.lastSyncError", not(containsString(apim))))
                .andExpect(jsonPath("$.lastSyncError", not(containsString(ws))))
                .andReturn();
        String paymentId = objectMapper.readTree(pendingResult.getResponse().getContentAsString()).get("id").asText();

        // Retry still hitting 503 stays PENDING_SYNC and increments syncAttempts.
        mockServer.verify();
        mockServer.reset();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(MockRestRequestMatchers.header("X-JWT-Assertion", apim))
                .andExpect(MockRestRequestMatchers.header("X-Workspace-Token", ws))
                .andExpect(MockRestRequestMatchers.header("Idempotency-Key", key))
                .andExpect(MockRestRequestMatchers.header("X-Correlation-Id", corr2))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("X-Correlation-Id", corr2))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(2));

        // Retry succeeds -> transitions to APPLIED, clears lastSyncError.
        mockServer.verify();
        mockServer.reset();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(MockRestRequestMatchers.header("X-JWT-Assertion", apim))
                .andExpect(MockRestRequestMatchers.header("X-Workspace-Token", ws))
                .andExpect(MockRestRequestMatchers.header("Idempotency-Key", key))
                .andExpect(MockRestRequestMatchers.header("X-Correlation-Id", corr3))
                .andExpect(MockRestRequestMatchers.jsonPath("$.amount").value(75.0))
                .andExpect(MockRestRequestMatchers.jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(MockRestRequestMatchers.jsonPath("$.transactionRef").value("CASH-42"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("X-Correlation-Id", corr3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(3))
                .andExpect(jsonPath("$.lastSyncError").isEmpty());

        // Retrying an already APPLIED payment -> 409 Conflict with zero upstream call.
        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict())
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockServer.verify();
    }

    @Test
    void networkFailureReplayedViaPostAnd4xxOnPendingRetryMarksFailed() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);

        // 1. Timeout -> PENDING_SYNC (202), then replaying POST with same key succeeds (200 APPLIED).
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andRespond(withException(new IOException("Connection timed out")));
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        Map<String, Object> payload = paymentPayload(
                invoiceId, new BigDecimal("20.00"), PaymentMethod.CHECK, "CHK-1", LocalDate.of(2026, 12, 23), null
        );
        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-timeout-replay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.lastSyncError", containsString("unavailable")));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-timeout-replay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(2));

        // 2. PENDING_SYNC rejected with 409 on retry -> commits status=FAILED and propagates 409.
        mockServer.verify();
        mockServer.reset();
        UUID invoiceId2 = UUID.randomUUID();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId2 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId2 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"Conflict\",\"status\":409,\"detail\":\"Invoice is VOID\"}"));

        Map<String, Object> payload2 = paymentPayload(
                invoiceId2, new BigDecimal("30.00"), PaymentMethod.OTHER, null, LocalDate.of(2026, 12, 23), null
        );
        MvcResult pending2 = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-fail-on-retry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload2)))
                .andExpect(status().isAccepted())
                .andReturn();
        String failedId = objectMapper.readTree(pending2.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", failedId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Invoice is VOID"));

        mockMvc.perform(get("/api/v1/payments/{id}", failedId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.syncAttempts").value(2))
                .andExpect(jsonPath("$.lastSyncError").value("Invoice is VOID"));

        // Further retry-sync on FAILED returns 409 without calling invoice-service.
        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", failedId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict());

        mockServer.verify();
    }

    @Test
    void crossTenantIsolationRbacFilteringPaginationAndDbConstraints() throws Exception {
        UUID invT1 = UUID.randomUUID();
        UUID invT2 = UUID.randomUUID();
        String sharedKey = "shared-tenant-key";

        String apimT1 = apimJwt("acct-1", "acct1@t1.test");
        String wsT1 = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String viewerApimT1 = apimJwt("viewer-1", "viewer1@t1.test");
        String viewerWsT1 = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER);

        String apimT2 = apimJwt("acct-2", "acct2@t2.test");
        String wsT2 = workspaceJwt("acct-2", TENANT_2, WorkspaceRole.ACCOUNTANT);

        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invT1 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.OK).body("{}"));
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invT1 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invT2 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.OK).body("{}"));

        MvcResult t1Applied = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT1)
                        .header("X-Workspace-Token", wsT1)
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invT1, new BigDecimal("10.00"), PaymentMethod.CARD, "R1", LocalDate.of(2026, 12, 1), null
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String t1AppliedId = objectMapper.readTree(t1Applied.getResponse().getContentAsString()).get("id").asText();

        MvcResult t1Pending = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT1)
                        .header("X-Workspace-Token", wsT1)
                        .header("Idempotency-Key", "t1-pending")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invT1, new BigDecimal("25.00"), PaymentMethod.BANK_TRANSFER, "R2", LocalDate.of(2026, 12, 10), null
                        ))))
                .andExpect(status().isAccepted())
                .andReturn();
        String t1PendingId = objectMapper.readTree(t1Pending.getResponse().getContentAsString()).get("id").asText();

        // Same Idempotency-Key in TENANT_2 succeeds independently.
        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT2)
                        .header("X-Workspace-Token", wsT2)
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invT2, new BigDecimal("99.00"), PaymentMethod.CASH, "T2", LocalDate.of(2026, 12, 15), null
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_2.toString()));

        // Cross-tenant isolation: TENANT_2 cannot read or retry TENANT_1 records.
        mockMvc.perform(get("/api/v1/payments/{id}", t1AppliedId)
                        .header("X-JWT-Assertion", apimT2)
                        .header("X-Workspace-Token", wsT2))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/payments/invoice/{invoiceId}", invT1)
                        .header("X-JWT-Assertion", apimT2)
                        .header("X-Workspace-Token", wsT2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", t1PendingId)
                        .header("X-JWT-Assertion", apimT2)
                        .header("X-Workspace-Token", wsT2))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT2)
                        .header("X-Workspace-Token", wsT2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        // RBAC: VIEWER can GET (200), cannot POST or retry-sync (403).
        mockMvc.perform(get("/api/v1/payments")
                        .header("X-JWT-Assertion", viewerApimT1)
                        .header("X-Workspace-Token", viewerWsT1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
        mockMvc.perform(get("/api/v1/payments/{id}", t1AppliedId)
                        .header("X-JWT-Assertion", viewerApimT1)
                        .header("X-Workspace-Token", viewerWsT1))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/payments/invoice/{invoiceId}", invT1)
                        .header("X-JWT-Assertion", viewerApimT1)
                        .header("X-Workspace-Token", viewerWsT1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", viewerApimT1)
                        .header("X-Workspace-Token", viewerWsT1)
                        .header("Idempotency-Key", "viewer-blocked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invT1, new BigDecimal("5.00"), PaymentMethod.CARD, null, LocalDate.of(2026, 12, 1), null
                        ))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", t1PendingId)
                        .header("X-JWT-Assertion", viewerApimT1)
                        .header("X-Workspace-Token", viewerWsT1))
                .andExpect(status().isForbidden());

        // Missing auth -> 401.
        mockMvc.perform(get("/api/v1/payments")).andExpect(status().isUnauthorized());

        // Filtering + max-page-size cap + invalid date range.
        mockMvc.perform(get("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT1)
                        .header("X-Workspace-Token", wsT1)
                        .param("invoiceId", invT1.toString())
                        .param("status", PaymentStatus.PENDING_SYNC.name())
                        .param("method", PaymentMethod.BANK_TRANSFER.name())
                        .param("from", "2026-12-05")
                        .param("to", "2026-12-15")
                        .param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.content[0].id").value(t1PendingId));

        mockMvc.perform(get("/api/v1/payments")
                        .header("X-JWT-Assertion", apimT1)
                        .header("X-Workspace-Token", wsT1)
                        .param("from", "2026-12-20")
                        .param("to", "2026-12-01"))
                .andExpect(status().isBadRequest());

        // Swagger disabled outside local-dev (requires auth / not permitted).
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());

        // DB constraint: nil tenant UUID rejected.
        Instant now = Instant.now();
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO payment.payments "
                        + "(id, tenant_id, invoice_id, idempotency_key, request_hash, amount, method, payment_date, "
                        + "status, sync_attempts, created_by_sub, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), NIL_TENANT, UUID.randomUUID(), "nil-key", "0".repeat(64),
                new BigDecimal("10.00"), "CARD", Date.valueOf(LocalDate.now()),
                "APPLIED", 1, "sub", 0L, Timestamp.from(now), Timestamp.from(now)
        )).isInstanceOf(DataIntegrityViolationException.class);

        mockServer.verify();
    }

    @Test
    void appliedStateIsTerminalAndGuardsAgainstRegression() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);

        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        MvcResult created = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-terminal-applied")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invoiceId, new BigDecimal("45.00"), PaymentMethod.CARD, "TERM-1", LocalDate.of(2026, 12, 24), null
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(1))
                .andReturn();
        UUID paymentId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());

        TenantContext.set(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT);
        try {
            PaymentResponse afterApplied = persistenceService.markApplied(paymentId);
            assertThat(afterApplied.getStatus()).isEqualTo(PaymentStatus.APPLIED);
            assertThat(afterApplied.getSyncAttempts()).isEqualTo(1);
            assertThat(afterApplied.getLastSyncError()).isNull();

            PaymentResponse afterPending = persistenceService.markPendingSync(paymentId, "stale 503");
            assertThat(afterPending.getStatus()).isEqualTo(PaymentStatus.APPLIED);
            assertThat(afterPending.getSyncAttempts()).isEqualTo(1);
            assertThat(afterPending.getLastSyncError()).isNull();

            PaymentResponse afterFailed = persistenceService.markFailed(paymentId, "stale 409");
            assertThat(afterFailed.getStatus()).isEqualTo(PaymentStatus.APPLIED);
            assertThat(afterFailed.getSyncAttempts()).isEqualTo(1);
            assertThat(afterFailed.getLastSyncError()).isNull();
        } finally {
            TenantContext.clear();
        }

        mockServer.verify();
    }

    @Test
    void rateLimitAndTimeout4xxRemainPendingSyncAndAuth4xxOnRetryRemainsRetryable() throws Exception {
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);

        // 429 Too Many Requests -> 202 PENDING_SYNC
        UUID inv429 = UUID.randomUUID();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + inv429 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-429")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                inv429, new BigDecimal("15.00"), PaymentMethod.CARD, null, LocalDate.of(2026, 12, 24), null
                        ))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(1))
                .andExpect(jsonPath("$.lastSyncError", containsString("429")));

        mockServer.verify();
        mockServer.reset();

        // 408 Request Timeout -> 202 PENDING_SYNC
        UUID inv408 = UUID.randomUUID();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + inv408 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.REQUEST_TIMEOUT));

        MvcResult pending408 = mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "pay-408")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                inv408, new BigDecimal("16.00"), PaymentMethod.BANK_TRANSFER, null, LocalDate.of(2026, 12, 24), null
                        ))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(1))
                .andExpect(jsonPath("$.lastSyncError", containsString("408")))
                .andReturn();
        String paymentId = objectMapper.readTree(pending408.getResponse().getContentAsString()).get("id").asText();

        // 401 Unauthorized on retry-sync -> propagates 401 and leaves payment PENDING_SYNC
        mockServer.verify();
        mockServer.reset();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + inv408 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"Token expired\"}"));

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Token expired"));

        mockMvc.perform(get("/api/v1/payments/{id}", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(1));

        // 403 Forbidden on retry-sync -> propagates 403 and leaves payment PENDING_SYNC
        mockServer.verify();
        mockServer.reset();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + inv408 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Insufficient role\"}"));

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Insufficient role"));

        mockMvc.perform(get("/api/v1/payments/{id}", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_SYNC"))
                .andExpect(jsonPath("$.syncAttempts").value(1));

        // Retrying again with valid token succeeds -> transitions to APPLIED!
        mockServer.verify();
        mockServer.reset();
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + inv408 + "/record-payment"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{}"));

        mockMvc.perform(post("/api/v1/payments/{id}/retry-sync", paymentId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.syncAttempts").value(2))
                .andExpect(jsonPath("$.lastSyncError").isEmpty());

        mockServer.verify();
    }

    private void assertUpstream4xx(
            String apim,
            String ws,
            HttpStatus status,
            String detail,
            String key
    ) throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String problemJson = objectMapper.writeValueAsString(Map.of(
                "title", status.getReasonPhrase(),
                "status", status.value(),
                "detail", detail
        ));
        mockServer.expect(ExpectedCount.once(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId + "/record-payment"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(status)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body(problemJson));

        mockMvc.perform(post("/api/v1/payments")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", key)
                        .header("X-Correlation-Id", "corr-" + key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentPayload(
                                invoiceId, new BigDecimal("50.00"), PaymentMethod.CARD, null, LocalDate.now(), null
                        ))))
                .andExpect(status().is(status.value()))
                .andExpect(content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.correlationId").value("corr-" + key));

        mockServer.verify();
        mockServer.reset();
    }

    private int countPayments() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment.payments", Integer.class);
        return count != null ? count : 0;
    }

    private static Map<String, Object> paymentPayload(
            UUID invoiceId,
            BigDecimal amount,
            PaymentMethod method,
            String reference,
            LocalDate paymentDate,
            String notes
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("invoiceId", invoiceId.toString());
        map.put("amount", amount);
        map.put("method", method.name());
        map.put("reference", reference);
        map.put("paymentDate", paymentDate.toString());
        map.put("notes", notes);
        return map;
    }

    private static String apimJwt(String sub, String email) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(APIM_ISSUER)
                .subject(sub)
                .claim("email", email)
                .issueTime(java.util.Date.from(now))
                .expirationTime(java.util.Date.from(now.plusSeconds(600)))
                .build();
        return sign(claims, APIM_KEY_PAIR, "apim-test-1");
    }

    private static String workspaceJwt(String sub, UUID tenantId, WorkspaceRole role) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(WORKSPACE_ISSUER)
                .subject(sub)
                .claim("tenant_id", tenantId.toString())
                .claim("role", role.name())
                .claim("perms", List.of())
                .claim("membership_ver", 1L)
                .issueTime(java.util.Date.from(now))
                .expirationTime(java.util.Date.from(now.plusSeconds(600)))
                .build();
        return sign(claims, WORKSPACE_KEY_PAIR, "ws-test-1");
    }

    private static String sign(JWTClaimsSet claims, KeyPair keyPair, String kid) throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(),
                claims
        );
        jwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
        return jwt.serialize();
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate RSA test key pair", ex);
        }
    }

    private static String toPem(KeyPair keyPair) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }
}
