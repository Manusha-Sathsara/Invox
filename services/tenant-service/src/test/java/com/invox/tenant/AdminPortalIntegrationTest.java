package com.invox.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.AuditAction;
import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.entity.Tenant;
import com.invox.tenant.entity.TenantStatus;
import com.invox.tenant.repository.AuditLogRepository;
import com.invox.tenant.repository.InvitationRepository;
import com.invox.tenant.repository.MembershipRepository;
import com.invox.tenant.repository.TenantRepository;
import com.invox.tenant.security.TokenHashUtil;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminPortalIntegrationTest {

    private static final String APIM_ISSUER = "wso2.org/products/am";
    private static final KeyPair APIM_KEY_PAIR = generateRsaKeyPair();

    @DynamicPropertySource
    static void registerApimProperties(DynamicPropertyRegistry registry) {
        String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(APIM_KEY_PAIR.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        registry.add("invox.security.apim-assertion.issuer", () -> APIM_ISSUER);
        registry.add("invox.security.apim-assertion.public-key-pem", () -> pubPem);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Autowired
    private InvitationRepository invitationRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @BeforeEach
    void cleanDatabase() {
        auditLogRepository.deleteAll();
        invitationRepository.deleteAll();
        membershipRepository.deleteAll();
        tenantRepository.deleteAll();
    }

    @Test
    void identityMeReturnsEligibilityAndActiveStateWithoutLeakingAuthMetadata() throws Exception {
        String regularJwt = apimJwt("user-1", "customer@acme.test", List.of(), "openid profile email");
        String eligibleOnlyJwt = apimJwt("admin-1", "ops@invox.io", List.of("InvoxSuperAdmin"), "openid profile email");
        String activeReadJwt = apimJwt("admin-1", "ops@invox.io", List.of("InvoxSuperAdmin"), "openid profile email invox:admin:read");

        MvcResult regularRes = mockMvc.perform(get("/api/v1/tenants/me")
                        .header("X-JWT-Assertion", regularJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sub").value("user-1"))
                .andExpect(jsonPath("$.email").value("customer@acme.test"))
                .andExpect(jsonPath("$.superAdminEligible").value(false))
                .andExpect(jsonPath("$.superAdminActive").value(false))
                .andReturn();
        JsonNode regularJson = objectMapper.readTree(regularRes.getResponse().getContentAsString());
        assertThat(regularJson.has("matchedBy")).isFalse();
        assertThat(regularJson.has("roles")).isFalse();
        assertThat(regularJson.has("scopes")).isFalse();

        // Eligible via role, but normal login scopes only -> superAdminEligible=true, superAdminActive=false
        mockMvc.perform(get("/api/v1/tenants/me")
                        .header("X-JWT-Assertion", eligibleOnlyJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.superAdminEligible").value(true))
                .andExpect(jsonPath("$.superAdminActive").value(false));

        mockMvc.perform(get("/api/v1/admin/overview")
                        .header("X-JWT-Assertion", eligibleOnlyJwt))
                .andExpect(status().isForbidden());

        // Elevated with invox:admin:read -> superAdminActive=true
        mockMvc.perform(get("/api/v1/tenants/me")
                        .header("X-JWT-Assertion", activeReadJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.superAdminEligible").value(true))
                .andExpect(jsonPath("$.superAdminActive").value(true));
    }

    @Test
    void regularUsersAndWorkspaceOwnersAreForbiddenFromAdminEndpoints() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test", List.of(), "openid profile email");
        UUID tenantId = createWorkspace(ownerJwt, "Acme Corp", "acme-corp");

        // Workspace owner cannot call any /api/v1/admin/** route
        mockMvc.perform(get("/api/v1/admin/overview").header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/tenants").header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", tenantId)
                        .header("X-JWT-Assertion", ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Unauthorized suspension attempt"))))
                .andExpect(status().isForbidden());

        // Read-only Super Admin (invox:admin:read only) can read, but cannot suspend
        String readOnlyAdminJwt = apimJwt("admin-ro", "ro@invox.io", List.of("InvoxSuperAdmin"), "openid invox:admin:read");
        mockMvc.perform(get("/api/v1/admin/overview").header("X-JWT-Assertion", readOnlyAdminJwt))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", tenantId)
                        .header("X-JWT-Assertion", readOnlyAdminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Read-only admin trying to suspend"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void overviewKpisAndDirectoryBatchOwnersAndClampPageSize() throws Exception {
        String adminJwt = apimJwt("admin-1", "ops@invox.io", List.of("InvoxSuperAdmin"),
                "openid profile email invox:admin:read invox:admin:manage");

        // Tenant 1: 2 active owners + 1 accountant + 1 active invite + 1 expired invite
        String owner1Jwt = apimJwt("owner-1", "owner1@alpha.test", List.of(), "openid profile email");
        UUID alphaId = createWorkspace(owner1Jwt, "Alpha Studio", "alpha-studio");
        addMembership(alphaId, "owner-2", "owner2@alpha.test", WorkspaceRole.OWNER, MembershipStatus.ACTIVE);
        addMembership(alphaId, "acct-1", "acct@alpha.test", WorkspaceRole.ACCOUNTANT, MembershipStatus.ACTIVE);
        saveInvite(alphaId, "new@alpha.test", Instant.now().plusSeconds(3600));
        saveInvite(alphaId, "stale@alpha.test", Instant.now().minusSeconds(3600));

        // Tenant 2: 0 active owners (edge case)
        Tenant orphan = new Tenant();
        orphan.setName("Orphan Co");
        orphan.setSlug("orphan-co");
        orphan.setStatus(TenantStatus.ACTIVE);
        orphan.setCurrency("EUR");
        orphan = tenantRepository.save(orphan);

        // Tenant 3: DELETED (with active membership + invite that must NOT count in active KPIs)
        Tenant deleted = new Tenant();
        deleted.setName("Deleted LLC");
        deleted.setSlug("deleted-llc");
        deleted.setStatus(TenantStatus.DELETED);
        deleted.setCurrency("USD");
        deleted = tenantRepository.save(deleted);
        addMembership(deleted.getId(), "ghost-1", "ghost@deleted.test", WorkspaceRole.OWNER, MembershipStatus.ACTIVE);
        saveInvite(deleted.getId(), "ghost-invite@deleted.test", Instant.now().plusSeconds(3600));

        mockMvc.perform(get("/api/v1/admin/overview")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTenants").value(3))
                .andExpect(jsonPath("$.activeTenants").value(2))
                .andExpect(jsonPath("$.suspendedTenants").value(0))
                .andExpect(jsonPath("$.deletedTenants").value(1))
                .andExpect(jsonPath("$.totalActiveMemberships").value(3))
                .andExpect(jsonPath("$.uniqueUsers").value(3))
                .andExpect(jsonPath("$.pendingInvitations").value(1));

        // Directory clamps page size=500 -> 100 and returns batched ownerEmails cleanly for 0 and 2 owners
        MvcResult dirRes = mockMvc.perform(get("/api/v1/admin/tenants")
                        .param("size", "500")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andReturn();

        JsonNode content = objectMapper.readTree(dirRes.getResponse().getContentAsString()).get("content");
        Map<String, JsonNode> bySlug = new java.util.HashMap<>();
        for (JsonNode row : content) {
            bySlug.put(row.get("slug").asText(), row);
        }
        assertThat(bySlug.get("alpha-studio").get("activeMemberCount").asLong()).isEqualTo(3L);
        assertThat(bySlug.get("alpha-studio").get("ownerEmails")).hasSize(2);
        assertThat(bySlug.get("orphan-co").get("activeMemberCount").asLong()).isZero();
        assertThat(bySlug.get("orphan-co").get("ownerEmails")).isEmpty();

        // Filter by search query + status
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .param("q", "alpha")
                        .param("status", "ACTIVE")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].slug").value("alpha-studio"));
    }

    @Test
    void suspendAndReactivateEnforceStateMachineValidationAuditIsolationAndPostSuspensionBlocks() throws Exception {
        String adminJwt = apimJwt("admin-1", "ops@invox.io", List.of("InvoxSuperAdmin"),
                "openid profile email invox:admin:read invox:admin:manage");
        String ownerJwt = apimJwt("owner-1", "owner@beta.test", List.of(), "openid profile email");
        String outsiderJwt = apimJwt("outsider-1", "outsider@other.test", List.of(), "openid profile email");
        String inviteeJwt = apimJwt("invitee-1", "invitee@beta.test", List.of(), "openid profile email");

        UUID betaId = createWorkspace(ownerJwt, "Beta Billing", "beta-billing");
        Invitation pendingInvite = saveInvite(betaId, "invitee@beta.test", Instant.now().plusSeconds(3600));

        // 1. Validation: blank, whitespace, padded-short ("          x"), and >500 chars -> 400
        String tooLongReason = "x".repeat(501);
        for (String badReason : List.of("", "          ", "          x", "short", tooLongReason)) {
            mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", betaId)
                            .header("X-JWT-Assertion", adminJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("reason", badReason))))
                    .andExpect(status().isBadRequest());
        }

        // 2. Reactivating an already ACTIVE tenant -> 409
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/reactivate", betaId)
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Already active should conflict"))))
                .andExpect(status().isConflict());

        // 3. Suspend ACTIVE tenant -> 200 SUSPENDED
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", betaId)
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Suspected fraud investigation #402"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));

        // Duplicate suspend -> 409 (no duplicate audit entries)
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", betaId)
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Duplicate suspend must fail"))))
                .andExpect(status().isConflict());

        // 4. Post-suspension checks:
        // Member receives 403 with errorCode=TENANT_SUSPENDED
        mockMvc.perform(post("/api/v1/tenants/beta-billing/context-token")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TENANT_SUSPENDED"));

        // Non-member receives generic 403 without TENANT_SUSPENDED (prevents slug enumeration)
        MvcResult outsiderRes = mockMvc.perform(post("/api/v1/tenants/beta-billing/context-token")
                        .header("X-JWT-Assertion", outsiderJwt))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(objectMapper.readTree(outsiderRes.getResponse().getContentAsString()).has("errorCode")).isFalse();

        // Pending invitation acceptance fails cleanly with 409 + TENANT_SUSPENDED
        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", inviteeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", pendingInvite.getId()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TENANT_SUSPENDED"));

        // 5. Reactivate SUSPENDED tenant -> 200 ACTIVE
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/reactivate", betaId)
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Fraud review cleared by compliance"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 6. Audit isolation: workspace owner can mint token again, but MUST NOT see PLATFORM_ONLY entries
        MvcResult wsTokenRes = mockMvc.perform(post("/api/v1/tenants/beta-billing/context-token")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andReturn();
        String ownerWsToken = objectMapper.readTree(wsTokenRes.getResponse().getContentAsString()).get("token").asText();

        MvcResult ownerAuditRes = mockMvc.perform(get("/api/v1/tenants/current/audit-logs")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isOk())
                .andReturn();
        String ownerAuditJson = ownerAuditRes.getResponse().getContentAsString();
        assertThat(ownerAuditJson)
                .doesNotContain("TENANT_SUSPENDED")
                .doesNotContain("TENANT_REACTIVATED")
                .doesNotContain("Suspected fraud investigation #402");

        // Platform admin audit log DOES see PLATFORM_ONLY entries and supports actor email search
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("visibility", "PLATFORM_ONLY")
                        .param("actor", "ops@invox")
                        .param("size", "250")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(2));

        // 7. Deleted tenant cannot be suspended or reactivated (409)
        Tenant deleted = new Tenant();
        deleted.setName("Gone Co");
        deleted.setSlug("gone-co");
        deleted.setStatus(TenantStatus.DELETED);
        deleted.setCurrency("USD");
        deleted = tenantRepository.save(deleted);

        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", deleted.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Cannot suspend deleted tenant"))))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/admin/tenants/{id}/reactivate", deleted.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Cannot reactivate deleted tenant"))))
                .andExpect(status().isConflict());
    }

    @Test
    void platformAuditRedactsSensitiveTenantFieldsAndRejectsDisallowedSortProperties() throws Exception {
        String adminJwt = apimJwt("admin-1", "ops@invox.io", List.of("InvoxSuperAdmin"),
                "openid profile email invox:admin:read invox:admin:manage");
        String ownerJwt = apimJwt("owner-1", "owner@gamma.test", List.of(), "openid profile email");

        MvcResult created = mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Gamma Exports",
                                "slug", "gamma-exports",
                                "taxId", "VAT-SECRET-99",
                                "address", "42 Confidential Way",
                                "bankInstructions", "WIRE-IBAN-SECRET-7788"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID gammaId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());

        mockMvc.perform(post("/api/v1/admin/tenants/{id}/suspend", gammaId)
                        .header("X-JWT-Assertion", adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Compliance audit check #901"))))
                .andExpect(status().isOk());

        // Platform audit log must NOT expose bankInstructions, taxId, or address from either WORKSPACE or PLATFORM_ONLY entries
        MvcResult auditRes = mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("tenantId", gammaId.toString())
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk())
                .andReturn();
        String auditBody = auditRes.getResponse().getContentAsString();
        assertThat(auditBody)
                .contains("Compliance audit check #901")
                .doesNotContain("WIRE-IBAN-SECRET-7788")
                .doesNotContain("VAT-SECRET-99")
                .doesNotContain("42 Confidential Way");

        // Disallowed sort properties return 400 (never 500); allowlisted properties return 200
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .param("sort", "nonExistentField,asc")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("sort", "beforeJson,desc")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/tenants")
                        .param("sort", "name,asc")
                        .header("X-JWT-Assertion", adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    void platformOperatorCannotCreateJoinOrAccessCustomerWorkspaces() throws Exception {
        String ownerJwt = apimJwt("owner-iso", "owner-iso@acme.test", List.of(), "openid profile email");
        String operatorJwt = apimJwt("ops-iso", "ops-iso@invox.io", List.of("InvoxSuperAdmin"), "openid profile email");

        UUID tenantId = createWorkspace(ownerJwt, "Delta Studio", "delta-studio");
        // Even if a legacy membership row or pending invite exists for the operator, operator isolation holds
        addMembership(tenantId, "ops-iso", "ops-iso@invox.io", WorkspaceRole.ADMIN, MembershipStatus.ACTIVE);
        Invitation invite = saveInvite(tenantId, "ops-iso@invox.io", Instant.now().plusSeconds(3600));

        // 1. Operator cannot create a customer workspace
        mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", operatorJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Ops Private", "slug", "ops-private"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PLATFORM_OPERATOR_RESTRICTED"));

        // 2. Operator cannot mint a workspace context token
        mockMvc.perform(post("/api/v1/tenants/delta-studio/context-token")
                        .header("X-JWT-Assertion", operatorJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PLATFORM_OPERATOR_RESTRICTED"));

        // 3. Operator cannot accept a workspace invitation
        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", operatorJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", invite.getId().toString()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PLATFORM_OPERATOR_RESTRICTED"));

        // 4. Operator sees empty workspace and pending-invitation lists
        mockMvc.perform(get("/api/v1/tenants/my-workspaces")
                        .header("X-JWT-Assertion", operatorJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/tenants/invitations/me")
                        .header("X-JWT-Assertion", operatorJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // 5. Operator can still cleanly decline an accidental invite
        mockMvc.perform(post("/api/v1/tenants/invitations/{id}/decline", invite.getId())
                        .header("X-JWT-Assertion", operatorJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));
    }

    private UUID createWorkspace(String apimJwt, String name, String slug) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", apimJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name, "slug", slug))))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
    }

    private void addMembership(UUID tenantId, String sub, String email, WorkspaceRole role, MembershipStatus status) {
        Membership m = new Membership();
        m.setTenantId(tenantId);
        m.setUserSub(sub);
        m.setEmail(email);
        m.setRole(role);
        m.setStatus(status);
        m.setMembershipVer(1L);
        membershipRepository.save(m);
    }

    private Invitation saveInvite(UUID tenantId, String email, Instant expiresAt) {
        Invitation inv = new Invitation();
        inv.setTenantId(tenantId);
        inv.setEmail(email);
        inv.setRole(WorkspaceRole.ACCOUNTANT);
        inv.setTokenHash(TokenHashUtil.sha256Hex(TokenHashUtil.generateToken()));
        inv.setInvitedBySub("owner-1");
        inv.setStatus(InvitationStatus.INVITED);
        inv.setExpiresAt(expiresAt);
        return invitationRepository.save(inv);
    }

    private static String apimJwt(String sub, String email, List<String> roles, String scope) {
        try {
            JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                    .issuer(APIM_ISSUER)
                    .subject(sub)
                    .claim("email", email)
                    .claim("email_verified", true)
                    .claim("scope", scope)
                    .issueTime(Date.from(Instant.now().minusSeconds(5)))
                    .expirationTime(Date.from(Instant.now().plusSeconds(300)));
            if (roles != null && !roles.isEmpty()) {
                builder.claim("roles", roles);
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
            jwt.sign(new RSASSASigner((RSAPrivateKey) APIM_KEY_PAIR.getPrivate()));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test APIM JWT", ex);
        }
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
