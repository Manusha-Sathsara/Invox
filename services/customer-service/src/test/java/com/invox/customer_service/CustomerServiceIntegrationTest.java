package com.invox.customer_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.customer_service.repository.CustomerRepository;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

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
class CustomerServiceIntegrationTest {

    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();
    private static final KeyPair WORKSPACE_KEY_PAIR = generateRsaKeyPair();

    private static final UUID TENANT_1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TENANT_2 = UUID.fromString("22222222-2222-4222-8222-222222222222");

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
    private CustomerRepository customerRepository;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM customer.customers");
    }

    @Test
    void hibernateTenantIdIsolatesInsertSelectUpdateAndDeleteAcrossTenants() throws Exception {
        UUID customerAId = createCustomer(TENANT_1, "user-1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Alpha Corp", "alpha@t1.test", "Alice Alpha"));
        UUID customerBId = createCustomer(TENANT_2, "user-2", "u2@t2.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Beta Corp", "beta@t2.test", "Bob Beta"));

        // Verify Hibernate @TenantId populated tenant_id on INSERT even though Customer exposes no setter.
        UUID persistedTenantA = jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM customer.customers WHERE id = ?", UUID.class, customerAId);
        UUID persistedTenantB = jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM customer.customers WHERE id = ?", UUID.class, customerBId);
        assertThat(persistedTenantA).isEqualTo(TENANT_1);
        assertThat(persistedTenantB).isEqualTo(TENANT_2);

        String t1Apim = apimJwt("user-1", "u1@t1.test");
        String t1Ws = workspaceJwt("user-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        // List returns only Tenant 1's customer.
        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(customerAId.toString()))
                .andExpect(jsonPath("$.content[0].tenantId").value(TENANT_1.toString()));

        // Cross-tenant GET, PUT, archive, restore, and DELETE all return 404 ProblemDetail.
        mockMvc.perform(get("/api/v1/customers/{id}", customerBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(put("/api/v1/customers/{id}", customerBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                customerPayload("Hijacked Beta", "hacked@evil.test", "Mallory"))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/customers/{id}/archive", customerBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/customers/{id}/restore", customerBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/customers/{id}", customerBId)
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws))
                .andExpect(status().isNotFound());

        // Verify direct JPQL UPDATE and DELETE under Tenant 1 cannot mutate Tenant 2's row.
        TenantContext.set(TENANT_1, "user-1", "u1@t1.test", WorkspaceRole.ACCOUNTANT);
        try {
            Integer updatedRows = transactionTemplate.execute(status -> entityManager
                    .createQuery("UPDATE Customer c SET c.name = 'JPQL Hijack' WHERE c.id = :id")
                    .setParameter("id", customerBId)
                    .executeUpdate());
            Integer deletedRows = transactionTemplate.execute(status -> entityManager
                    .createQuery("DELETE FROM Customer c WHERE c.id = :id")
                    .setParameter("id", customerBId)
                    .executeUpdate());
            assertThat(updatedRows).isZero();
            assertThat(deletedRows).isZero();
        } finally {
            TenantContext.clear();
        }

        // Confirm Customer B is completely untouched in the DB.
        Map<String, Object> rowB = jdbcTemplate.queryForMap(
                "SELECT name, email, active, tenant_id, version FROM customer.customers WHERE id = ?",
                customerBId);
        assertThat(rowB.get("name")).isEqualTo("Beta Corp");
        assertThat(rowB.get("email")).isEqualTo("beta@t2.test");
        assertThat(rowB.get("active")).isEqualTo(true);
        assertThat(rowB.get("tenant_id")).isEqualTo(TENANT_2);
        assertThat(rowB.get("version")).isEqualTo(0L);

        // Verify fail-closed behavior when TenantContext is unset.
        TenantContext.clear();
        assertThatThrownBy(() -> customerRepository.findAll())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("TenantContext not set");
    }

    @Test
    void spoofedTenantHeaderQueryParamAndBodyTenantIdAreIgnored() throws Exception {
        UUID customerAId = createCustomer(TENANT_1, "user-1", "u1@t1.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Alpha Corp", "alpha@t1.test", "Alice"));
        createCustomer(TENANT_2, "user-2", "u2@t2.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Beta Corp", "beta@t2.test", "Bob"));

        String t1Apim = apimJwt("user-1", "u1@t1.test");
        String t1Ws = workspaceJwt("user-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .param("tenant", TENANT_2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(customerAId.toString()))
                .andExpect(jsonPath("$.content[0].tenantId").value(TENANT_1.toString()));

        Map<String, Object> spoofedBody = new LinkedHashMap<>(customerPayload(
                "Gamma Corp", "gamma@t1.test", "Grace"));
        spoofedBody.put("tenantId", TENANT_2.toString());

        MvcResult created = mockMvc.perform(post("/api/v1/customers")
                        .header("X-JWT-Assertion", t1Apim)
                        .header("X-Workspace-Token", t1Ws)
                        .header("X-Tenant-Id", TENANT_2.toString())
                        .param("tenant", TENANT_2.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(spoofedBody)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_1.toString()))
                .andReturn();

        UUID gammaId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText());
        UUID persistedTenant = jdbcTemplate.queryForObject(
                "SELECT tenant_id FROM customer.customers WHERE id = ?", UUID.class, gammaId);
        assertThat(persistedTenant).isEqualTo(TENANT_1);
    }

    @Test
    void rbacEnforcesViewerReadOnlyAndAccountantWriteAndIgnoresTokenPerms() throws Exception {
        UUID customerId = createCustomer(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Acme Corp", "billing@acme.test", "Dana"));

        String viewerApim = apimJwt("viewer-1", "viewer@t1.test");
        // Even with a spoofed perms claim, authority derivation strictly uses role=VIEWER.
        String viewerWs = workspaceJwt("viewer-1", TENANT_1, WorkspaceRole.VIEWER, List.of("customers:write"));

        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/customers/{id}", customerId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(customerId.toString()));

        String payload = objectMapper.writeValueAsString(
                customerPayload("Blocked Co", "blocked@t1.test", "No One"));

        mockMvc.perform(post("/api/v1/customers")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(put("/api/v1/customers/{id}", customerId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/customers/{id}/archive", customerId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/customers/{id}/restore", customerId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/customers/{id}", customerId)
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", viewerWs))
                .andExpect(status().isForbidden());

        // ACCOUNTANT can update, archive, restore, and delete.
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        mockMvc.perform(put("/api/v1/customers/{id}", customerId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                customerPayload("Acme Updated", "billing@acme.test", "Dana"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Updated"))
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(post("/api/v1/customers/{id}/archive", customerId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/v1/customers/{id}/restore", customerId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));

        // Missing auth -> 401; sub mismatch -> 403.
        mockMvc.perform(get("/api/v1/customers"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", viewerApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationReturns400ProblemDetailWithErrorsMap() throws Exception {
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        mockMvc.perform(post("/api/v1/customers")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "   ",
                                "email", "not-an-email"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    @Test
    void softArchiveSearchPaginationAndOptimisticLockingWorkEndToEnd() throws Exception {
        String acctApim = apimJwt("acct-1", "acct@t1.test");
        String acctWs = workspaceJwt("acct-1", TENANT_1, WorkspaceRole.ACCOUNTANT, List.of());

        UUID alphaId = createCustomer(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("Alpha Logistics", "ap@alpha.test", "Jordan Contact"));
        createCustomer(TENANT_1, "acct-1", "acct@t1.test", WorkspaceRole.ACCOUNTANT,
                customerPayload("100%_Literal Co", "literal@co.test", "Sam"));

        // DELETE soft-archives instead of removing the row.
        mockMvc.perform(delete("/api/v1/customers/{id}", alphaId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT active FROM customer.customers WHERE id = ?", Boolean.class, alphaId))
                .isFalse();

        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("active", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].name").value("100%_Literal Co"));

        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("active", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(alphaId.toString()));

        // Search matches contactPerson case-insensitively and escapes literal % and _.
        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("q", "jordan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(alphaId.toString()));

        mockMvc.perform(get("/api/v1/customers")
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .param("q", "100%_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].name").value("100%_Literal Co"));

        // Optimistic locking: update with current version succeeds, stale version yields 409 ProblemDetail.
        mockMvc.perform(put("/api/v1/customers/{id}", alphaId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Alpha Stale",
                                "email", "ap@alpha.test",
                                "version", 0
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Idempotent archive does not bump version (stays 1).
        mockMvc.perform(post("/api/v1/customers/{id}/archive", alphaId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put("/api/v1/customers/{id}", alphaId)
                        .header("X-JWT-Assertion", acctApim)
                        .header("X-Workspace-Token", acctWs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Alpha Fresh",
                                "email", "ap@alpha.test",
                                "version", 1
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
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

    private UUID createCustomer(
            UUID tenantId,
            String sub,
            String email,
            WorkspaceRole role,
            Map<String, Object> body
    ) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/customers")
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

    private static Map<String, Object> customerPayload(String name, String email, String contactPerson) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("email", email);
        map.put("phone", "+1-555-0100");
        map.put("contactPerson", contactPerson);
        map.put("country", "USA");
        map.put("addressLine1", "100 Main St");
        map.put("addressLine2", "Suite 400");
        map.put("city", "Austin");
        map.put("state", "TX");
        map.put("postalCode", "78701");
        map.put("taxId", "US-12-3456789");
        map.put("notes", "Net 30 preferred");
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
