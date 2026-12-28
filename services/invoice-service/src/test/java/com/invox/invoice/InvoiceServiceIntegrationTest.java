package com.invox.invoice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.invoice.entity.InvoiceStatus;
import com.invox.invoice.repository.InvoiceRepository;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InvoiceServiceIntegrationTest {

    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair WORKSPACE_KEY_PAIR = generateRsaKeyPair();

    private static final UUID TENANT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TENANT_2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID NIL_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private static final HttpServer MOCK_TENANT_SERVER = startMockTenantServer();
    private static final AtomicInteger LOCK_RESPONSE_STATUS = new AtomicInteger(200);
    private static final List<CapturedLockCall> CAPTURED_LOCK_CALLS = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("invox.security.apim-assertion.issuer", () -> APIM_ISSUER);
        registry.add("invox.security.apim-assertion.public-key-pem", () -> toPem(APIM_KEY_PAIR));
        registry.add("invox.security.workspace-token.issuer", () -> WORKSPACE_ISSUER);
        registry.add("invox.security.workspace-token.public-key-pem", () -> toPem(WORKSPACE_KEY_PAIR));
        registry.add("invox.services.tenant-url",
                () -> "http://127.0.0.1:" + MOCK_TENANT_SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        MOCK_TENANT_SERVER.stop(0);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("DELETE FROM invoice.idempotency_keys");
        jdbcTemplate.execute("DELETE FROM invoice.invoice_items");
        jdbcTemplate.execute("DELETE FROM invoice.invoices");
        jdbcTemplate.execute("DELETE FROM invoice.tenant_invoice_sequences");
        CAPTURED_LOCK_CALLS.clear();
        LOCK_RESPONSE_STATUS.set(200);
    }

    @Test
    void serverSideBigDecimalCalculationsAndDateDiscountValidation() throws Exception {
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());
        LocalDate today = LocalDate.now();

        Map<String, Object> item1 = itemPayload("SKU-1", "Consulting", "hour", "1.500", "33.33", "8.25");
        // lineSubtotal = 1.500 * 33.33 = 49.995 -> 50.00; lineTax = 50.00 * 8.25 / 100 = 4.125 -> 4.13; lineTotal = 54.13
        Map<String, Object> item2 = itemPayload(null, "Custom Fee", "unit", "2.000", "10.00", "5.00");
        // lineSubtotal = 20.00; lineTax = 1.00; lineTotal = 21.00
        // subtotal = 70.00; taxTotal = 5.13; discount = 10.00; totalAmount = 65.13

        Map<String, Object> payload = invoicePayload(
                UUID.randomUUID(), "Acme Corp", "billing@acme.test", "123 Main St", "eur",
                today, today.plusDays(15), "10.00", List.of(item1, item2)
        );
        // Attempt to spoof server-calculated totals
        payload.put("subtotal", new BigDecimal("0.01"));
        payload.put("taxTotal", new BigDecimal("0.00"));
        payload.put("totalAmount", new BigDecimal("0.01"));

        mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.invoiceNumber").isEmpty())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.subtotal").value(70.00))
                .andExpect(jsonPath("$.discountAmount").value(10.00))
                .andExpect(jsonPath("$.taxTotal").value(5.13))
                .andExpect(jsonPath("$.totalAmount").value(65.13))
                .andExpect(jsonPath("$.amountPaid").value(0.00))
                .andExpect(jsonPath("$.balanceDue").value(65.13))
                .andExpect(jsonPath("$.items[0].lineSubtotal").value(50.00))
                .andExpect(jsonPath("$.items[0].lineTax").value(4.13))
                .andExpect(jsonPath("$.items[0].lineTotal").value(54.13))
                .andExpect(jsonPath("$.items[0].sortOrder").value(0))
                .andExpect(jsonPath("$.items[1].sortOrder").value(1));

        // dueDate < issueDate -> 400
        Map<String, Object> badDates = invoicePayload(
                UUID.randomUUID(), "Acme Corp", null, null, "EUR",
                today, today.minusDays(1), "0.00", List.of(item2)
        );
        mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badDates)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // discountAmount > subtotal -> 400
        Map<String, Object> badDiscount = invoicePayload(
                UUID.randomUUID(), "Acme Corp", null, null, "EUR",
                today, today.plusDays(7), "20.01", List.of(item2)
        );
        mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badDiscount)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 100% discount (0% tax) -> totalAmount 0.00 can be created and issued; positive payment rejected
        Map<String, Object> zeroTotalPayload = invoicePayload(
                UUID.randomUUID(), "Zero Co", null, null, "EUR",
                today, today.plusDays(7), "20.00",
                List.of(itemPayload("FREE", "Promo", "unit", "1.000", "20.00", "0.00"))
        );
        UUID zeroId = createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT, zeroTotalPayload);
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", zeroId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.totalAmount").value(0.00));
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", zeroId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("0.01")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Overpayment not allowed"));
    }

    @Test
    void concurrentIssuingGeneratesTenUniqueGapFreeSequentialNumbers() throws Exception {
        int threads = 10;
        LocalDate today = LocalDate.now();
        int year = today.getYear();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        List<UUID> draftIds = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            draftIds.add(createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                    invoicePayload(UUID.randomUUID(), "Customer " + i, "c" + i + "@example.test", null, "USD",
                            today, today.plusDays(30), "0.00",
                            List.of(itemPayload("S-" + i, "Service " + i, "unit", "1.000", "100.00", "0.00")))));
        }

        // Also seed a draft for Tenant 2 to prove per-tenant sequence independence
        UUID t2DraftId = createDraft(TENANT_2, "acct-2", "acct@t2.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(UUID.randomUUID(), "T2 Customer", null, null, "USD",
                        today, today.plusDays(30), "0.00",
                        List.of(itemPayload("T2", "T2 Service", "unit", "1.000", "50.00", "0.00"))));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final UUID draftId = draftIds.get(i);
            final String corrId = "corr-issue-" + i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                MvcResult result = mockMvc.perform(post("/api/v1/invoices/{id}/issue", draftId)
                                .header("X-JWT-Assertion", apim)
                                .header("X-Workspace-Token", ws)
                                .header("X-Correlation-Id", corrId))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SENT"))
                        .andReturn();
                JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
                return json.get("invoiceNumber").asText();
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        Set<String> issuedNumbers = new TreeSet<>();
        for (Future<String> future : futures) {
            issuedNumbers.add(future.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        Set<String> expected = new TreeSet<>();
        for (int seq = 1; seq <= threads; seq++) {
            expected.add(String.format("INV-%d-%04d", year, seq));
        }
        assertThat(issuedNumbers).containsExactlyElementsOf(expected);

        // Tenant 2 starts cleanly at 0001
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", t2DraftId)
                        .header("X-JWT-Assertion", apimJwt("acct-2", "acct@t2.test"))
                        .header("X-Workspace-Token", workspaceJwt("acct-2", TENANT_2, WorkspaceRole.ACCOUNTANT, List.of())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceNumber").value(String.format("INV-%d-0001", year)));

        // Currency-lock webhook received forwarded dual tokens & correlation ID
        assertThat(CAPTURED_LOCK_CALLS).hasSize(threads + 1);
        CapturedLockCall firstCall = CAPTURED_LOCK_CALLS.getFirst();
        assertThat(firstCall.path()).isEqualTo("/api/v1/tenants/current/currency-lock");
        assertThat(firstCall.apimAssertion()).isNotBlank();
        assertThat(firstCall.workspaceToken()).isNotBlank();
        assertThat(firstCall.correlationId()).isNotBlank();
    }

    @Test
    void issuingSucceedsEvenWhenTenantCurrencyLockEndpointReturns500() throws Exception {
        LOCK_RESPONSE_STATUS.set(500);
        LocalDate today = LocalDate.now();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        UUID draftId = createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(UUID.randomUUID(), "Resilient Co", null, null, "USD",
                        today, today.plusDays(15), "0.00",
                        List.of(itemPayload("R1", "Item", "unit", "1.000", "25.00", "0.00"))));

        mockMvc.perform(post("/api/v1/invoices/{id}/issue", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("X-Correlation-Id", "corr-resilient-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.invoiceNumber").value(String.format("INV-%d-0001", today.getYear())));

        assertThat(CAPTURED_LOCK_CALLS).hasSize(1);
        assertThat(CAPTURED_LOCK_CALLS.getFirst().correlationId()).isEqualTo("corr-resilient-1");
        assertThat(CAPTURED_LOCK_CALLS.getFirst().apimAssertion()).isEqualTo(apim);
        assertThat(CAPTURED_LOCK_CALLS.getFirst().workspaceToken()).isEqualTo(ws);
    }

    @Test
    void recordPaymentEnforcesIdempotencyConcurrencyOverpaymentAndTransitions() throws Exception {
        LocalDate today = LocalDate.now();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        UUID invoiceId = createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(UUID.randomUUID(), "Payer Inc", null, null, "USD",
                        today, today.plusDays(30), "0.00",
                        List.of(itemPayload("P1", "Retainer", "month", "1.000", "100.00", "0.00"))));

        // Cannot pay DRAFT -> 409
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("25.00")))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/invoices/{id}/issue", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk());

        // 5 concurrent duplicate calls with the same Idempotency-Key apply payment exactly once
        String partialBody = objectMapper.writeValueAsString(Map.of(
                "amount", new BigDecimal("40.00"),
                "paymentMethod", "CARD",
                "transactionRef", "TXN-PART-1"
        ));
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                                .header("X-JWT-Assertion", apim)
                                .header("X-Workspace-Token", ws)
                                .header("Idempotency-Key", "idem-part-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(partialBody))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        List<String> responses = new ArrayList<>();
        for (Future<String> future : futures) {
            responses.add(future.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        // All 5 responses are identical and applied only once (40.00 paid, PARTIAL, 60.00 balance)
        String first = responses.getFirst();
        assertThat(responses).allMatch(first::equals);
        JsonNode partialJson = objectMapper.readTree(first);
        assertThat(partialJson.get("status").asText()).isEqualTo("PARTIAL");
        assertThat(partialJson.get("amountPaid").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(partialJson.get("balanceDue").decimalValue()).isEqualByComparingTo("60.00");

        // Same Idempotency-Key + different amount -> 409 Conflict
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "idem-part-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "amount", new BigDecimal("50.00"),
                                "paymentMethod", "CARD",
                                "transactionRef", "TXN-PART-1"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Overpayment -> 400 ProblemDetail
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("60.01")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Overpayment not allowed"));

        // Pay remaining balance -> PAID
        String finalBody = objectMapper.writeValueAsString(Map.of(
                "amount", new BigDecimal("60.00"),
                "paymentMethod", "BANK_TRANSFER",
                "transactionRef", "TXN-FINAL-1"
        ));
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "idem-final-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(finalBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.amountPaid").value(100.00))
                .andExpect(jsonPath("$.balanceDue").value(0.00));

        // Replaying the final payment key after transitioning to PAID still returns 200 OK
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "idem-final-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(finalBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.amountPaid").value(100.00));

        // New payment on PAID invoice -> 409 Conflict
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .header("Idempotency-Key", "idem-extra")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("1.00")))))
                .andExpect(status().isConflict());
    }

    @Test
    void optimisticLockingLifecycleGuardsAndDuplicateWorkEndToEnd() throws Exception {
        LocalDate today = LocalDate.now();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        Map<String, Object> createBody = invoicePayload(
                UUID.randomUUID(), "Draft Co", "draft@co.test", "10 Way", "USD",
                today, today.plusDays(14), "0.00",
                List.of(itemPayload("D1", "Design", "hour", "2.000", "50.00", "10.00"))
        );
        UUID draftId = createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT, createBody);

        // First PUT with expectedVersion=0 succeeds and increments version to 1
        Map<String, Object> updateBody = new LinkedHashMap<>(createBody);
        updateBody.put("customerName", "Draft Co Updated");
        updateBody.put("expectedVersion", 0L);
        mockMvc.perform(put("/api/v1/invoices/{id}", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Draft Co Updated"))
                .andExpect(jsonPath("$.version").value(1));

        // Stale expectedVersion=0 -> 409 ProblemDetail
        mockMvc.perform(put("/api/v1/invoices/{id}", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateBody)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Cannot void DRAFT -> 409
        mockMvc.perform(post("/api/v1/invoices/{id}/void", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict());

        // Issue draft -> SENT
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));

        // Edit and delete SENT -> 409
        mockMvc.perform(put("/api/v1/invoices/{id}", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createBody)))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/invoices/{id}", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict());

        // Duplicate SENT -> new DRAFT with null invoiceNumber, amountPaid=0, today..today+30d
        MvcResult dupResult = mockMvc.perform(post("/api/v1/invoices/{id}/duplicate", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.invoiceNumber").isEmpty())
                .andExpect(jsonPath("$.customerName").value("Draft Co Updated"))
                .andExpect(jsonPath("$.amountPaid").value(0.00))
                .andExpect(jsonPath("$.issueDate").value(today.toString()))
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(30).toString()))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalAmount").value(110.00))
                .andReturn();
        UUID dupId = UUID.fromString(objectMapper.readTree(dupResult.getResponse().getContentAsString()).get("id").asText());
        assertThat(dupId).isNotEqualTo(draftId);

        // Delete DRAFT succeeds (204)
        mockMvc.perform(delete("/api/v1/invoices/{id}", dupId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isNoContent());

        // Partial payment prevents void (409)
        UUID partialId = createAndIssue(TENANT_1, "acct-1", "acct@t1.test", today, today.plusDays(10), "100.00");
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", partialId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("10.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIAL"));
        mockMvc.perform(post("/api/v1/invoices/{id}/void", partialId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict());

        // Full payment prevents void (409)
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", partialId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("90.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));
        mockMvc.perform(post("/api/v1/invoices/{id}/void", partialId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isConflict());

        // Voiding unpaid SENT -> VOID (and subsequent payment rejected 409)
        mockMvc.perform(post("/api/v1/invoices/{id}/void", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOID"))
                .andExpect(jsonPath("$.voidedAt").isNotEmpty());
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", draftId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("10.00")))))
                .andExpect(status().isConflict());
    }

    @Test
    void analyticsSummaryComputesAccurateTotalsAgingTopCustomersAndExcludesDraftVoidAndOtherTenant() throws Exception {
        LocalDate today = LocalDate.now();
        String apim = apimJwt("acct-1", "acct@t1.test");
        String ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        UUID custA = UUID.randomUUID();
        UUID custB = UUID.randomUUID();
        UUID custC = UUID.randomUUID();
        UUID custD = UUID.randomUUID();
        UUID custE = UUID.randomUUID();
        UUID custF = UUID.randomUUID();

        // In current 30d window:
        // 1. PAID invoice (custA): 500.00 collected
        UUID paidId = createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custA, "Alpha", "EUR", today.minusDays(5), today.plusDays(10), "500.00");
        pay(TENANT_1, "acct-1", "acct@t1.test", paidId, "500.00");

        // 2. Current SENT invoice (custB): 200.00 outstanding, aging current
        createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custB, "Beta", "EUR", today.minusDays(2), today.plusDays(14), "200.00");

        // 3. Overdue 10d PARTIAL invoice (custC): 300.00 total, 100.00 paid, 200.00 overdue (days1To30)
        UUID overdue10 = createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custC, "Gamma", "EUR", today.minusDays(20), today.minusDays(10), "300.00");
        pay(TENANT_1, "acct-1", "acct@t1.test", overdue10, "100.00");

        // 4. Overdue 45d (previous period!) SENT invoice (custD): 400.00 outstanding (days31To60)
        createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custD, "Delta", "EUR", today.minusDays(50), today.minusDays(45), "400.00");

        // 5. Overdue 75d (outside 30d, outside prev 30d!) SENT invoice (custE): 600.00 outstanding (days60Plus)
        createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custE, "Epsilon", "EUR", today.minusDays(90), today.minusDays(75), "600.00");

        // 6. Previous period PAID invoice (custF): 150.00 collectedPrevPeriod
        UUID prevPaid = createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custF, "Zeta", "EUR", today.minusDays(40), today.minusDays(35), "150.00");
        pay(TENANT_1, "acct-1", "acct@t1.test", prevPaid, "150.00");

        // Excluded DRAFT & VOID in Tenant 1
        createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(custF, "Zeta", null, null, "EUR", today, today.plusDays(10), "0.00",
                        List.of(itemPayload("X", "Draft", "unit", "1.000", "9999.00", "0.00"))));
        UUID voidId = createAndIssueForCustomer(TENANT_1, "acct-1", "acct@t1.test",
                custF, "Zeta", "EUR", today, today.plusDays(10), "8888.00");
        mockMvc.perform(post("/api/v1/invoices/{id}/void", voidId)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk());

        // Excluded Tenant 2 invoice
        UUID t2Paid = createAndIssueForCustomer(TENANT_2, "acct-2", "acct@t2.test",
                UUID.randomUUID(), "Other Tenant", "USD", today, today.plusDays(10), "7777.00");
        pay(TENANT_2, "acct-2", "acct@t2.test", t2Paid, "7777.00");

        // 30d summary
        mockMvc.perform(get("/api/v1/invoices/analytics/summary")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .param("range", "30d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.range").value("30d"))
                .andExpect(jsonPath("$.collectedTotal").value(600.00))
                .andExpect(jsonPath("$.collectedPrevPeriod").value(150.00))
                .andExpect(jsonPath("$.outstandingTotal").value(1400.00))
                .andExpect(jsonPath("$.overdueTotal").value(1200.00))
                .andExpect(jsonPath("$.overdueCount").value(3))
                .andExpect(jsonPath("$.invoiceCount").value(3))
                .andExpect(jsonPath("$.paidRate").value(33.33))
                .andExpect(jsonPath("$.series.length()").value(30))
                .andExpect(jsonPath("$.agingBuckets.current").value(200.00))
                .andExpect(jsonPath("$.agingBuckets.days1To30").value(200.00))
                .andExpect(jsonPath("$.agingBuckets.days31To60").value(400.00))
                .andExpect(jsonPath("$.agingBuckets.days60Plus").value(600.00))
                .andExpect(jsonPath("$.topCustomers.length()").value(5))
                .andExpect(jsonPath("$.topCustomers[0].customerName").value("Epsilon"))
                .andExpect(jsonPath("$.topCustomers[0].totalInvoiced").value(600.00))
                .andExpect(jsonPath("$.topCustomers[1].customerName").value("Alpha"))
                .andExpect(jsonPath("$.topCustomers[1].outstanding").value(0.00))
                .andExpect(jsonPath("$.topCustomers[2].customerName").value("Delta"))
                .andExpect(jsonPath("$.topCustomers[3].customerName").value("Gamma"))
                .andExpect(jsonPath("$.topCustomers[4].customerName").value("Beta"));

        // 6m & 12m series lengths
        mockMvc.perform(get("/api/v1/invoices/analytics/summary")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .param("range", "6m"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series.length()").value(6))
                .andExpect(jsonPath("$.series[5].label").value(YearMonth.from(today).toString()));

        mockMvc.perform(get("/api/v1/invoices/analytics/summary")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .param("range", "12m"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series.length()").value(12));

        // Invalid range -> 400
        mockMvc.perform(get("/api/v1/invoices/analytics/summary")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .param("range", "7d"))
                .andExpect(status().isBadRequest());

        // Effective OVERDUE status appears in GET /{id} and GET ?status=OVERDUE
        mockMvc.perform(get("/api/v1/invoices/{id}", overdue10)
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OVERDUE"))
                .andExpect(jsonPath("$.overdue").value(true));

        mockMvc.perform(get("/api/v1/invoices")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws)
                        .param("status", InvoiceStatus.OVERDUE.name()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void crossTenantIsolationRbacFiltersPaginationAndDbConstraintsWork() throws Exception {
        LocalDate today = LocalDate.now();
        UUID t1Cust = UUID.randomUUID();
        UUID t1Id = createDraft(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(t1Cust, "100%_Match Co", null, null, "USD",
                        today, today.plusDays(15), "0.00",
                        List.of(itemPayload("A1", "Item A", "unit", "1.000", "50.00", "0.00"))));
        UUID t2Id = createDraft(TENANT_2, "acct-2", "acct@t2.test", WorkspaceRole.ACCOUNTANT,
                invoicePayload(UUID.randomUUID(), "Tenant2 Secret", null, null, "USD",
                        today, today.plusDays(15), "0.00",
                        List.of(itemPayload("B1", "Item B", "unit", "1.000", "75.00", "0.00"))));

        String t1Apim = apimJwt("acct-1", "acct@t1.test");
        String t1Ws = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        // Spoofed headers/params cannot read Tenant 2
        mockMvc.perform(get("/api/v1/invoices")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .param("tenant", TENANT_2.toString())
                        .param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(t1Id.toString()));

        // Mixed-currency guard: creating a EUR invoice in a USD tenant -> 409 Conflict
        Map<String, Object> eurPayload = invoicePayload(
                UUID.randomUUID(), "Euro Co", null, null, "EUR",
                today, today.plusDays(15), "0.00",
                List.of(itemPayload("E1", "Item E", "unit", "1.000", "25.00", "0.00"))
        );
        mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(eurPayload)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Workspace uses a single currency (USD)"));

        // Literal %_ search + customerId + date range filters
        mockMvc.perform(get("/api/v1/invoices")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .param("q", "100%_")
                        .param("customerId", t1Cust.toString())
                        .param("from", today.toString())
                        .param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(t1Id.toString()));

        // Cross-tenant GET/PUT/DELETE/issue/void/duplicate/record-payment -> 404
        Map<String, Object> body = invoicePayload(UUID.randomUUID(), "Hijack", null, null, "USD",
                today, today.plusDays(5), "0.00",
                List.of(itemPayload("H", "H", "unit", "1.000", "1.00", "0.00")));
        mockMvc.perform(get("/api/v1/invoices/{id}", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/invoices/{id}", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/invoices/{id}", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/invoices/{id}/void", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/invoices/{id}/duplicate", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", t2Id)
                        .header("X-JWT-Assertion", t1Apim).header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("1.00")))))
                .andExpect(status().isNotFound());

        // VIEWER can read and view analytics, gets 403 on all mutations even with forged perms claim
        String viewerApim = apimJwt("viewer-1", "viewer@t1.test");
        String viewerWs = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER,
                List.of("invoices:write", "invoices:issue", "invoices:void", "payments:record"));

        mockMvc.perform(get("/api/v1/invoices").header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/invoices/{id}", t1Id).header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/invoices/analytics/summary").header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/invoices/{id}", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/invoices/{id}", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/invoices/{id}/void", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/invoices/{id}/duplicate", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", t1Id)
                        .header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal("1.00")))))
                .andExpect(status().isForbidden());

        // Missing auth -> 401; sub mismatch -> 403
        mockMvc.perform(get("/api/v1/invoices")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/invoices").header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", t1Ws))
                .andExpect(status().isForbidden());

        // Direct JPQL UPDATE/DELETE under Tenant 1 cannot affect Tenant 2
        TenantContext.set(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT);
        try {
            Integer updated = transactionTemplate.execute(s -> entityManager
                    .createQuery("UPDATE Invoice i SET i.customerName = 'Hijacked' WHERE i.id = :id")
                    .setParameter("id", t2Id).executeUpdate());
            Integer deleted = transactionTemplate.execute(s -> entityManager
                    .createQuery("DELETE FROM Invoice i WHERE i.id = :id")
                    .setParameter("id", t2Id).executeUpdate());
            assertThat(updated).isZero();
            assertThat(deleted).isZero();
        } finally {
            TenantContext.clear();
        }

        // Fail-closed when TenantContext is unset
        assertThatThrownBy(() -> invoiceRepository.findAll())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("TenantContext not set");

        // Nil UUID CHECK constraints on all 4 tables
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO invoice.tenant_invoice_sequences (tenant_id, seq_year, next_val) VALUES (?, ?, 1)",
                NIL_TENANT, 2026)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO invoice.invoices (id, tenant_id, customer_id, customer_name, currency, status, "
                        + "issue_date, due_date, subtotal, discount_amount, tax_total, total_amount, amount_paid, "
                        + "version, created_by_sub, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 'Bad', 'USD', 'DRAFT', CURRENT_DATE, CURRENT_DATE, 0, 0, 0, 0, 0, 0, 'u', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                UUID.randomUUID(), NIL_TENANT, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO invoice.invoice_items (id, tenant_id, invoice_id, description, quantity, unit_price, "
                        + "tax_rate, line_subtotal, line_tax, line_total, sort_order) "
                        + "VALUES (?, ?, ?, 'Bad', 1, 1, 0, 1, 0, 1, 0)",
                UUID.randomUUID(), NIL_TENANT, t1Id)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO invoice.idempotency_keys (tenant_id, idempotency_key, request_hash, response_json, status_code, created_at) "
                        + "VALUES (?, 'k', 'h', '{}', 200, CURRENT_TIMESTAMP)",
                NIL_TENANT)).isInstanceOf(DataIntegrityViolationException.class);

        // Actuator health probes public; Swagger disabled outside local-dev
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs").header("X-JWT-Assertion", viewerApim).header("X-Workspace-Token", viewerWs))
                .andExpect(status().isNotFound());
    }

    private UUID createDraft(UUID tenantId, String sub, String email, WorkspaceRole role, Map<String, Object> body)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/invoices")
                        .header("X-JWT-Assertion", apimJwt(sub, email))
                        .header("X-Workspace-Token", workspaceJwt(sub, tenantId, role, List.of()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
    }

    private UUID createAndIssue(UUID tenantId, String sub, String email, LocalDate issueDate, LocalDate dueDate, String price)
            throws Exception {
        return createAndIssueForCustomer(tenantId, sub, email, UUID.randomUUID(), "Test Customer", "USD",
                issueDate, dueDate, price);
    }

    private UUID createAndIssueForCustomer(
            UUID tenantId,
            String sub,
            String email,
            UUID customerId,
            String customerName,
            String currency,
            LocalDate issueDate,
            LocalDate dueDate,
            String price
    ) throws Exception {
        UUID id = createDraft(tenantId, sub, email, WorkspaceRole.ACCOUNTANT,
                invoicePayload(customerId, customerName, null, null, currency,
                        issueDate, dueDate, "0.00",
                        List.of(itemPayload("SKU", "Service", "unit", "1.000", price, "0.00"))));
        mockMvc.perform(post("/api/v1/invoices/{id}/issue", id)
                        .header("X-JWT-Assertion", apimJwt(sub, email))
                        .header("X-Workspace-Token", workspaceJwt(sub, tenantId, WorkspaceRole.ACCOUNTANT, List.of())))
                .andExpect(status().isOk());
        return id;
    }

    private void pay(UUID tenantId, String sub, String email, UUID invoiceId, String amount) throws Exception {
        mockMvc.perform(post("/api/v1/invoices/{id}/record-payment", invoiceId)
                        .header("X-JWT-Assertion", apimJwt(sub, email))
                        .header("X-Workspace-Token", workspaceJwt(sub, tenantId, WorkspaceRole.ACCOUNTANT, List.of()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", new BigDecimal(amount)))))
                .andExpect(status().isOk());
    }

    private static Map<String, Object> invoicePayload(
            UUID customerId,
            String customerName,
            String customerEmail,
            String customerAddress,
            String currency,
            LocalDate issueDate,
            LocalDate dueDate,
            String discountAmount,
            List<Map<String, Object>> items
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("customerId", customerId.toString());
        map.put("customerName", customerName);
        map.put("customerEmail", customerEmail);
        map.put("customerAddress", customerAddress);
        map.put("currency", currency);
        map.put("issueDate", issueDate.toString());
        map.put("dueDate", dueDate.toString());
        map.put("discountAmount", new BigDecimal(discountAmount));
        map.put("notes", "Net terms");
        map.put("paymentInstructions", "Wire transfer");
        map.put("items", items);
        return map;
    }

    private static Map<String, Object> itemPayload(
            String sku,
            String description,
            String unit,
            String quantity,
            String unitPrice,
            String taxRate
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sku", sku);
        map.put("description", description);
        map.put("unit", unit);
        map.put("quantity", new BigDecimal(quantity));
        map.put("unitPrice", new BigDecimal(unitPrice));
        map.put("taxRate", new BigDecimal(taxRate));
        return map;
    }

    private static HttpServer startMockTenantServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/tenants/current/currency-lock", exchange -> {
                CAPTURED_LOCK_CALLS.add(new CapturedLockCall(
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("X-JWT-Assertion"),
                        exchange.getRequestHeaders().getFirst("X-Workspace-Token"),
                        exchange.getRequestHeaders().getFirst("X-Correlation-Id")
                ));
                int status = LOCK_RESPONSE_STATUS.get();
                byte[] body = "{}".getBytes();
                exchange.getResponseHeaders().put("Content-Type", Collections.singletonList("application/json"));
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to start mock tenant-service HTTP server", ex);
        }
    }

    private static String apimJwt(String sub, String email) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(APIM_ISSUER)
                .subject(sub)
                .claim("email", email)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .build();
        return sign(claims, APIM_KEY_PAIR, "apim-test-1");
    }

    private static String workspaceJwt(String sub, UUID tenantId, WorkspaceRole role, List<String> perms)
            throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(WORKSPACE_ISSUER)
                .subject(sub)
                .claim("tenant_id", tenantId.toString())
                .claim("role", role.name())
                .claim("perms", perms)
                .claim("membership_ver", 1L)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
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

    private record CapturedLockCall(
            String path,
            String apimAssertion,
            String workspaceToken,
            String correlationId
    ) {
    }
}
