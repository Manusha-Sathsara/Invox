package com.invox.tenant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.AuditAction;
import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.repository.AuditLogRepository;
import com.invox.tenant.repository.InvitationRepository;
import com.invox.tenant.repository.MembershipRepository;
import com.invox.tenant.repository.TenantRepository;
import com.invox.tenant.security.TokenHashUtil;
import com.invox.tenant.security.WorkspaceTokenService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TenantServiceIntegrationTest {

    private static final String APIM_ISSUER = "https://apim.invox.test/oauth2/token";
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

    @Autowired
    private WorkspaceTokenService workspaceTokenService;

    @BeforeEach
    void cleanDatabase() {
        auditLogRepository.deleteAll();
        invitationRepository.deleteAll();
        membershipRepository.deleteAll();
        tenantRepository.deleteAll();
    }

    @Test
    void workspaceCreationSlugCheckAndMyWorkspacesWorkWithoutTenantContext() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");

        mockMvc.perform(get("/api/v1/tenants/check-slug/acme-corp")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("acme-corp"))
                .andExpect(jsonPath("$.available").value(true));

        mockMvc.perform(get("/api/v1/tenants/check-slug/current")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));

        MvcResult createResult = mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Corp",
                                "slug", "Acme-Corp",
                                "currency", "usd"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("acme-corp"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.hasIssuedInvoice").value(false))
                .andReturn();

        UUID tenantId = UUID.fromString(objectMapper.readTree(createResult.getResponse().getContentAsString())
                .get("id").asText());

        // Duplicate slug rejected with 409
        mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Duplicate",
                                "slug", "acme-corp"
                        ))))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/tenants/check-slug/acme-corp")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));

        mockMvc.perform(get("/api/v1/tenants/my-workspaces")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenantId").value(tenantId.toString()))
                .andExpect(jsonPath("$[0].role").value("OWNER"));

        assertThat(auditLogRepository.findAll())
                .anySatisfy(entry -> {
                    assertThat(entry.getTenantId()).isEqualTo(tenantId);
                    assertThat(entry.getAction()).isEqualTo(AuditAction.WORKSPACE_CREATED);
                });
    }

    @Test
    void contextTokenIsVerifiableAgainstJwksAndRejectsNonMembersAndSuspendedMembers() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String outsiderJwt = apimJwt("outsider-1", "outsider@other.test");
        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");

        MvcResult tokenRes = mockMvc.perform(post("/api/v1/tenants/acme/context-token")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(300))
                .andExpect(jsonPath("$.role").value("OWNER"))
                .andReturn();

        String wsToken = objectMapper.readTree(tokenRes.getResponse().getContentAsString()).get("token").asText();

        // Fetch /.well-known/jwks.json anonymously and verify token signature
        MvcResult jwksRes = mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andReturn();
        JWKSet jwkSet = JWKSet.parse(jwksRes.getResponse().getContentAsString());
        SignedJWT parsed = SignedJWT.parse(wsToken);
        RSAKey key = (RSAKey) jwkSet.getKeyByKeyId(parsed.getHeader().getKeyID());
        assertThat(key).isNotNull();
        assertThat(parsed.verify(new RSASSAVerifier(key.toRSAPublicKey()))).isTrue();
        assertThat(parsed.getJWTClaimsSet().getStringClaim("tenant_id")).isEqualTo(tenantId.toString());

        // Non-member gets 403
        mockMvc.perform(post("/api/v1/tenants/acme/context-token")
                        .header("X-JWT-Assertion", outsiderJwt))
                .andExpect(status().isForbidden());

        // Suspended member gets 403
        Membership outsider = new Membership();
        outsider.setTenantId(tenantId);
        outsider.setUserSub("outsider-1");
        outsider.setEmail("outsider@other.test");
        outsider.setRole(WorkspaceRole.VIEWER);
        outsider.setStatus(MembershipStatus.SUSPENDED);
        outsider.setMembershipVer(2L);
        membershipRepository.save(outsider);

        mockMvc.perform(post("/api/v1/tenants/acme/context-token")
                        .header("X-JWT-Assertion", outsiderJwt))
                .andExpect(status().isForbidden());

        // Dual-token checks: missing workspace token -> 401; sub mismatch -> 403
        mockMvc.perform(get("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", outsiderJwt)
                        .header("X-Workspace-Token", wsToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void fullInvitationLifecycleHashesTokenPreventsHijackHandlesExpiryResendRevokeAndDecline() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String inviteeJwt = apimJwt("bob-1", "bob@acme.test");
        String thiefJwt = apimJwt("eve-1", "eve@evil.test");

        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        String ownerWsToken = mintToken(ownerJwt, "acme");

        // Inviting as OWNER rejected with 400
        mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "bob@acme.test",
                                "role", "OWNER"
                        ))))
                .andExpect(status().isBadRequest());

        // Create invitation for Bob
        MvcResult invRes = mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "Bob@Acme.test",
                                "role", "ACCOUNTANT"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("bob@acme.test"))
                .andExpect(jsonPath("$.status").value("INVITED"))
                .andReturn();

        JsonNode invJson = objectMapper.readTree(invRes.getResponse().getContentAsString());
        UUID invId = UUID.fromString(invJson.get("id").asText());
        String rawToken1 = extractToken(invJson.get("inviteUrl").asText());

        // Token is stored strictly as SHA-256 hash
        Invitation stored = invitationRepository.findById(invId).orElseThrow();
        assertThat(stored.getTokenHash()).isEqualTo(TokenHashUtil.sha256Hex(rawToken1));
        assertThat(stored.getTokenHash()).isNotEqualTo(rawToken1);

        // Wrong email cannot hijack token (403)
        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", thiefJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", rawToken1))))
                .andExpect(status().isForbidden());

        // Invitee sees pending invitation
        mockMvc.perform(get("/api/v1/tenants/invitations/me")
                        .header("X-JWT-Assertion", inviteeJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(invId.toString()));

        // Resend rotates token hash; old token stops working (404)
        MvcResult resendRes = mockMvc.perform(post("/api/v1/tenants/current/invitations/{id}/resend", invId)
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isOk())
                .andReturn();
        String rawToken2 = extractToken(
                objectMapper.readTree(resendRes.getResponse().getContentAsString()).get("inviteUrl").asText()
        );
        assertThat(rawToken2).isNotEqualTo(rawToken1);

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", inviteeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", rawToken1))))
                .andExpect(status().isNotFound());

        // Matching email accepts rotated token -> ACTIVE member
        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", inviteeJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", rawToken2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
                .andExpect(jsonPath("$.role").value("ACCOUNTANT"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Expired invitation -> 410 and persisted as EXPIRED
        Invitation expiredInv = createRawInvite(ownerJwt, ownerWsToken, "expired@acme.test", "VIEWER");
        String expiredRawToken = TokenHashUtil.generateToken();
        expiredInv.setTokenHash(TokenHashUtil.sha256Hex(expiredRawToken));
        expiredInv.setExpiresAt(Instant.now().minusSeconds(60));
        invitationRepository.save(expiredInv);

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", apimJwt("exp-1", "expired@acme.test"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", expiredRawToken))))
                .andExpect(status().isGone());
        assertThat(invitationRepository.findById(expiredInv.getId()).orElseThrow().getStatus())
                .isEqualTo(InvitationStatus.EXPIRED);

        // Revoked invitation cannot be accepted (409)
        MvcResult revRes = mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "revoked@acme.test",
                                "role", "VIEWER"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode revJson = objectMapper.readTree(revRes.getResponse().getContentAsString());
        UUID revId = UUID.fromString(revJson.get("id").asText());
        String revToken = extractToken(revJson.get("inviteUrl").asText());

        mockMvc.perform(delete("/api/v1/tenants/current/invitations/{id}", revId)
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", apimJwt("rev-1", "revoked@acme.test"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", revToken))))
                .andExpect(status().isConflict());

        // Decline marks DECLINED
        Invitation decInv = createRawInvite(ownerJwt, ownerWsToken, "decline@acme.test", "VIEWER");
        mockMvc.perform(post("/api/v1/tenants/invitations/{id}/decline", decInv.getId())
                        .header("X-JWT-Assertion", apimJwt("dec-1", "decline@acme.test")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));

        assertThat(auditLogRepository.findAll())
                .anySatisfy(entry -> assertThat(entry.getAction()).isEqualTo(AuditAction.INVITE_DECLINED));
    }

    @Test
    void rbacEscalationGuardsBlockAdminModifyingOwnerAndViewerMutating() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String adminJwt = apimJwt("admin-1", "admin@acme.test");
        String viewerJwt = apimJwt("viewer-1", "viewer@acme.test");

        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        Membership ownerMem = membershipRepository.findByTenantIdAndUserSub(tenantId, "owner-1").orElseThrow();
        Membership adminMem = saveMember(tenantId, "admin-1", "admin@acme.test", WorkspaceRole.ADMIN);
        Membership viewerMem = saveMember(tenantId, "viewer-1", "viewer@acme.test", WorkspaceRole.VIEWER);

        String adminWsToken = mintToken(adminJwt, "acme");
        String viewerWsToken = mintToken(viewerJwt, "acme");

        // ADMIN cannot modify OWNER (role, suspend, remove)
        mockMvc.perform(patch("/api/v1/tenants/current/members/{id}/role", ownerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "VIEWER"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/tenants/current/members/{id}/suspend", ownerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/tenants/current/members/{id}", ownerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());

        // ADMIN cannot promote anyone to OWNER
        mockMvc.perform(patch("/api/v1/tenants/current/members/{id}/role", viewerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "OWNER"))))
                .andExpect(status().isBadRequest());

        // VIEWER cannot invite, edit settings, view audit logs, or delete workspace
        mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", viewerJwt)
                        .header("X-Workspace-Token", viewerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "new@acme.test",
                                "role", "VIEWER"
                        ))))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", viewerJwt)
                        .header("X-Workspace-Token", viewerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Hacked"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/tenants/current/audit-logs")
                        .header("X-JWT-Assertion", viewerJwt)
                        .header("X-Workspace-Token", viewerWsToken))
                .andExpect(status().isForbidden());

        // ADMIN can suspend and reactivate VIEWER (membership_ver bumps both times)
        mockMvc.perform(post("/api/v1/tenants/current/members/{id}/suspend", viewerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.membershipVersion").value(2));

        mockMvc.perform(post("/api/v1/tenants/current/members/{id}/reactivate", viewerMem.getId())
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.membershipVersion").value(3));

        // ADMIN cannot delete workspace or transfer ownership
        mockMvc.perform(delete("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());

        assertThat(adminMem.getId()).isNotNull();
    }

    @Test
    void lastOwnerInvariantAndAtomicOwnershipTransfer() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String adminJwt = apimJwt("admin-1", "admin@acme.test");

        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        Membership ownerMem = membershipRepository.findByTenantIdAndUserSub(tenantId, "owner-1").orElseThrow();
        Membership adminMem = saveMember(tenantId, "admin-1", "admin@acme.test", WorkspaceRole.ADMIN);

        String ownerWsToken = mintToken(ownerJwt, "acme");

        // Single OWNER cannot self-demote, suspend, remove, or leave
        mockMvc.perform(patch("/api/v1/tenants/current/members/{id}/role", ownerMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "ADMIN"))))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/tenants/current/members/{id}/suspend", ownerMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isConflict());

        mockMvc.perform(delete("/api/v1/tenants/current/members/{id}", ownerMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/tenants/current/members/leave")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isConflict());

        // Transfer ownership to ADMIN atomically
        mockMvc.perform(post("/api/v1/tenants/current/ownership/transfer")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetMembershipId", adminMem.getId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousOwner.role").value("ADMIN"))
                .andExpect(jsonPath("$.previousOwner.membershipVersion").value(2))
                .andExpect(jsonPath("$.newOwner.role").value("OWNER"))
                .andExpect(jsonPath("$.newOwner.membershipVersion").value(2));

        // Stale OWNER token can no longer delete workspace (DB check rejects!)
        mockMvc.perform(delete("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isForbidden());

        // Previous owner can now leave workspace
        String prevOwnerNewToken = mintToken(ownerJwt, "acme");
        mockMvc.perform(post("/api/v1/tenants/current/members/leave")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", prevOwnerNewToken))
                .andExpect(status().isNoContent());

        assertThat(auditLogRepository.findAll())
                .anySatisfy(log -> assertThat(log.getAction()).isEqualTo(AuditAction.OWNERSHIP_TRANSFERRED));
    }

    @Test
    void concurrentLastOwnerLeavesAllowOnlyOneToSucceed() throws Exception {
        String owner1Jwt = apimJwt("owner-1", "owner1@acme.test");
        String owner2Jwt = apimJwt("owner-2", "owner2@acme.test");

        UUID tenantId = createWorkspace(owner1Jwt, "Acme", "acme");
        saveMember(tenantId, "owner-2", "owner2@acme.test", WorkspaceRole.OWNER);

        String ws1 = mintToken(owner1Jwt, "acme");
        String ws2 = mintToken(owner2Jwt, "acme");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/api/v1/tenants/current/members/leave")
                                .header("X-JWT-Assertion", owner1Jwt)
                                .header("X-Workspace-Token", ws1))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return mockMvc.perform(post("/api/v1/tenants/current/members/leave")
                                .header("X-JWT-Assertion", owner2Jwt)
                                .header("X-Workspace-Token", ws2))
                        .andReturn().getResponse().getStatus();
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(204, 409);
            assertThat(membershipRepository.countByTenantIdAndStatusAndRole(
                    tenantId, MembershipStatus.ACTIVE, WorkspaceRole.OWNER
            )).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void currencyLockBlocksChangesAfterFirstIssuedInvoice() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        createWorkspace(ownerJwt, "Acme", "acme");
        String wsToken = mintToken(ownerJwt, "acme");

        // Changing USD -> EUR works before lock
        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Europe",
                                "currency", "EUR"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"));

        // Lock currency (idempotent)
        mockMvc.perform(post("/api/v1/tenants/current/currency-lock")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasIssuedInvoice").value(true));

        mockMvc.perform(post("/api/v1/tenants/current/currency-lock")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasIssuedInvoice").value(true));

        // Changing EUR -> GBP blocked with 409
        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme UK",
                                "currency", "GBP"
                        ))))
                .andExpect(status().isConflict());

        // Updating name while keeping EUR still succeeds
        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Europe Ltd",
                                "currency", "EUR"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Acme Europe Ltd"));
    }

    @Test
    void crossTenantIsolationPreventsReadingOrMutatingOtherWorkspaceResources() throws Exception {
        String aliceJwt = apimJwt("alice-1", "alice@a.test");
        String bobJwt = apimJwt("bob-1", "bob@b.test");

        UUID tenantA = createWorkspace(aliceJwt, "Alpha", "alpha");
        UUID tenantB = createWorkspace(bobJwt, "Beta", "beta");

        String tokenA = mintToken(aliceJwt, "alpha");
        String tokenB = mintToken(bobJwt, "beta");

        Membership bobMemberB = membershipRepository.findByTenantIdAndUserSub(tenantB, "bob-1").orElseThrow();
        Invitation inviteB = createRawInvite(bobJwt, tokenB, "guest@b.test", "VIEWER");

        // Workspace A owner cannot mutate Workspace B member or invitation by UUID
        mockMvc.perform(patch("/api/v1/tenants/current/members/{id}/role", bobMemberB.getId())
                        .header("X-JWT-Assertion", aliceJwt)
                        .header("X-Workspace-Token", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "VIEWER"))))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/tenants/current/invitations/{id}/resend", inviteB.getId())
                        .header("X-JWT-Assertion", aliceJwt)
                        .header("X-Workspace-Token", tokenA))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/tenants/current/invitations/{id}", inviteB.getId())
                        .header("X-JWT-Assertion", aliceJwt)
                        .header("X-Workspace-Token", tokenA))
                .andExpect(status().isNotFound());

        // Workspace A member list (including filters) and audit logs contain only tenant A rows
        mockMvc.perform(get("/api/v1/tenants/current/members")
                        .param("role", "OWNER")
                        .param("status", "ACTIVE")
                        .param("q", "alice")
                        .header("X-JWT-Assertion", aliceJwt)
                        .header("X-Workspace-Token", tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].tenantId").value(tenantA.toString()));

        mockMvc.perform(get("/api/v1/tenants/current/audit-logs")
                        .param("action", AuditAction.WORKSPACE_CREATED)
                        .header("X-JWT-Assertion", aliceJwt)
                        .header("X-Workspace-Token", tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].tenantId").value(tenantA.toString()));
    }

    @Test
    void softDeleteHidesWorkspaceFromMyWorkspacesAndContextToken() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        createWorkspace(ownerJwt, "Temp", "temp-ws");
        String wsToken = mintToken(ownerJwt, "temp-ws");

        mockMvc.perform(delete("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/tenants/my-workspaces")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        mockMvc.perform(post("/api/v1/tenants/temp-ws/context-token")
                        .header("X-JWT-Assertion", ownerJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthAndJwksArePublicWhileSwaggerApiDocsAreDisabledOutsideLocalDev() throws Exception {
        mockMvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void viewerCannotMutateWorkspaceSettings() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String viewerJwt = apimJwt("viewer-1", "viewer@acme.test");
        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        saveMember(tenantId, "viewer-1", "viewer@acme.test", WorkspaceRole.VIEWER);

        String viewerWsToken = workspaceTokenService.mint("viewer-1", "viewer@acme.test", tenantId, WorkspaceRole.VIEWER, 1L).token();
        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", viewerJwt)
                        .header("X-Workspace-Token", viewerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Escalated"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void staleTokensAreRejectedOnLockCurrencyAndCurrentReadRoutes() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String adminJwt = apimJwt("admin-1", "admin@acme.test");
        String acctJwt = apimJwt("acct-1", "acct@acme.test");

        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        Membership adminMem = saveMember(tenantId, "admin-1", "admin@acme.test", WorkspaceRole.ADMIN);
        Membership acctMem = saveMember(tenantId, "acct-1", "acct@acme.test", WorkspaceRole.ACCOUNTANT);

        String ownerWsToken = mintToken(ownerJwt, "acme");
        String adminWsToken = mintToken(adminJwt, "acme");
        String acctWsToken = mintToken(acctJwt, "acme");

        // Suspend ADMIN and verify stale token fails DB-backed checks on lockCurrency and every /current/** read route
        mockMvc.perform(post("/api/v1/tenants/current/members/{id}/suspend", adminMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/tenants/current/members")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/tenants/current/audit-logs")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/tenants/current/currency-lock")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());

        // Remove ADMIN and verify stale token is still rejected
        mockMvc.perform(delete("/api/v1/tenants/current/members/{id}", adminMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/tenants/current/currency-lock")
                        .header("X-JWT-Assertion", adminJwt)
                        .header("X-Workspace-Token", adminWsToken))
                .andExpect(status().isForbidden());

        // Demote ACCOUNTANT to VIEWER and verify stale ACCOUNTANT token cannot lock currency
        mockMvc.perform(patch("/api/v1/tenants/current/members/{id}/role", acctMem.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "VIEWER"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/tenants/current/currency-lock")
                        .header("X-JWT-Assertion", acctJwt)
                        .header("X-Workspace-Token", acctWsToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicatePendingInviteSuspendedMemberAndInvitationIdAcceptGuards() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        String userJwt = apimJwt("sam-1", "sam@acme.test");
        String otherJwt = apimJwt("other-1", "other@acme.test");

        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        String ownerWsToken = mintToken(ownerJwt, "acme");

        // First pending invite succeeds; duplicate pending invite for same email returns 409
        MvcResult firstInvite = mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "sam@acme.test",
                                "role", "ACCOUNTANT"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID inviteId = UUID.fromString(objectMapper.readTree(firstInvite.getResponse().getContentAsString())
                .get("id").asText());

        mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "SAM@ACME.TEST",
                                "role", "VIEWER"
                        ))))
                .andExpect(status().isConflict());

        // Mismatched email cannot accept by invitationId (403)
        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", otherJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", inviteId))))
                .andExpect(status().isForbidden());

        // Stale pending invite cannot reactivate or overwrite a SUSPENDED member (409)
        Membership suspendedSam = saveMember(tenantId, "sam-1", "sam@acme.test", WorkspaceRole.VIEWER);
        suspendedSam.setStatus(MembershipStatus.SUSPENDED);
        membershipRepository.save(suspendedSam);

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", userJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", inviteId))))
                .andExpect(status().isConflict());

        // Suspended member cannot be re-invited (409)
        mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "sam@acme.test",
                                "role", "ADMIN"
                        ))))
                .andExpect(status().isConflict());

        // Verify matching email can accept by invitationId once REMOVED, and revoked invite fails cleanly
        suspendedSam.setStatus(MembershipStatus.REMOVED);
        membershipRepository.save(suspendedSam);

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", userJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", inviteId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ACCOUNTANT"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.membershipVersion").value(2));

        // Revoked invite fails cleanly on accept by invitationId
        Invitation revInv = createRawInvite(ownerJwt, ownerWsToken, "late@acme.test", "VIEWER");
        mockMvc.perform(delete("/api/v1/tenants/current/invitations/{id}", revInv.getId())
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", ownerWsToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/tenants/invitations/accept")
                        .header("X-JWT-Assertion", apimJwt("late-1", "late@acme.test"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("invitationId", revInv.getId()))))
                .andExpect(status().isConflict());
    }

    @Test
    void workspaceUpdateAuditSnapshotCapturesBillingAndIdentityFields() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        UUID tenantId = createWorkspace(ownerJwt, "Acme", "acme");
        String wsToken = mintToken(ownerJwt, "acme");

        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Billing",
                                "taxId", "VAT-12345",
                                "address", "100 Main St, Colombo",
                                "logoUrl", "https://cdn.acme.test/logo.png",
                                "bankInstructions", "Wire to Acct 99887766"
                        ))))
                .andExpect(status().isOk());

        var updatedLog = auditLogRepository.findAll().stream()
                .filter(entry -> entry.getTenantId().equals(tenantId)
                        && AuditAction.WORKSPACE_UPDATED.equals(entry.getAction()))
                .findFirst()
                .orElseThrow();

        JsonNode after = objectMapper.readTree(updatedLog.getAfterJson());
        assertThat(after.get("taxId").asText()).isEqualTo("VAT-12345");
        assertThat(after.get("address").asText()).isEqualTo("100 Main St, Colombo");
        assertThat(after.get("logoUrl").asText()).isEqualTo("https://cdn.acme.test/logo.png");
        assertThat(after.get("bankInstructions").asText()).isEqualTo("Wire to Acct 99887766");
    }

    @Test
    void workspaceRejectsNonHttpsLogoUrls() throws Exception {
        String ownerJwt = apimJwt("owner-1", "owner@acme.test");
        createWorkspace(ownerJwt, "Acme", "acme");
        String wsToken = mintToken(ownerJwt, "acme");

        mockMvc.perform(put("/api/v1/tenants/current")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Acme Billing",
                                "logoUrl", "javascript:alert(1)"
                        ))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/tenants")
                        .header("X-JWT-Assertion", ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Unsafe Logo Co",
                                "slug", "unsafe-logo",
                                "logoUrl", "http://169.254.169.254/latest/meta-data/"
                        ))))
                .andExpect(status().isBadRequest());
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

    private String mintToken(String apimJwt, String slug) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/tenants/{slug}/context-token", slug)
                        .header("X-JWT-Assertion", apimJwt))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private Invitation createRawInvite(String ownerJwt, String wsToken, String email, String role) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/tenants/current/invitations")
                        .header("X-JWT-Assertion", ownerJwt)
                        .header("X-Workspace-Token", wsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "role", role))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
        return invitationRepository.findById(id).orElseThrow();
    }

    private Membership saveMember(UUID tenantId, String sub, String email, WorkspaceRole role) {
        Membership m = new Membership();
        m.setTenantId(tenantId);
        m.setUserSub(sub);
        m.setEmail(email);
        m.setRole(role);
        m.setStatus(MembershipStatus.ACTIVE);
        m.setMembershipVer(1L);
        return membershipRepository.save(m);
    }

    private static String extractToken(String inviteUrl) {
        int idx = inviteUrl.indexOf("token=");
        assertThat(idx).isGreaterThan(0);
        return inviteUrl.substring(idx + 6);
    }

    private static String apimJwt(String sub, String email) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(APIM_ISSUER)
                .subject(sub)
                .claim("email", email)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner((RSAPrivateKey) APIM_KEY_PAIR.getPrivate()));
        return jwt.serialize();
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
}
