package com.invox.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.notification.config.MailProperties;
import com.invox.notification.config.PdfQueueProperties;
import com.invox.notification.dto.InvoiceItemSnapshot;
import com.invox.notification.dto.InvoiceSnapshot;
import com.invox.notification.entity.EmailOutbox;
import com.invox.notification.entity.EmailStatus;
import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;
import com.invox.notification.queue.EmailOutboxQueue;
import com.invox.notification.queue.PdfJobQueue;
import com.invox.notification.repository.EmailOutboxRepository;
import com.invox.notification.repository.PdfJobRepository;
import com.invox.notification.service.EmailOutboxWorker;
import com.invox.notification.service.PdfGeneratorService;
import com.invox.notification.service.PdfJobWorker;
import com.invox.notification.storage.PdfStoragePort;
import com.invox.security.WorkspaceRole;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationServiceIntegrationTest {

    private static final String INVOICE_SERVICE_URL = "http://invoice-service.test";
    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair WORKSPACE_KEY_PAIR = generateRsaKeyPair();

    private static final UUID TENANT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TENANT_2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID NIL_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    /**
     * Thread-safe override hook used only by the 8-thread concurrent enqueue test so
     * MockRestServiceServer's non-thread-safe expectation manager does not flake under parallel calls.
     */
    private static final AtomicReference<String> CONCURRENT_INVOICE_JSON = new AtomicReference<>();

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
            builder.requestInterceptor((request, body, execution) -> {
                String json = CONCURRENT_INVOICE_JSON.get();
                if (json != null) {
                    MockClientHttpResponse resp = new MockClientHttpResponse(
                            json.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
                    resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    return resp;
                }
                return execution.execute(request, body);
            });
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
    private PdfJobQueue pdfJobQueue;

    @Autowired
    private PdfJobRepository pdfJobRepository;

    @Autowired
    private PdfJobWorker pdfJobWorker;

    @Autowired
    private PdfStoragePort pdfStoragePort;

    @Autowired
    private PdfQueueProperties pdfQueueProperties;

    @Autowired
    private EmailOutboxQueue emailOutboxQueue;

    @Autowired
    private EmailOutboxRepository emailOutboxRepository;

    @Autowired
    private EmailOutboxWorker emailOutboxWorker;

    @Autowired
    private PdfGeneratorService pdfGeneratorService;

    @BeforeEach
    void resetState() {
        CONCURRENT_INVOICE_JSON.set(null);
        jdbcTemplate.execute("DELETE FROM notification.pdf_artifacts");
        jdbcTemplate.execute("DELETE FROM notification.pdf_jobs");
        jdbcTemplate.execute("DELETE FROM notification.email_outbox");
        mockServer.reset();
    }

    @Test
    void concurrentIdempotentEnqueueProducesSingleRow() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        InvoiceSnapshot snapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2026-1001", 3L);
        CONCURRENT_INVOICE_JSON.set(objectMapper.writeValueAsString(snapshot));

        String apim = apimJwt("viewer-1", "viewer@t1.test");
        String ws = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER);

        int threads = 8;
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    startGate.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                                    .header("X-JWT-Assertion", apim)
                                    .header("X-Workspace-Token", ws))
                            .andExpect(status().isAccepted())
                            .andReturn();
                    JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
                    return body.get("jobId").asText();
                });
            }
            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> task : tasks) {
                futures.add(pool.submit(task));
            }
            startGate.countDown();

            Set<String> jobIds = futures.stream()
                    .map(f -> {
                        try {
                            return f.get();
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    })
                    .collect(Collectors.toSet());

            assertThat(jobIds).hasSize(1);
        } finally {
            CONCURRENT_INVOICE_JSON.set(null);
            pool.shutdownNow();
        }

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification.pdf_jobs WHERE tenant_id = ? AND invoice_id = ? AND invoice_version = ?",
                Integer.class, TENANT_1, invoiceId, 3L);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void noisyNeighborFairnessCapLimitsTenantAAndServesTenantB() throws Exception {
        String snapshotJson = objectMapper.writeValueAsString(
                sampleInvoice(UUID.randomUUID(), TENANT_1, "INV-FAIR-A", 0L));

        // Tenant A enqueues 5 jobs first
        for (int i = 0; i < 5; i++) {
            pdfJobQueue.enqueue(TENANT_1, UUID.randomUUID(), 0L, snapshotJson, "user-a");
            Thread.sleep(2);
        }
        // Tenant B enqueues 1 job after Tenant A
        PdfJob tenantBJob = pdfJobQueue.enqueue(TENANT_2, UUID.randomUUID(), 0L, snapshotJson, "user-b");

        List<PdfJob> claimed = pdfJobQueue.claimNextBatch("worker-fair-1", 4, 2, Duration.ofSeconds(60));

        long tenantACount = claimed.stream().filter(j -> TENANT_1.equals(j.getTenantId())).count();
        long tenantBCount = claimed.stream().filter(j -> TENANT_2.equals(j.getTenantId())).count();
        assertThat(tenantACount).isEqualTo(2);
        assertThat(tenantBCount).isEqualTo(1);
        assertThat(claimed).extracting(PdfJob::getId).contains(tenantBJob.getId());
        assertThat(claimed).allMatch(j -> j.getStatus() == PdfJobStatus.PROCESSING && j.getAttempts() == 1);
    }

    @Test
    void noisyNeighborBeyondScanWindowStillServesTenantB() throws Exception {
        String snapshotJson = objectMapper.writeValueAsString(
                sampleInvoice(UUID.randomUUID(), TENANT_1, "INV-DEEP-A", 0L));

        for (int i = 0; i < 60; i++) {
            pdfJobQueue.enqueue(TENANT_1, UUID.randomUUID(), 0L, snapshotJson, "user-a");
        }
        PdfJob tenantBJob = pdfJobQueue.enqueue(TENANT_2, UUID.randomUUID(), 0L, snapshotJson, "user-b");

        List<PdfJob> claimed = pdfJobQueue.claimNextBatch("worker-fair-2", 4, 2, Duration.ofSeconds(60));

        assertThat(claimed.stream().filter(j -> TENANT_1.equals(j.getTenantId())).count()).isEqualTo(2);
        assertThat(claimed).extracting(PdfJob::getId).contains(tenantBJob.getId());
    }

    @Test
    void leaseExpirationRecoveryReclaimsToPendingThenRendersReadyAndDeadLettersExhausted() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        InvoiceSnapshot snapshot = sampleInvoice(invoiceId, TENANT_1, "INV-LEASE-1", 1L);
        String snapshotJson = objectMapper.writeValueAsString(snapshot);

        PdfJob recoverable = pdfJobQueue.enqueue(TENANT_1, invoiceId, 1L, snapshotJson, "sub-1");
        PdfJob exhausted = pdfJobQueue.enqueue(TENANT_1, UUID.randomUUID(), 1L, snapshotJson, "sub-1");

        Timestamp past = Timestamp.from(Instant.now().minusSeconds(120));
        jdbcTemplate.update(
                "UPDATE notification.pdf_jobs SET status = 'PROCESSING', attempts = 1, locked_by = 'dead-worker', locked_until = ? WHERE id = ?",
                past, recoverable.getId());
        jdbcTemplate.update(
                "UPDATE notification.pdf_jobs SET status = 'PROCESSING', attempts = 3, locked_by = 'dead-worker', locked_until = ? WHERE id = ?",
                past, exhausted.getId());

        int reclaimed = pdfJobQueue.reclaimExpiredLeases(Instant.now());
        assertThat(reclaimed).isEqualTo(2);

        PdfJob afterReclaimRecoverable = pdfJobRepository.findById(recoverable.getId()).orElseThrow();
        assertThat(afterReclaimRecoverable.getStatus()).isEqualTo(PdfJobStatus.PENDING);
        assertThat(afterReclaimRecoverable.getLockedBy()).isNull();
        assertThat(afterReclaimRecoverable.getLockedUntil()).isNull();

        PdfJob afterReclaimExhausted = pdfJobRepository.findById(exhausted.getId()).orElseThrow();
        assertThat(afterReclaimExhausted.getStatus()).isEqualTo(PdfJobStatus.DEAD_LETTER);
        assertThat(afterReclaimExhausted.getLockedBy()).isNull();

        int processed = pdfJobWorker.processOnce();
        assertThat(processed).isEqualTo(1);

        PdfJob readyJob = pdfJobRepository.findById(recoverable.getId()).orElseThrow();
        assertThat(readyJob.getStatus()).isEqualTo(PdfJobStatus.READY);
        assertThat(readyJob.getEtag()).hasSize(64);
        assertThat(readyJob.getSizeBytes()).isGreaterThan(0);
    }

    @Test
    void exponentialBackoffTransitionsToDeadLetterAndManualRetrySucceeds() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        InvoiceSnapshot snapshot = sampleInvoice(invoiceId, TENANT_1, "INV-DLQ-1", 0L);
        String snapshotJson = objectMapper.writeValueAsString(snapshot);
        PdfJob job = pdfJobQueue.enqueue(TENANT_1, invoiceId, 0L, snapshotJson, "acct-1");

        AtomicInteger remainingFailures = new AtomicInteger(3);
        PdfGeneratorService realGenerator = new PdfGeneratorService();
        PdfGeneratorService flakyGenerator = new PdfGeneratorService() {
            @Override
            public byte[] generateInvoicePdf(InvoiceSnapshot invoice) {
                if (remainingFailures.getAndDecrement() > 0) {
                    throw new IllegalStateException("Simulated OpenPDF font crash");
                }
                return realGenerator.generateInvoicePdf(invoice);
            }
        };
        PdfJobWorker flakyWorker = new PdfJobWorker(
                pdfJobQueue, flakyGenerator, pdfStoragePort, objectMapper, pdfQueueProperties);

        // Attempt 1 -> FAILED with future backoff
        flakyWorker.processOnce();
        PdfJob afterAttempt1 = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(afterAttempt1.getStatus()).isEqualTo(PdfJobStatus.FAILED);
        assertThat(afterAttempt1.getAttempts()).isEqualTo(1);
        assertThat(afterAttempt1.getNextRunAt()).isAfter(Instant.now());
        assertThat(afterAttempt1.getLastError()).contains("Simulated OpenPDF font crash");

        // Advance next_run_at so attempt 2 runs deterministically
        Instant firstNextRun = afterAttempt1.getNextRunAt();
        jdbcTemplate.update("UPDATE notification.pdf_jobs SET next_run_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), job.getId());

        // Attempt 2 -> FAILED with longer backoff window
        flakyWorker.processOnce();
        PdfJob afterAttempt2 = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(afterAttempt2.getStatus()).isEqualTo(PdfJobStatus.FAILED);
        assertThat(afterAttempt2.getAttempts()).isEqualTo(2);
        assertThat(afterAttempt2.getNextRunAt()).isAfter(firstNextRun.plusSeconds(3));

        jdbcTemplate.update("UPDATE notification.pdf_jobs SET next_run_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), job.getId());

        // Attempt 3 -> DEAD_LETTER
        flakyWorker.processOnce();
        PdfJob afterAttempt3 = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(afterAttempt3.getStatus()).isEqualTo(PdfJobStatus.DEAD_LETTER);
        assertThat(afterAttempt3.getAttempts()).isEqualTo(3);

        // Appears in DLQ endpoint for ADMIN
        String adminApim = apimJwt("admin-1", "admin@t1.test");
        String adminWs = workspaceJwt("admin-1", TENANT_1, WorkspaceRole.ADMIN);

        mockMvc.perform(get("/api/v1/notifications/pdf-jobs/dlq")
                        .header("X-JWT-Assertion", adminApim)
                        .header("X-Workspace-Token", adminWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].jobId").value(job.getId().toString()))
                .andExpect(jsonPath("$.content[0].status").value("DEAD_LETTER"));

        // Manual retry resets to PENDING with attempts=0
        mockMvc.perform(post("/api/v1/notifications/pdf-jobs/{jobId}/retry", job.getId())
                        .header("X-JWT-Assertion", adminApim)
                        .header("X-Workspace-Token", adminWs))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0));

        // Retrying a non-DEAD_LETTER job yields 409 Conflict
        mockMvc.perform(post("/api/v1/notifications/pdf-jobs/{jobId}/retry", job.getId())
                        .header("X-JWT-Assertion", adminApim)
                        .header("X-Workspace-Token", adminWs))
                .andExpect(status().isConflict());

        // Next worker run succeeds -> READY
        flakyWorker.processOnce();
        flakyWorker.shutdown();

        PdfJob finalJob = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(finalJob.getStatus()).isEqualTo(PdfJobStatus.READY);
        assertThat(finalJob.getAttempts()).isEqualTo(1);
    }

    @Test
    void fullLifecycleEtag304CrossTenant404RbacAndPdfContentVerification() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        InvoiceSnapshot snapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2026-2009", 4L);
        String invoiceJson = objectMapper.writeValueAsString(snapshot);

        String viewerApim = apimJwt("viewer-1", "viewer@t1.test");
        String viewerWs = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER);
        String otherTenantApim = apimJwt("admin-2", "admin@t2.test");
        String otherTenantWs = workspaceJwt("admin-2", TENANT_2, WorkspaceRole.ADMIN);

        mockServer.expect(ExpectedCount.twice(),
                        requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andExpect(MockRestRequestMatchers.header("X-JWT-Assertion", viewerApim))
                .andExpect(MockRestRequestMatchers.header("X-Workspace-Token", viewerWs))
                .andExpect(MockRestRequestMatchers.header("X-Correlation-Id", "corr-pdf-001"))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(invoiceJson));

        // VIEWER can enqueue PDF job -> 202 Accepted with Location header
        MvcResult enqueueResult = mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .header("X-Correlation-Id", "corr-pdf-001"))
                .andExpect(status().isAccepted())
                .andExpect(MockMvcResultMatchers.header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        String jobId = objectMapper.readTree(enqueueResult.getResponse().getContentAsString())
                .get("jobId").asText();

        // Download before READY -> 409 Conflict
        mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}/download", invoiceId, jobId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isConflict());

        // Cross-tenant GET/download/retry -> 404 Not Found
        mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}", invoiceId, jobId)
                        .header("X-JWT-Assertion", otherTenantApim)
                        .header("X-Workspace-Token", otherTenantWs))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}/download", invoiceId, jobId)
                        .header("X-JWT-Assertion", otherTenantApim)
                        .header("X-Workspace-Token", otherTenantWs))
                .andExpect(status().isNotFound());

        // Render PDF via worker
        assertThat(pdfJobWorker.processOnce()).isEqualTo(1);

        // Re-enqueue READY version -> 200 OK with cached ETag
        mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .header("X-Correlation-Id", "corr-pdf-001"))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.status").value("READY"));

        // Download PDF -> 200 OK, %PDF-, ETag, Cache-Control, Content-Disposition, full text
        MvcResult dlResult = mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}/download", invoiceId, jobId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(MockMvcResultMatchers.header().exists(HttpHeaders.ETAG))
                .andExpect(MockMvcResultMatchers.header().string(HttpHeaders.CACHE_CONTROL, "max-age=3600, private"))
                .andExpect(MockMvcResultMatchers.header().string(HttpHeaders.CONTENT_DISPOSITION,
                        org.hamcrest.Matchers.containsString("INV-2026-2009.pdf")))
                .andReturn();

        byte[] pdfBytes = dlResult.getResponse().getContentAsByteArray();
        String etag = dlResult.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");

        try (PdfReader reader = new PdfReader(pdfBytes)) {
            String text = new PdfTextExtractor(reader).getTextFromPage(1);
            assertThat(text)
                    .contains("INV-2026-2009")
                    .contains("Globex Corporation")
                    .contains("Enterprise Design System")
                    .contains("SSO Hardening Sprint")
                    .contains("USD 3,520.00");
        }

        // If-None-Match -> 304 Not Modified
        mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}/download", invoiceId, jobId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified())
                .andExpect(MockMvcResultMatchers.header().string(HttpHeaders.ETAG, etag));

        // RBAC: VIEWER denied on DLQ, retry, and email enqueue (403 Forbidden)
        mockMvc.perform(get("/api/v1/notifications/pdf-jobs/dlq")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/notifications/pdf-jobs/{jobId}/retry", jobId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"invoiceId":"%s","customerEmail":"billing@globex.test"}
                                """.formatted(invoiceId)))
                .andExpect(status().isForbidden());

        mockServer.verify();
    }

    @Test
    void emailOutboxIsIdempotentEscapesHtmlMarksSentWhenMailDisabledAndRetriesWhenSmtpFails() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT);
        String otherApim = apimJwt("admin-2", "admin@t2.test");
        String otherWs = workspaceJwt("admin-2", TENANT_2, WorkspaceRole.ADMIN);

        InvoiceSnapshot snapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2026-3001\r\nBcc:evil@attacker.test", 2L);
        snapshot.setCustomerName("<script>alert(1)</script>Acme");
        snapshot.setCustomerEmail("ap@acme.test");
        snapshot.setNotes("<b>Important</b> payment note");
        snapshot.setStatus("SENT");

        mockServer.expect(ExpectedCount.times(2), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(snapshot)));

        String body = objectMapper.writeValueAsString(Map.of(
                "invoiceId", invoiceId.toString(),
                "customerEmail", "ap@acme.test",
                "attachPdf", true
        ));

        MvcResult first = mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .header("Idempotency-Key", "email-idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.hasAttachment").value(true))
                .andReturn();

        MvcResult second = mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .header("Idempotency-Key", "email-idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn();

        String emailId1 = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();
        String emailId2 = objectMapper.readTree(second.getResponse().getContentAsString()).get("id").asText();
        assertThat(emailId2).isEqualTo(emailId1);

        EmailOutbox stored = emailOutboxRepository.findById(UUID.fromString(emailId1)).orElseThrow();
        assertThat(stored.getSubject()).doesNotContain("\r").doesNotContain("\n");
        assertThat(stored.getBodyHtml())
                .doesNotContain("<script>")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;Acme")
                .contains("&lt;b&gt;Important&lt;/b&gt; payment note");

        // Mail disabled -> marks SENT cleanly without failing
        assertThat(emailOutboxWorker.processOnce()).isEqualTo(1);
        EmailOutbox sent = emailOutboxRepository.findById(UUID.fromString(emailId1)).orElseThrow();
        assertThat(sent.getStatus()).isEqualTo(EmailStatus.SENT);
        mockServer.verify();

        // Tenant 1 sees email; Tenant 2 sees empty page
        mockMvc.perform(get("/api/v1/notifications/emails")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/notifications/emails")
                        .header("X-JWT-Assertion", otherApim)
                        .header("X-Workspace-Token", otherWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // SMTP retry + DEAD_LETTER test using enabled MailProperties + failing JavaMailSender
        EmailOutbox failingEmail = emailOutboxQueue.enqueue(
                TENANT_1, "email-smtp-fail-1", "bounce@acme.test",
                "Invoice INV-FAIL", "<p>Hello</p>", UUID.randomUUID());

        JavaMailSender flakySender = mock(JavaMailSender.class);
        when(flakySender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(inv -> {
            throw new MailSendException("SMTP 451 temporary failure");
        }).when(flakySender).send(any(MimeMessage.class));

        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(flakySender);

        MailProperties enabledProps = new MailProperties();
        enabledProps.setEnabled(true);
        enabledProps.setFrom("billing@invox.test");
        enabledProps.setBaseBackoffSeconds(1);
        enabledProps.setMaxBackoffSeconds(10);
        enabledProps.setMaxAttempts(3);

        EmailOutboxWorker smtpWorker = new EmailOutboxWorker(
                emailOutboxQueue, provider, enabledProps, pdfGeneratorService, objectMapper);
        for (int attempt = 1; attempt <= 2; attempt++) {
            smtpWorker.processOnce();
            EmailOutbox mid = emailOutboxRepository.findById(failingEmail.getId()).orElseThrow();
            assertThat(mid.getStatus()).isEqualTo(EmailStatus.PENDING);
            assertThat(mid.getAttempts()).isEqualTo(attempt);
            assertThat(mid.getNextRunAt()).isAfter(Instant.now());
            jdbcTemplate.update("UPDATE notification.email_outbox SET next_run_at = ? WHERE id = ?",
                    Timestamp.from(Instant.now().minusSeconds(1)), failingEmail.getId());
        }
        smtpWorker.processOnce();
        smtpWorker.shutdown();

        EmailOutbox dead = emailOutboxRepository.findById(failingEmail.getId()).orElseThrow();
        assertThat(dead.getStatus()).isEqualTo(EmailStatus.DEAD_LETTER);
        assertThat(dead.getAttempts()).isEqualTo(3);
        assertThat(dead.getLastError()).contains("SMTP 451");
    }

    @Test
    void staleWorkerCannotOverwriteReclaimedLeaseOnPdfOrEmailQueues() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        String snapshotJson = objectMapper.writeValueAsString(
                sampleInvoice(invoiceId, TENANT_1, "INV-FENCE-1", 1L));
        PdfJob job = pdfJobQueue.enqueue(TENANT_1, invoiceId, 1L, snapshotJson, "sub-1");

        List<PdfJob> claimedA = pdfJobQueue.claimNextBatch("worker-a", 1, 1, Duration.ofSeconds(1));
        assertThat(claimedA).hasSize(1);
        assertThat(claimedA.get(0).getLockedBy()).isEqualTo("worker-a");

        // Simulate lease expiration -> reclaim -> Worker B claims the job
        jdbcTemplate.update(
                "UPDATE notification.pdf_jobs SET locked_until = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), job.getId());
        Instant pdfReclaimAt = Instant.now().minusMillis(10).plusNanos(789);
        assertThat(pdfJobQueue.reclaimExpiredLeases(pdfReclaimAt)).isEqualTo(1);
        PdfJob afterReclaim = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(afterReclaim.getNextRunAt()).isEqualTo(pdfReclaimAt.truncatedTo(ChronoUnit.MICROS));

        List<PdfJob> claimedB = pdfJobQueue.claimNextBatch("worker-b", 1, 1, Duration.ofSeconds(60));
        assertThat(claimedB).hasSize(1);
        assertThat(claimedB.get(0).getLockedBy()).isEqualTo("worker-b");

        // Stale Worker A wakes up and attempts markReady / markFailedOrDeadLetter
        assertThat(pdfJobQueue.markReady(job.getId(), "worker-a", "stale-key", "b".repeat(64), 123L)).isFalse();
        assertThat(pdfJobQueue.markFailedOrDeadLetter(job.getId(), "worker-a", "stale error", Instant.now().plusNanos(999)))
                .isFalse();

        PdfJob stillOwnedByB = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(stillOwnedByB.getStatus()).isEqualTo(PdfJobStatus.PROCESSING);
        assertThat(stillOwnedByB.getLockedBy()).isEqualTo("worker-b");
        assertThat(stillOwnedByB.getArtifactKey()).isNull();
        assertThat(stillOwnedByB.getEtag()).isNull();
        assertThat(stillOwnedByB.getSizeBytes()).isNull();
        assertThat(stillOwnedByB.getLastError()).doesNotContain("stale error");

        // Current lease owner Worker B succeeds
        assertThat(pdfJobQueue.markReady(job.getId(), "worker-b", "fresh-key", "c".repeat(64), 456L)).isTrue();
        PdfJob finishedPdf = pdfJobRepository.findById(job.getId()).orElseThrow();
        assertThat(finishedPdf.getStatus()).isEqualTo(PdfJobStatus.READY);
        assertThat(finishedPdf.getArtifactKey()).isEqualTo("fresh-key");

        // Verify worker ownership fencing on EmailOutboxQueue as well
        EmailOutbox email = emailOutboxQueue.enqueue(
                TENANT_1, "email-fence-1", "ap@acme.test", "Invoice INV-FENCE-1", "<p>Hi</p>", invoiceId);
        assertThat(emailOutboxQueue.claimNextBatch("mail-a", 1, 1, Duration.ofSeconds(1))).hasSize(1);

        jdbcTemplate.update(
                "UPDATE notification.email_outbox SET locked_until = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), email.getId());
        Instant emailReclaimAt = Instant.now().minusMillis(10).plusNanos(654);
        assertThat(emailOutboxQueue.reclaimExpiredLeases(emailReclaimAt)).isEqualTo(1);
        assertThat(emailOutboxRepository.findById(email.getId()).orElseThrow().getNextRunAt())
                .isEqualTo(emailReclaimAt.truncatedTo(ChronoUnit.MICROS));
        assertThat(emailOutboxQueue.claimNextBatch("mail-b", 1, 1, Duration.ofSeconds(60))).hasSize(1);

        assertThat(emailOutboxQueue.markSent(email.getId(), "mail-a")).isFalse();
        assertThat(emailOutboxQueue.markFailedOrDeadLetter(email.getId(), "mail-a", "stale mail error", Instant.now().plusNanos(321)))
                .isFalse();

        EmailOutbox stillOwnedEmail = emailOutboxRepository.findById(email.getId()).orElseThrow();
        assertThat(stillOwnedEmail.getStatus()).isEqualTo(EmailStatus.PROCESSING);
        assertThat(stillOwnedEmail.getLockedBy()).isEqualTo("mail-b");
        assertThat(stillOwnedEmail.getLastError()).doesNotContain("stale mail error");

        Instant nanosecondNow = Instant.now().plusNanos(555);
        assertThat(emailOutboxQueue.markFailedOrDeadLetter(email.getId(), "mail-b", "transient smtp error", nanosecondNow))
                .isTrue();
        EmailOutbox retriedEmail = emailOutboxRepository.findById(email.getId()).orElseThrow();
        assertThat(retriedEmail.getStatus()).isEqualTo(EmailStatus.PENDING);
        assertThat(retriedEmail.getUpdatedAt()).isEqualTo(nanosecondNow.truncatedTo(ChronoUnit.MICROS));

        jdbcTemplate.update(
                "UPDATE notification.email_outbox SET next_run_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), email.getId());
        assertThat(emailOutboxQueue.claimNextBatch("mail-b", 1, 1, Duration.ofSeconds(60))).hasSize(1);
        assertThat(emailOutboxQueue.markSent(email.getId(), "mail-b")).isTrue();
        assertThat(emailOutboxRepository.findById(email.getId()).orElseThrow().getStatus()).isEqualTo(EmailStatus.SENT);
    }

    @Test
    void reEnqueueReadyJobWithExpiredOrMissingArtifactResetsToPendingAndRerenders() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        InvoiceSnapshot initialSnapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2026-4001", 5L);
        InvoiceSnapshot refreshedSnapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2026-4001", 5L);
        refreshedSnapshot.setCustomerName("Globex Renewed Corp");

        String viewerApim = apimJwt("viewer-1", "viewer@t1.test");
        String viewerWs = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER);

        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(initialSnapshot)));
        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(initialSnapshot)));
        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(refreshedSnapshot)));
        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(refreshedSnapshot)));

        MvcResult firstEnqueue = mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID jobId = UUID.fromString(objectMapper.readTree(firstEnqueue.getResponse().getContentAsString())
                .get("jobId").asText());

        // Worker renders initial artifact -> READY
        assertThat(pdfJobWorker.processOnce()).isEqualTo(1);
        PdfJob readyJob = pdfJobRepository.findById(jobId).orElseThrow();
        assertThat(readyJob.getStatus()).isEqualTo(PdfJobStatus.READY);

        // Valid artifact still returns 200 OK
        mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.status").value("READY"));

        // Case 1: artifact expired past 24h TTL -> re-enqueue resets READY -> PENDING and returns 202 Accepted
        jdbcTemplate.update(
                "UPDATE notification.pdf_artifacts SET expires_at = ? WHERE artifact_key = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), readyJob.getArtifactKey());
        jdbcTemplate.update(
                "UPDATE notification.pdf_jobs SET last_error = 'stale note' WHERE id = ?", jobId);

        mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0));

        PdfJob resetJob = pdfJobRepository.findById(jobId).orElseThrow();
        assertThat(resetJob.getArtifactKey()).isNull();
        assertThat(resetJob.getEtag()).isNull();
        assertThat(resetJob.getSizeBytes()).isNull();
        assertThat(resetJob.getLastError()).isNull();
        assertThat(resetJob.getInvoiceSnapshotJson()).contains("Globex Renewed Corp");

        // Worker renders the reset job back to READY with the refreshed snapshot
        assertThat(pdfJobWorker.processOnce()).isEqualTo(1);
        PdfJob reRendered = pdfJobRepository.findById(jobId).orElseThrow();
        assertThat(reRendered.getStatus()).isEqualTo(PdfJobStatus.READY);

        MvcResult dlResult = mockMvc.perform(get("/api/v1/invoices/{invoiceId}/pdf/jobs/{jobId}/download", invoiceId, jobId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andReturn();
        try (PdfReader reader = new PdfReader(dlResult.getResponse().getContentAsByteArray())) {
            assertThat(new PdfTextExtractor(reader).getTextFromPage(1)).contains("Globex Renewed Corp");
        }

        // Case 2: artifact row completely missing -> re-enqueue resets READY -> PENDING and returns 202 Accepted
        jdbcTemplate.update("DELETE FROM notification.pdf_artifacts WHERE artifact_key = ?", reRendered.getArtifactKey());
        mockMvc.perform(post("/api/v1/invoices/{invoiceId}/pdf/jobs", invoiceId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(pdfJobWorker.processOnce()).isEqualTo(1);
        assertThat(pdfJobRepository.findById(jobId).orElseThrow().getStatus()).isEqualTo(PdfJobStatus.READY);

        mockServer.verify();
    }

    @Test
    void nilTenantIsRejectedByDatabaseCheckConstraints() {
        Instant now = Instant.now();
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO notification.pdf_jobs (id, tenant_id, invoice_id, invoice_version, invoice_snapshot_json, status, attempts, max_attempts, next_run_at, requested_by_sub, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 0, '{}', 'PENDING', 0, 3, ?, 'sub', ?, ?)",
                UUID.randomUUID(), NIL_TENANT, UUID.randomUUID(),
                Timestamp.from(now), Timestamp.from(now), Timestamp.from(now)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO notification.pdf_artifacts (artifact_key, tenant_id, content, etag, created_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                "nil-key", NIL_TENANT, new byte[]{1, 2, 3}, "a".repeat(64), Timestamp.from(now)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO notification.email_outbox (id, tenant_id, idempotency_key, recipient_email, subject, body_html, status, attempts, max_attempts, next_run_at, created_at, updated_at) "
                        + "VALUES (?, ?, 'k', 'a@b.test', 'subj', '<p>hi</p>', 'PENDING', 0, 3, ?, ?, ?)",
                UUID.randomUUID(), NIL_TENANT,
                Timestamp.from(now), Timestamp.from(now), Timestamp.from(now)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void invoiceIssuedEmailAttachesGeneratedPdfRejectsCrossTenantAndRejectsMismatchOrDraft() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        UUID draftId = UUID.randomUUID();
        UUID otherTenantInvoiceId = UUID.randomUUID();
        String acctApim = apimJwt("acct-pdf", "acct-pdf@t1.test");
        String acctWs = workspaceJwt("acct-pdf", TENANT_1, WorkspaceRole.ACCOUNTANT);

        // Register all MockRestServiceServer expectations upfront in call order
        InvoiceSnapshot foreignSnapshot = sampleInvoice(otherTenantInvoiceId, TENANT_2, "INV-FOREIGN-1", 1L);
        foreignSnapshot.setStatus("SENT");
        InvoiceSnapshot sentSnapshot = sampleInvoice(invoiceId, TENANT_1, "INV-2027-9001", 2L);
        sentSnapshot.setStatus("SENT");
        InvoiceSnapshot draftSnapshot = sampleInvoice(draftId, TENANT_1, "DRAFT", 1L);
        draftSnapshot.setStatus("DRAFT");

        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + otherTenantInvoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(foreignSnapshot)));
        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(sentSnapshot)));
        mockServer.expect(ExpectedCount.once(), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + draftId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(draftSnapshot)));
        mockServer.expect(ExpectedCount.times(2), requestTo(INVOICE_SERVICE_URL + "/api/v1/invoices/" + invoiceId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.OK)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(objectMapper.writeValueAsString(sentSnapshot)));

        // 1. Cross-tenant invoice snapshot is rejected with 404
        mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "invoiceId", otherTenantInvoiceId.toString(),
                                "customerEmail", "accounts@globex.test",
                                "attachPdf", true
                        ))))
                .andExpect(status().isNotFound());

        // 2. Recipient email mismatch is rejected with 400 even when attachPdf=false
        mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "invoiceId", invoiceId.toString(),
                                "customerEmail", "attacker@evil.test",
                                "attachPdf", false
                        ))))
                .andExpect(status().isBadRequest());

        // 3. DRAFT invoice is rejected with 409 even when attachPdf=false
        mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "invoiceId", draftId.toString(),
                                "customerEmail", "accounts@globex.test",
                                "attachPdf", false
                        ))))
                .andExpect(status().isConflict());

        // 4. Valid attachPdf=true enqueues snapshot + safe filename and omits raw bodyHtml/snapshotJson from HTTP JSON
        MvcResult withPdfRes = mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .header("Idempotency-Key", "pdf-attach-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "invoiceId", invoiceId.toString(),
                                "customerEmail", "accounts@globex.test",
                                "attachPdf", true
                        ))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.hasAttachment").value(true))
                .andExpect(jsonPath("$.attachmentFilename").value("INV-2027-9001.pdf"))
                .andReturn();

        JsonNode withPdfJson = objectMapper.readTree(withPdfRes.getResponse().getContentAsString());
        assertThat(withPdfJson.has("bodyHtml")).isFalse();
        assertThat(withPdfJson.has("invoiceSnapshotJson")).isFalse();

        // Dispatch through enabled SMTP worker -> verify real PDF bytes attached
        JavaMailSender capturingSender = mock(JavaMailSender.class);
        when(capturingSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(capturingSender);

        MailProperties enabledProps = new MailProperties();
        enabledProps.setEnabled(true);
        enabledProps.setFrom("billing@invox.test");
        enabledProps.setMaxAttempts(3);

        EmailOutboxWorker smtpWorker = new EmailOutboxWorker(
                emailOutboxQueue, provider, enabledProps, pdfGeneratorService, objectMapper);
        try {
            assertThat(smtpWorker.processOnce()).isEqualTo(1);
            ArgumentCaptor<MimeMessage> msgCaptor = ArgumentCaptor.forClass(MimeMessage.class);
            verify(capturingSender).send(msgCaptor.capture());

            MimeMessage sentMsg = msgCaptor.getValue();
            sentMsg.saveChanges();
            assertThat(sentMsg.getContent()).isInstanceOf(Multipart.class);
            byte[] pdfBytes = extractPdfAttachment((Multipart) sentMsg.getContent(), "INV-2027-9001.pdf");
            assertThat(pdfBytes).isNotNull();
            try (PdfReader reader = new PdfReader(pdfBytes)) {
                String text = new PdfTextExtractor(reader).getTextFromPage(1);
                assertThat(text).contains("INV-2027-9001").contains("Globex Corporation").contains("Enterprise Design System");
            }
        } finally {
            smtpWorker.shutdown();
        }

        // 5. attachPdf=false sends HTML-only without attachment while still validating authoritative snapshot
        mockMvc.perform(post("/api/v1/notifications/emails/invoice-issued")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .header("Idempotency-Key", "pdf-attach-none-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "invoiceId", invoiceId.toString(),
                                "customerEmail", "accounts@globex.test",
                                "attachPdf", false
                        ))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.hasAttachment").value(false))
                .andExpect(jsonPath("$.attachmentFilename").doesNotExist());

        // Drain the null-snapshot outbox row through enabled SMTP worker -> verify non-multipart HTML-only send (no NPE)
        JavaMailSender htmlOnlySender = mock(JavaMailSender.class);
        when(htmlOnlySender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> htmlOnlyProvider = mock(ObjectProvider.class);
        when(htmlOnlyProvider.getIfAvailable()).thenReturn(htmlOnlySender);

        EmailOutboxWorker htmlOnlyWorker = new EmailOutboxWorker(
                emailOutboxQueue, htmlOnlyProvider, enabledProps, pdfGeneratorService, objectMapper);
        try {
            assertThat(htmlOnlyWorker.processOnce()).isEqualTo(1);
            ArgumentCaptor<MimeMessage> htmlCaptor = ArgumentCaptor.forClass(MimeMessage.class);
            verify(htmlOnlySender).send(htmlCaptor.capture());
            MimeMessage htmlOnlyMsg = htmlCaptor.getValue();
            htmlOnlyMsg.saveChanges();
            assertThat(htmlOnlyMsg.getContent()).isNotInstanceOf(Multipart.class);
            assertThat(String.valueOf(htmlOnlyMsg.getContent())).contains("INV-2027-9001").doesNotContain("PDF copy attached");
        } finally {
            htmlOnlyWorker.shutdown();
        }

        mockServer.verify();
    }

    private static byte[] extractPdfAttachment(Multipart multipart, String expectedFilename) throws Exception {
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            Object content = part.getContent();
            if (content instanceof Multipart nested) {
                byte[] found = extractPdfAttachment(nested, expectedFilename);
                if (found != null) {
                    return found;
                }
            } else if (expectedFilename.equals(part.getFileName())) {
                return part.getInputStream().readAllBytes();
            }
        }
        return null;
    }

    private static InvoiceSnapshot sampleInvoice(UUID invoiceId, UUID tenantId, String number, long version) {
        return InvoiceSnapshot.builder()
                .id(invoiceId)
                .tenantId(tenantId)
                .workspaceName("Invox Enterprise")
                .invoiceNumber(number)
                .customerId(UUID.randomUUID())
                .customerName("Globex Corporation")
                .customerEmail("accounts@globex.test")
                .customerAddress("742 Evergreen Terrace\nSpringfield")
                .currency("USD")
                .status("ISSUED")
                .overdue(false)
                .issueDate(LocalDate.of(2026, 12, 10))
                .dueDate(LocalDate.of(2027, 1, 9))
                .subtotal(new BigDecimal("3200.00"))
                .discountAmount(BigDecimal.ZERO)
                .taxTotal(new BigDecimal("320.00"))
                .totalAmount(new BigDecimal("3520.00"))
                .amountPaid(BigDecimal.ZERO)
                .balanceDue(new BigDecimal("3520.00"))
                .notes("Please remit within 30 days.")
                .paymentInstructions("ACH Routing 121000358 / Acct 100200300")
                .version(version)
                .items(List.of(
                        InvoiceItemSnapshot.builder()
                                .id(UUID.randomUUID())
                                .description("Enterprise Design System")
                                .sku("DS-01")
                                .unit("pkg")
                                .quantity(new BigDecimal("1"))
                                .unitPrice(new BigDecimal("2000.00"))
                                .taxRate(new BigDecimal("10"))
                                .lineSubtotal(new BigDecimal("2000.00"))
                                .lineTax(new BigDecimal("200.00"))
                                .lineTotal(new BigDecimal("2200.00"))
                                .sortOrder(0)
                                .build(),
                        InvoiceItemSnapshot.builder()
                                .id(UUID.randomUUID())
                                .description("SSO Hardening Sprint")
                                .sku("SEC-02")
                                .unit("hrs")
                                .quantity(new BigDecimal("8"))
                                .unitPrice(new BigDecimal("150.00"))
                                .taxRate(new BigDecimal("10"))
                                .lineSubtotal(new BigDecimal("1200.00"))
                                .lineTax(new BigDecimal("120.00"))
                                .lineTotal(new BigDecimal("1320.00"))
                                .sortOrder(1)
                                .build()
                ))
                .build();
    }

    private static String apimJwt(String sub, String email) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(APIM_ISSUER)
                .subject(sub)
                .claim("email", email)
                .issueTime(java.util.Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(java.util.Date.from(Instant.now().plusSeconds(600)))
                .build();
        return sign(claims, APIM_KEY_PAIR, "apim-1");
    }

    private static String workspaceJwt(String sub, UUID tenantId, WorkspaceRole role) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(WORKSPACE_ISSUER)
                .subject(sub)
                .claim("tenant_id", tenantId.toString())
                .claim("role", role.name())
                .claim("membership_ver", 1L)
                .issueTime(java.util.Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(java.util.Date.from(Instant.now().plusSeconds(600)))
                .build();
        return sign(claims, WORKSPACE_KEY_PAIR, "ws-1");
    }

    private static String sign(JWTClaimsSet claims, KeyPair keyPair, String kid) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(),
                    claims
            );
            jwt.sign(new RSASSASigner((RSAPrivateKey) keyPair.getPrivate()));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test JWT", ex);
        }
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String toPem(KeyPair keyPair) {
        String encoded = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keyPair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + encoded + "\n-----END PUBLIC KEY-----";
    }
}
