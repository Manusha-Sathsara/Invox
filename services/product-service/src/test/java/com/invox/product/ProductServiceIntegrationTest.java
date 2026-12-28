package com.invox.product;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.product.repository.ProductRepository;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.persistence.EntityManager;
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
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
class ProductServiceIntegrationTest {

    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair WORKSPACE_KEY_PAIR = generateRsaKeyPair();

    private static final UUID TENANT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TENANT_2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID NIL_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @DynamicPropertySource
    static void registerSecurityProperties(DynamicPropertyRegistry registry) {
        registry.add("invox.security.apim-assertion.issuer", () -> APIM_ISSUER);
        registry.add("invox.security.apim-assertion.public-key-pem", () -> toPem(APIM_KEY_PAIR));
        registry.add("invox.security.workspace-token.issuer", () -> WORKSPACE_ISSUER);
        registry.add("invox.security.workspace-token.public-key-pem", () -> toPem(WORKSPACE_KEY_PAIR));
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
    private ProductRepository productRepository;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM product.products");
    }

    @Test
    void hibernateTenantIdIsolatesInsertSelectUpdateDeleteAndSpoofedTenantHeaders() throws Exception {
        UUID productAId = createProduct(TENANT_1, "user-1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("SKU-ALPHA", "Alpha Plan", "Starter tier", "29.00", "month", "5.00"));
        UUID productBId = createProduct(TENANT_2, "user-2", "u2@t2.test", WorkspaceRole.ACCOUNTANT,
                productPayload("SKU-BETA", "Beta Plan", "Enterprise tier", "199.00", "month", "10.00"));

        UUID persistedTenantA = jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM product.products WHERE id = ?", UUID.class, productAId);
        UUID persistedTenantB = jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM product.products WHERE id = ?", UUID.class, productBId);
        assertThat(persistedTenantA).isEqualTo(TENANT_1);
        assertThat(persistedTenantB).isEqualTo(TENANT_2);

        String t1Apim = apimJwt("user-1", "u1@t1.test");
        String t1Ws = workspaceJwt("user-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        // List under Tenant 1 returns only Tenant 1's product even with spoofed X-Tenant-Id and ?tenant=.
        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .param("tenant", TENANT_2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(productAId.toString()))
                .andExpect(jsonPath("$.content[0].tenantId").value(TENANT_1.toString()))
                .andExpect(jsonPath("$.content[0].currency").doesNotExist());

        // Cross-tenant GET, PUT, archive, restore, and DELETE return 404 ProblemDetail.
        mockMvc.perform(get("/api/v1/products/{id}", productBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(put("/api/v1/products/{id}", productBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                productPayload("HIJACK", "Hijacked", "Bad", "1.00", "unit", "0.00"))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/products/{id}/archive", productBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/products/{id}/restore", productBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/products/{id}", productBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        // Spoofed tenantId in request body and header on POST is ignored.
        Map<String, Object> spoofedBody = new LinkedHashMap<>(
                productPayload("SKU-GAMMA", "Gamma", "Body spoof", "10.00", "unit", "0.00"));
        spoofedBody.put("tenantId", TENANT_2.toString());

        MvcResult created = mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .param("tenant", TENANT_2.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(spoofedBody)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_1.toString()))
                .andExpect(jsonPath("$.currency").doesNotExist())
                .andReturn();

        UUID gammaId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM product.products WHERE id = ?", UUID.class, gammaId))
                .isEqualTo(TENANT_1);

        // Direct JPQL UPDATE and DELETE under Tenant 1 cannot touch Tenant 2's row.
        TenantContext.set(TENANT_1, "user-1", "u1@t1.test", WorkspaceRole.ACCOUNTANT);
        try {
            Integer updatedRows = transactionTemplate.execute(status -> entityManager
                    .createQuery("UPDATE Product p SET p.name = 'JPQL Hijack' WHERE p.id = :id")
                    .setParameter("id", productBId)
                    .executeUpdate());
            Integer deletedRows = transactionTemplate.execute(status -> entityManager
                    .createQuery("DELETE FROM Product p WHERE p.id = :id")
                    .setParameter("id", productBId)
                    .executeUpdate());
            assertThat(updatedRows).isZero();
            assertThat(deletedRows).isZero();
        } finally {
            TenantContext.clear();
        }

        Map<String, Object> rowB = jdbcTemplate.queryForMap(
                "SELECT name, unit_price, active, tenant_id, version FROM product.products WHERE id = ?",
                productBId);
        assertThat(rowB.get("name")).isEqualTo("Beta Plan");
        assertThat((BigDecimal) rowB.get("unit_price")).isEqualByComparingTo("199.00");
        assertThat(rowB.get("active")).isEqualTo(true);
        assertThat(rowB.get("tenant_id")).isEqualTo(TENANT_2);
        assertThat(rowB.get("version")).isEqualTo(0L);

        // Fail-closed behavior when TenantContext is unset.
        TenantContext.clear();
        assertThatThrownBy(() -> productRepository.findAll())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("TenantContext not set");

        // Database CHECK constraint rejects nil sentinel UUID tenant_id.
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO product.products (id, tenant_id, name, unit_price, unit, tax_rate, active, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                UUID.randomUUID(), NIL_TENANT, "Forbidden", new BigDecimal("1.00"), "unit",
                new BigDecimal("0.00"), true, 0L))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void skuIsUniquePerTenantAllowsSameSkuAcrossTenantsAndMultipleNulls() throws Exception {
        String t1Apim = apimJwt("u1", "u1@t1.test");
        String t1Ws = workspaceJwt("u1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        // Same SKU allowed in Tenant 1 and Tenant 2.
        UUID t1Id = createProduct(TENANT_1, "u1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("svc-shared", "Shared T1", "Desc 1", "50.00", "hour", "0.00"));
        UUID t2Id = createProduct(TENANT_2, "u2", "u2@t2.test", WorkspaceRole.ACCOUNTANT,
                productPayload("SVC-SHARED", "Shared T2", "Desc 2", "75.00", "hour", "10.00"));
        assertThat(t1Id).isNotEqualTo(t2Id);

        // Duplicate SKU inside Tenant 1 (case-insensitive after normalization) -> 409 ProblemDetail.
        mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                productPayload("  svc-shared  ", "Duplicate T1", null, "20.00", "unit", "0.00"))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        // Multiple NULL SKUs allowed inside the same tenant.
        UUID nullSku1 = createProduct(TENANT_1, "u1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload(null, "No SKU 1", null, "10.00", "unit", "0.00"));
        UUID nullSku2 = createProduct(TENANT_1, "u1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("   ", "No SKU 2", null, "12.00", "unit", "0.00"));
        assertThat(nullSku1).isNotEqualTo(nullSku2);

        // Updating another product to an existing SKU in the same tenant -> 409 ProblemDetail.
        mockMvc.perform(put("/api/v1/products/{id}", nullSku1)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                productPayload("svc-shared", "Clash", null, "10.00", "unit", "0.00"))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        // Updating the original product keeping its own SKU succeeds.
        mockMvc.perform(put("/api/v1/products/{id}", t1Id)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                productPayload("svc-shared", "Shared T1 Renamed", "Updated", "60.00", "hour", "5.00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("SVC-SHARED"))
                .andExpect(jsonPath("$.name").value("Shared T1 Renamed"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void rbacEnforcesViewerReadOnlyAndAccountantWriteAndIgnoresTokenPerms() throws Exception {
        UUID productId = createProduct(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("CONS-1", "Advisory", "Strategy hour", "250.00", "hour", "8.25"));

        String viewerApim = apimJwt("viewer-1", "viewer@t1.test");
        String viewerWs = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER, List.of("products:write"));

        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/products/{id}", productId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(productId.toString()));

        String payload = objectMapper.writeValueAsString(
                productPayload("BLK-1", "Blocked Item", null, "10.00", "unit", "0.00"));

        mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(put("/api/v1/products/{id}", productId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/products/{id}/archive", productId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/products/{id}/restore", productId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/products/{id}", productId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        // ACCOUNTANT can update, archive, and restore.
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        mockMvc.perform(put("/api/v1/products/{id}", productId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                productPayload("CONS-1", "Advisory Updated", "Updated", "275.00", "hour", "8.25"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Advisory Updated"))
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(post("/api/v1/products/{id}/archive", productId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/v1/products/{id}/restore", productId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        // Missing auth -> 401; sub mismatch -> 403.
        mockMvc.perform(get("/api/v1/products"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationReturns400ProblemDetailForInvalidPriceTaxRateAndName() throws Exception {
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "   ",
                                "unitPrice", -1.00,
                                "taxRate", 100.01
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.unitPrice").exists())
                .andExpect(jsonPath("$.errors.taxRate").exists());

        mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Negative Tax",
                                "unitPrice", 10.00,
                                "taxRate", -0.01
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.taxRate").exists());

        mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Missing Price"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.unitPrice").exists());
    }

    @Test
    void softArchiveRestoreSearchPaginationCapAndOptimisticLockingWorkEndToEnd() throws Exception {
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        UUID widgetId = createProduct(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("WDG-99", "Pro Widget", "Includes warranty", "49.99", "box", "7.50"));
        createProduct(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                productPayload("LIT-1", "100%_Literal Item", "Special discount", "19.00", "unit", "0.00"));

        // DELETE soft-archives instead of removing the row.
        mockMvc.perform(delete("/api/v1/products/{id}", widgetId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT active FROM product.products WHERE id = ?", Boolean.class, widgetId))
                .isFalse();

        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("active", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].name").value("100%_Literal Item"));

        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("active", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(widgetId.toString()));

        // Search matches sku, description, and escapes literal % and _.
        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("q", "wdg-99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(widgetId.toString()));

        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("q", "warranty"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(widgetId.toString()));

        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("q", "100%_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].name").value("100%_Literal Item"));

        // max-page-size caps oversized requests at 100.
        mockMvc.perform(get("/api/v1/products")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));

        // Stale version yields 409 ProblemDetail.
        mockMvc.perform(put("/api/v1/products/{id}", widgetId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Stale Update",
                                "unitPrice", 50.00,
                                "version", 0
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Idempotent archive keeps version at 1.
        mockMvc.perform(post("/api/v1/products/{id}/archive", widgetId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Restore sets active=true and bumps version to 2.
        mockMvc.perform(post("/api/v1/products/{id}/restore", widgetId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.version").value(2));

        // Update with current version succeeds and bumps version to 3.
        mockMvc.perform(put("/api/v1/products/{id}", widgetId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Pro Widget Fresh",
                                "unitPrice", 59.99,
                                "version", 2
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3));
    }

    @Test
    void actuatorProbesArePublicAndSwaggerIsDisabledOutsideLocalDev() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());

        String apim = apimJwt("viewer-1", "viewer@t1.test");
        String ws = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER, List.of());
        mockMvc.perform(get("/v3/api-docs")
                        .header("X-JWT-Assertion", apim)
                        .header("X-Workspace-Token", ws))
                .andExpect(status().isNotFound());
    }

    private UUID createProduct(
            UUID tenantId,
            String sub,
            String email,
            WorkspaceRole role,
            Map<String, Object> body
    ) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/products")
                        .header("X-JWT-Assertion", apimJwt(sub, email))
                        .header("X-Workspace-Token", workspaceJwt(sub, tenantId, role, List.of()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return UUID.fromString(json.get("id").asText());
    }

    private static Map<String, Object> productPayload(
            String sku,
            String name,
            String description,
            String unitPrice,
            String unit,
            String taxRate
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sku", sku);
        map.put("name", name);
        map.put("description", description);
        map.put("unitPrice", new BigDecimal(unitPrice));
        map.put("unit", unit);
        map.put("taxRate", new BigDecimal(taxRate));
        return map;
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

    private static String workspaceJwt(
            String sub,
            UUID tenantId,
            WorkspaceRole role,
            List<String> perms
    ) throws Exception {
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
}
