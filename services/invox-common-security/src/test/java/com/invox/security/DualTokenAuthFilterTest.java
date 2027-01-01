package com.invox.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.security.KeyPair;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DualTokenAuthFilterTest {

    private static final String APIM_ISSUER = "wso2.org/products/am";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final String APIM_HEADER = "X-JWT-Assertion";
    private static final String WORKSPACE_HEADER = "X-Workspace-Token";

    private static KeyPair apimKeyPair;
    private static KeyPair workspaceKeyPair;
    private static KeyPair attackerKeyPair;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private DualTokenAuthFilter filter;

    @BeforeAll
    static void generateKeys() {
        apimKeyPair = TestKeyPairSupport.generateRsaKeyPair();
        workspaceKeyPair = TestKeyPairSupport.generateRsaKeyPair();
        attackerKeyPair = TestKeyPairSupport.generateRsaKeyPair();
    }

    @BeforeEach
    void setUp() {
        InvoxSecurityProperties properties = new InvoxSecurityProperties();
        properties.setPermitAllPaths(List.of("/actuator/health/**", "/actuator/info"));
        properties.setIdentityOnlyPaths(List.of("/api/v1/tenants/register", "/api/v1/workspaces/mine"));
        properties.setRequireWorkspaceTokenByDefault(true);

        InvoxSecurityProperties.TokenSource apimSource = properties.getApimAssertion();
        apimSource.setIssuer(APIM_ISSUER);
        apimSource.setHeaderName(APIM_HEADER);
        apimSource.setPublicKeyPem(TestKeyPairSupport.toPublicKeyPem(apimKeyPair.getPublic()));

        InvoxSecurityProperties.TokenSource workspaceSource = properties.getWorkspaceToken();
        workspaceSource.setIssuer(WORKSPACE_ISSUER);
        workspaceSource.setHeaderName(WORKSPACE_HEADER);
        workspaceSource.setPublicKeyPem(TestKeyPairSupport.toPublicKeyPem(workspaceKeyPair.getPublic()));

        RsaJwtVerifier apimVerifier = new RsaJwtVerifier("APIM assertion", apimSource, properties.getClockSkewSeconds());
        RsaJwtVerifier workspaceVerifier = new RsaJwtVerifier("workspace token", workspaceSource, properties.getClockSkewSeconds());
        filter = new DualTokenAuthFilter(apimVerifier, workspaceVerifier, properties, objectMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
        MDC.clear();
    }

    @Test
    void validDualTokensPopulateTenantAndSecurityContextsAndClearAfterChain() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String workspaceJwt = signWorkspace("user-a", "alice@invox.test", tenantId.toString(), "ACCOUNTANT",
                Instant.now().plusSeconds(300), Map.of("membership_ver", 7, "perms", List.of("workspace:delete")));

        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, apimJwt);
        request.addHeader(WORKSPACE_HEADER, workspaceJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        AtomicReference<UUID> observedTenant = new AtomicReference<>();
        AtomicReference<String> observedUser = new AtomicReference<>();
        AtomicReference<String> observedEmail = new AtomicReference<>();
        AtomicReference<WorkspaceRole> observedRole = new AtomicReference<>();
        AtomicReference<Authentication> observedAuth = new AtomicReference<>();

        FilterChain chain = (req, res) -> {
            invoked.set(true);
            observedTenant.set(TenantContext.getTenantId());
            observedUser.set(TenantContext.getUserId());
            observedEmail.set(TenantContext.getUserEmail());
            observedRole.set(TenantContext.getRole());
            observedAuth.set(SecurityContextHolder.getContext().getAuthentication());
        };

        filter.doFilter(request, response, chain);

        assertThat(invoked.get()).isTrue();
        assertThat(observedTenant.get()).isEqualTo(tenantId);
        assertThat(observedUser.get()).isEqualTo("user-a");
        assertThat(observedEmail.get()).isEqualTo("alice@invox.test");
        assertThat(observedRole.get()).isEqualTo(WorkspaceRole.ACCOUNTANT);

        Authentication auth = observedAuth.get();
        assertThat(auth).isNotNull();
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(auth.getPrincipal()).isInstanceOf(InvoxPrincipal.class);
        InvoxPrincipal principal = (InvoxPrincipal) auth.getPrincipal();
        assertThat(principal.sub()).isEqualTo("user-a");
        assertThat(principal.email()).isEqualTo("alice@invox.test");
        assertThat(principal.tenantId()).isEqualTo(tenantId);
        assertThat(principal.role()).isEqualTo(WorkspaceRole.ACCOUNTANT);
        assertThat(principal.membershipVersion()).isEqualTo(7L);
        assertThat(principal.permissions()).doesNotContain(InvoxPermission.WORKSPACE_DELETE);

        Set<String> authorities = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertThat(authorities).contains("invoices:issue", "ROLE_ACCOUNTANT")
                .doesNotContain("workspace:delete");

        assertContextsAreCleared();
    }

    @Test
    void crossUserTokenSplicingReturns403AndDoesNotInvokeChain() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String workspaceJwt = signWorkspace("user-b", "bob@invox.test", tenantId.toString(), "OWNER",
                Instant.now().plusSeconds(300), Map.of());

        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-splice-1");
        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, apimJwt);
        request.addHeader(WORKSPACE_HEADER, workspaceJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        JsonNode body = assertProblemJson(response, 403, "/api/v1/invoices");
        assertThat(body.get("correlationId").asText()).isEqualTo("corr-splice-1");
        assertThat(response.getContentAsString()).doesNotContain(apimJwt).doesNotContain(workspaceJwt);
        assertContextsAreCleared();
    }

    @Test
    void spoofedTenantHeaderAndQueryParamNeverOverrideOrBypassWorkspaceToken() throws Exception {
        UUID realTenantId = UUID.randomUUID();
        UUID spoofedTenantId = UUID.randomUUID();
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));

        // (a) Missing workspace token with spoofed X-Tenant-Id and ?tenant= -> 401
        MockHttpServletRequest missingReq = request("GET", "/api/v1/invoices");
        missingReq.addHeader(APIM_HEADER, apimJwt);
        missingReq.addHeader("X-Tenant-Id", spoofedTenantId.toString());
        missingReq.setParameter("tenant", spoofedTenantId.toString());
        MockHttpServletResponse missingRes = new MockHttpServletResponse();

        AtomicBoolean missingInvoked = new AtomicBoolean(false);
        filter.doFilter(missingReq, missingRes, (req, res) -> missingInvoked.set(true));

        assertThat(missingInvoked.get()).isFalse();
        assertProblemJson(missingRes, 401, "/api/v1/invoices");
        assertContextsAreCleared();

        // (b) Valid tokens for realTenantId with spoofed X-Tenant-Id and ?tenant= -> uses realTenantId
        String workspaceJwt = signWorkspace("user-a", "alice@invox.test", realTenantId.toString(), "VIEWER",
                Instant.now().plusSeconds(300), Map.of());
        MockHttpServletRequest spoofReq = request("GET", "/api/v1/invoices");
        spoofReq.addHeader(APIM_HEADER, apimJwt);
        spoofReq.addHeader(WORKSPACE_HEADER, workspaceJwt);
        spoofReq.addHeader("X-Tenant-Id", spoofedTenantId.toString());
        spoofReq.setParameter("tenant", spoofedTenantId.toString());
        MockHttpServletResponse spoofRes = new MockHttpServletResponse();

        AtomicReference<UUID> observedTenant = new AtomicReference<>();
        filter.doFilter(spoofReq, spoofRes, (req, res) -> observedTenant.set(TenantContext.getTenantId()));

        assertThat(observedTenant.get()).isEqualTo(realTenantId).isNotEqualTo(spoofedTenantId);
        assertContextsAreCleared();
    }

    @Test
    void tamperedExpiredWrongIssuerAndSwappedHeaderTokensReturn401WithoutLeakingJwt() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String validApim = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String validWorkspace = signWorkspace("user-a", "alice@invox.test", tenantId.toString(), "ADMIN",
                Instant.now().plusSeconds(300), Map.of());
        String tamperedApim = validApim.substring(0, validApim.length() - 4) + "AAAA";
        String expiredWorkspace = signWorkspace("user-a", "alice@invox.test", tenantId.toString(), "ADMIN",
                Instant.now().minusSeconds(120), Map.of());
        String wrongIssuerWorkspace = TestKeyPairSupport.signRs256(
                workspaceKeyPair, "evil-issuer", "user-a", "alice@invox.test", tenantId, "ADMIN",
                Instant.now().plusSeconds(300), Map.of());
        String wrongKeyApim = TestKeyPairSupport.signRs256(
                attackerKeyPair, APIM_ISSUER, "user-a", "alice@invox.test", null, null,
                Instant.now().plusSeconds(300), Map.of());

        List<String[]> cases = List.of(
                new String[]{tamperedApim, validWorkspace},
                new String[]{wrongKeyApim, validWorkspace},
                new String[]{validApim, expiredWorkspace},
                new String[]{validApim, wrongIssuerWorkspace},
                new String[]{validWorkspace, validApim} // swapped headers
        );

        for (String[] pair : cases) {
            MockHttpServletRequest request = request("GET", "/api/v1/invoices");
            request.addHeader(APIM_HEADER, pair[0]);
            request.addHeader(WORKSPACE_HEADER, pair[1]);
            MockHttpServletResponse response = new MockHttpServletResponse();

            AtomicBoolean invoked = new AtomicBoolean(false);
            filter.doFilter(request, response, (req, res) -> invoked.set(true));

            assertThat(invoked.get()).isFalse();
            assertProblemJson(response, 401, "/api/v1/invoices");
            String body = response.getContentAsString();
            assertThat(body)
                    .doesNotContain(pair[0])
                    .doesNotContain(pair[1])
                    .doesNotContain("JwtVerificationException")
                    .doesNotContain("at com.invox");
            assertContextsAreCleared();
        }
    }

    @Test
    void invalidTenantUuidOrUnknownRoleReturns401() throws Exception {
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String badTenantWorkspace = signWorkspace("user-a", "alice@invox.test", "not-a-uuid", "ACCOUNTANT",
                Instant.now().plusSeconds(300), Map.of());
        String badRoleWorkspace = signWorkspace("user-a", "alice@invox.test", UUID.randomUUID().toString(), "SUPERADMIN",
                Instant.now().plusSeconds(300), Map.of());
        String missingRoleWorkspace = TestKeyPairSupport.signRs256(
                workspaceKeyPair, WORKSPACE_ISSUER, "user-a", "alice@invox.test", UUID.randomUUID(), null,
                Instant.now().plusSeconds(300), Map.of());
        String nonCanonicalTenantWorkspace = signWorkspace("user-a", "alice@invox.test", "1-1-1-1-1", "ACCOUNTANT",
                Instant.now().plusSeconds(300), Map.of());
        String negativeMembershipVersionWorkspace = signWorkspace("user-a", "alice@invox.test",
                UUID.randomUUID().toString(), "ACCOUNTANT", Instant.now().plusSeconds(300),
                Map.of("membership_ver", -1));

        for (String wsToken : List.of(
                badTenantWorkspace,
                badRoleWorkspace,
                missingRoleWorkspace,
                nonCanonicalTenantWorkspace,
                negativeMembershipVersionWorkspace
        )) {
            MockHttpServletRequest request = request("GET", "/api/v1/invoices");
            request.addHeader(APIM_HEADER, apimJwt);
            request.addHeader(WORKSPACE_HEADER, wsToken);
            MockHttpServletResponse response = new MockHttpServletResponse();

            AtomicBoolean invoked = new AtomicBoolean(false);
            filter.doFilter(request, response, (req, res) -> invoked.set(true));

            assertThat(invoked.get()).isFalse();
            assertProblemJson(response, 401, "/api/v1/invoices");
            assertThat(response.getContentAsString()).doesNotContain(wsToken);
            assertContextsAreCleared();
        }
    }

    @Test
    void nilTenantUuidReturns401AndDoesNotInvokeChain() throws Exception {
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String nilTenantWorkspace = signWorkspace(
                "user-a",
                "alice@invox.test",
                "00000000-0000-0000-0000-000000000000",
                "OWNER",
                Instant.now().plusSeconds(300),
                Map.of()
        );

        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, apimJwt);
        request.addHeader(WORKSPACE_HEADER, nilTenantWorkspace);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        assertProblemJson(response, 401, "/api/v1/invoices");
        assertThat(response.getContentAsString()).doesNotContain(nilTenantWorkspace);
        assertContextsAreCleared();
    }

    @Test
    void clearsTenantAndSecurityContextsWhenChainThrows() {
        UUID tenantId = UUID.randomUUID();
        String apimJwt = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String workspaceJwt = signWorkspace("user-a", "alice@invox.test", tenantId.toString(), "OWNER",
                Instant.now().plusSeconds(300), Map.of());

        MockHttpServletRequest request = request("POST", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, apimJwt);
        request.addHeader(WORKSPACE_HEADER, workspaceJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain throwingChain = (req, res) -> {
            assertThat(TenantContext.getTenantId()).isEqualTo(tenantId);
            throw new RuntimeException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, throwingChain))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("boom");

        assertContextsAreCleared();
    }

    @Test
    void identityOnlyRouteAllowsMissingWorkspaceTokenWithoutPopulatingTenantContext() throws Exception {
        String apimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "user-new", null, null, null,
                Instant.now().plusSeconds(300),
                Map.of("http://wso2.org/claims/emailaddress", "newuser@invox.test"));

        MockHttpServletRequest request = request("POST", "/api/v1/tenants/register");
        request.addHeader(APIM_HEADER, apimJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        AtomicReference<UUID> observedTenant = new AtomicReference<>(UUID.randomUUID());
        AtomicReference<InvoxPrincipal> observedPrincipal = new AtomicReference<>();
        AtomicReference<Integer> observedAuthorityCount = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> {
            invoked.set(true);
            observedTenant.set(TenantContext.getTenantId());
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            observedPrincipal.set((InvoxPrincipal) auth.getPrincipal());
            observedAuthorityCount.set(auth.getAuthorities().size());
        });

        assertThat(invoked.get()).isTrue();
        assertThat(observedTenant.get()).isNull();
        assertThat(observedPrincipal.get().sub()).isEqualTo("user-new");
        assertThat(observedPrincipal.get().email()).isEqualTo("newuser@invox.test");
        assertThat(observedPrincipal.get().tenantId()).isNull();
        assertThat(observedPrincipal.get().role()).isNull();
        assertThat(observedPrincipal.get().permissions()).isEmpty();
        assertThat(observedPrincipal.get().membershipVersion()).isZero();
        assertThat(observedAuthorityCount.get()).isZero();
        assertContextsAreCleared();
    }

    @Test
    void permitAllRouteSkipsAuthenticationWithNoHeaders() throws Exception {
        MockHttpServletRequest request = request("GET", "/actuator/health/readiness");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertContextsAreCleared();
    }

    @Test
    void pathTraversalUnderPermitAllStillRequiresAuthentication() throws Exception {
        MockHttpServletRequest request = request("GET", "/actuator/health/../api/v1/invoices");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertContextsAreCleared();
    }

    @Test
    void prefixMappedServletWithPathInfoTraversalDoesNotBypassAuth() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health/../api/v1/invoices");
        request.setServletPath("/actuator/health");
        request.setPathInfo("/../api/v1/invoices");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertContextsAreCleared();
    }

    @Test
    void unsafeRawRequestUriFailsClosedForPermitAllAndIdentityOnlyPaths() throws Exception {
        List<String> unsafePermitAllUris = List.of(
                "/actuator/health/readiness;jsessionid=x",
                "/actuator/health/%2e%2e/api/v1/invoices",
                "/actuator/health%2freadiness",
                "/actuator/health%5creadiness"
        );
        for (String rawUri : unsafePermitAllUris) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", rawUri);
            request.setServletPath("/actuator/health/readiness");
            MockHttpServletResponse response = new MockHttpServletResponse();

            AtomicBoolean invoked = new AtomicBoolean(false);
            filter.doFilter(request, response, (req, res) -> invoked.set(true));

            assertThat(invoked.get()).as("rawUri=%s", rawUri).isFalse();
            assertThat(response.getStatus()).as("rawUri=%s", rawUri).isEqualTo(401);
            assertContextsAreCleared();
        }

        String apimJwt = signApim("user-new", "newuser@invox.test", Instant.now().plusSeconds(300));
        List<String> unsafeIdentityOnlyUris = List.of(
                "/api/v1/tenants/register;jsessionid=x",
                "/api/v1/tenants/register/%2e%2e/workspaces",
                "/api/v1/tenants%2fregister",
                "/api/v1/tenants%5cregister"
        );
        for (String rawUri : unsafeIdentityOnlyUris) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", rawUri);
            request.setServletPath("/api/v1/tenants/register");
            request.addHeader(APIM_HEADER, apimJwt);
            MockHttpServletResponse response = new MockHttpServletResponse();

            AtomicBoolean invoked = new AtomicBoolean(false);
            filter.doFilter(request, response, (req, res) -> invoked.set(true));

            assertThat(invoked.get()).as("rawUri=%s", rawUri).isFalse();
            assertThat(response.getStatus()).as("rawUri=%s", rawUri).isEqualTo(401);
            assertContextsAreCleared();
        }
    }

    @Test
    void blankServletPathWithContextPathResolvesAgainstPermitAll() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/invox/actuator/health/readiness");
        request.setContextPath("/invox");
        request.setServletPath("");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertContextsAreCleared();
    }

    @Test
    void duplicateAuthorizationHeadersAreRejectedWith401() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String apim1 = signApim("user-a", "alice@invox.test", Instant.now().plusSeconds(300));
        String apim2 = signApim("user-b", "bob@invox.test", Instant.now().plusSeconds(300));
        String ws = signWorkspace("user-a", "alice@invox.test", tenantId.toString(), "OWNER",
                Instant.now().plusSeconds(300), Map.of());

        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, apim1);
        request.addHeader(APIM_HEADER, apim2);
        request.addHeader(WORKSPACE_HEADER, ws);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        assertProblemJson(response, 401, "/api/v1/invoices");
        assertContextsAreCleared();
    }

    @Test
    void apimErrorResponseDoesNotLeakRawJwtOrStackTrace() throws Exception {
        String badJwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJzZWNyZXQtdXNlciJ9.invalid-sig-marker";
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-apim-401");

        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, badJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicBoolean invoked = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked.get()).isFalse();
        JsonNode body = assertProblemJson(response, 401, "/api/v1/invoices");
        assertThat(body.get("correlationId").asText()).isEqualTo("corr-apim-401");
        assertThat(response.getContentAsString())
                .doesNotContain(badJwt)
                .doesNotContain("invalid-sig-marker")
                .doesNotContain("secret-user")
                .doesNotContain("Exception")
                .doesNotContain("at ");
        assertContextsAreCleared();
    }

    @Test
    void realApim47TokenContractGrantsPlatformAuthoritiesWhenRoleAndScopesPresent() throws Exception {
        // Exact claim structure emitted by WSO2 APIM 4.7.0 APIMgtGatewayUrlSafeJWTGeneratorImpl
        // (populateStandardClaims + populateCustomClaims copying Asgardeo claims verbatim)
        Map<String, Object> apim47Claims = new java.util.LinkedHashMap<>();
        apim47Claims.put("email_verified", true);
        apim47Claims.put("roles", List.of("InvoxSuperAdmin"));
        apim47Claims.put("scope", "openid profile email invox:admin:read invox:admin:manage");
        apim47Claims.put("azp", "ngkzdr_MqLyTWSyjV6kh4xyB29wa");
        apim47Claims.put("application", Map.of("id", 2, "name", "InvoxWebApp", "tier", "Unlimited", "owner", "admin"));
        apim47Claims.put("tierInfo", Map.of());
        apim47Claims.put("subscribedAPIs", List.of(Map.of("name", "InvoxAdminAPI", "context", "/api/v1/admin")));

        String apimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "admin-sub-1", "ops@invox.io", null, null,
                Instant.now().plusSeconds(300), apim47Claims);

        MockHttpServletRequest request = request("GET", "/api/v1/tenants/register");
        request.addHeader(APIM_HEADER, apimJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Authentication> observedAuth = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> observedAuth.set(SecurityContextHolder.getContext().getAuthentication()));

        Authentication auth = observedAuth.get();
        assertThat(auth).isNotNull();
        InvoxPrincipal principal = (InvoxPrincipal) auth.getPrincipal();
        assertThat(principal.superAdminEligible()).isTrue();
        assertThat(principal.platformRoles()).contains("InvoxSuperAdmin");
        assertThat(principal.platformScopes()).contains("invox:admin:read", "invox:admin:manage");

        Set<String> authorities = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertThat(authorities).containsExactlyInAnyOrder("ROLE_PLATFORM_ADMIN", "platform:read", "platform:manage");
        assertContextsAreCleared();
    }

    @Test
    void legacyWso2SingularRoleClaimAndReadOnlyScopeGrantsOnlyPlatformRead() throws Exception {
        String apimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "admin-sub-2", "readonly@invox.io", null, null,
                Instant.now().plusSeconds(300),
                Map.of(
                        "http://wso2.org/claims/role", "Internal/everyone, InvoxSuperAdmin",
                        "scope", "openid invox:admin:read"
                ));

        MockHttpServletRequest request = request("GET", "/api/v1/tenants/register");
        request.addHeader(APIM_HEADER, apimJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Authentication> observedAuth = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> observedAuth.set(SecurityContextHolder.getContext().getAuthentication()));

        InvoxPrincipal principal = (InvoxPrincipal) observedAuth.get().getPrincipal();
        assertThat(principal.superAdminEligible()).isTrue();
        Set<String> authorities = observedAuth.get().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertThat(authorities).containsExactlyInAnyOrder("ROLE_PLATFORM_ADMIN", "platform:read");
        assertContextsAreCleared();
    }

    @Test
    void roleWithoutAdminScopesMarksEligibleTrueButGrantsZeroPlatformAuthorities() throws Exception {
        String apimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "admin-sub-3", "ops@invox.io", null, null,
                Instant.now().plusSeconds(300),
                Map.of(
                        "roles", List.of("InvoxSuperAdmin"),
                        "scope", "openid profile email"
                ));

        MockHttpServletRequest request = request("GET", "/api/v1/tenants/register");
        request.addHeader(APIM_HEADER, apimJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Authentication> observedAuth = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> observedAuth.set(SecurityContextHolder.getContext().getAuthentication()));

        InvoxPrincipal principal = (InvoxPrincipal) observedAuth.get().getPrincipal();
        assertThat(principal.superAdminEligible()).isTrue();
        assertThat(observedAuth.get().getAuthorities()).isEmpty();
        assertContextsAreCleared();
    }

    @Test
    void groupsClaimIsIgnoredForPlatformAdmin() throws Exception {
        String apimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "group-user", "group@invox.io", null, null,
                Instant.now().plusSeconds(300),
                Map.of(
                        "groups", List.of("InvoxSuperAdmin"),
                        "scope", "openid invox:admin:read invox:admin:manage"
                ));

        MockHttpServletRequest request = request("GET", "/api/v1/tenants/register");
        request.addHeader(APIM_HEADER, apimJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Authentication> observedAuth = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> observedAuth.set(SecurityContextHolder.getContext().getAuthentication()));

        InvoxPrincipal principal = (InvoxPrincipal) observedAuth.get().getPrincipal();
        assertThat(principal.superAdminEligible()).isFalse();
        assertThat(principal.platformRoles()).isEmpty();
        assertThat(observedAuth.get().getAuthorities()).isEmpty();
        assertContextsAreCleared();
    }

    @Test
    void emailBootstrapFailsClosedWithoutVerifiedEmailAndGrantsWithVerifiedEmailInDev() throws Exception {
        InvoxSecurityProperties props = buildBaseProperties();
        props.getSuperAdmin().setAllowEmailBootstrap(true);
        props.getSuperAdmin().setRequireEmailVerifiedForBootstrap(true);
        props.getSuperAdmin().setBootstrapEmails(List.of("  Admin@Invox.Test "));
        DualTokenAuthFilter bootstrapFilter = new DualTokenAuthFilter(
                new RsaJwtVerifier("APIM assertion", props.getApimAssertion(), props.getClockSkewSeconds()),
                new RsaJwtVerifier("workspace token", props.getWorkspaceToken(), props.getClockSkewSeconds()),
                props,
                objectMapper
        );

        // Missing email_verified -> fail closed
        String unverifiedJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "boot-1", "admin@invox.test", null, null,
                Instant.now().plusSeconds(300), Map.of("scope", "openid profile email"));
        MockHttpServletRequest req1 = request("GET", "/api/v1/tenants/register");
        req1.addHeader(APIM_HEADER, unverifiedJwt);
        AtomicReference<Authentication> auth1 = new AtomicReference<>();
        bootstrapFilter.doFilter(req1, new MockHttpServletResponse(),
                (req, res) -> auth1.set(SecurityContextHolder.getContext().getAuthentication()));
        assertThat(((InvoxPrincipal) auth1.get().getPrincipal()).superAdminEligible()).isFalse();
        assertThat(auth1.get().getAuthorities()).isEmpty();

        // email_verified=false -> fail closed
        String falseVerifiedJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "boot-1", "admin@invox.test", null, null,
                Instant.now().plusSeconds(300), Map.of("email_verified", "false", "scope", "openid profile email"));
        MockHttpServletRequest req2 = request("GET", "/api/v1/tenants/register");
        req2.addHeader(APIM_HEADER, falseVerifiedJwt);
        AtomicReference<Authentication> auth2 = new AtomicReference<>();
        bootstrapFilter.doFilter(req2, new MockHttpServletResponse(),
                (req, res) -> auth2.set(SecurityContextHolder.getContext().getAuthentication()));
        assertThat(((InvoxPrincipal) auth2.get().getPrincipal()).superAdminEligible()).isFalse();
        assertThat(auth2.get().getAuthorities()).isEmpty();

        // email_verified=true -> grants bootstrap platform admin
        String verifiedJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "boot-1", "admin@invox.test", null, null,
                Instant.now().plusSeconds(300), Map.of("email_verified", true, "scope", "openid profile email"));
        MockHttpServletRequest req3 = request("GET", "/api/v1/tenants/register");
        req3.addHeader(APIM_HEADER, verifiedJwt);
        AtomicReference<Authentication> auth3 = new AtomicReference<>();
        bootstrapFilter.doFilter(req3, new MockHttpServletResponse(),
                (req, res) -> auth3.set(SecurityContextHolder.getContext().getAuthentication()));
        assertThat(((InvoxPrincipal) auth3.get().getPrincipal()).superAdminEligible()).isTrue();
        Set<String> granted = auth3.get().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertThat(granted).containsExactlyInAnyOrder("ROLE_PLATFORM_ADMIN", "platform:read", "platform:manage");

        // preferred_username alone (without email claim) must NEVER satisfy email bootstrap
        String preferredUsernameOnlyJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "boot-2", null, null, null,
                Instant.now().plusSeconds(300),
                Map.of("preferred_username", "admin@invox.test", "email_verified", true, "scope", "openid profile email"));
        MockHttpServletRequest req4 = request("GET", "/api/v1/tenants/register");
        req4.addHeader(APIM_HEADER, preferredUsernameOnlyJwt);
        AtomicReference<Authentication> auth4 = new AtomicReference<>();
        bootstrapFilter.doFilter(req4, new MockHttpServletResponse(),
                (req, res) -> auth4.set(SecurityContextHolder.getContext().getAuthentication()));
        assertThat(((InvoxPrincipal) auth4.get().getPrincipal()).superAdminEligible()).isFalse();
        assertThat(auth4.get().getAuthorities()).isEmpty();
        assertContextsAreCleared();
    }

    @Test
    void superAdminAsWorkspaceViewerCannotEscalateWorkspacePermissions() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String superAdminApimJwt = TestKeyPairSupport.signRs256(
                apimKeyPair, APIM_ISSUER, "admin-sub-1", "ops@invox.io", null, null,
                Instant.now().plusSeconds(300),
                Map.of(
                        "roles", List.of("InvoxSuperAdmin"),
                        "scope", "openid profile email invox:admin:read invox:admin:manage"
                ));
        String viewerWorkspaceJwt = signWorkspace("admin-sub-1", "ops@invox.io", tenantId.toString(), "VIEWER",
                Instant.now().plusSeconds(300), Map.of());

        MockHttpServletRequest request = request("GET", "/api/v1/invoices");
        request.addHeader(APIM_HEADER, superAdminApimJwt);
        request.addHeader(WORKSPACE_HEADER, viewerWorkspaceJwt);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<Authentication> observedAuth = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> observedAuth.set(SecurityContextHolder.getContext().getAuthentication()));

        Set<String> authorities = observedAuth.get().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertThat(authorities)
                .contains("ROLE_VIEWER", "invoices:read")
                .doesNotContain("ROLE_PLATFORM_ADMIN", "platform:read", "platform:manage", "invoices:write", "workspace:delete");
        assertContextsAreCleared();
    }

    private InvoxSecurityProperties buildBaseProperties() {
        InvoxSecurityProperties properties = new InvoxSecurityProperties();
        properties.setPermitAllPaths(List.of("/actuator/health/**", "/actuator/info"));
        properties.setIdentityOnlyPaths(List.of("/api/v1/tenants/register", "/api/v1/workspaces/mine"));
        properties.setRequireWorkspaceTokenByDefault(true);

        InvoxSecurityProperties.TokenSource apimSource = properties.getApimAssertion();
        apimSource.setIssuer(APIM_ISSUER);
        apimSource.setHeaderName(APIM_HEADER);
        apimSource.setPublicKeyPem(TestKeyPairSupport.toPublicKeyPem(apimKeyPair.getPublic()));

        InvoxSecurityProperties.TokenSource workspaceSource = properties.getWorkspaceToken();
        workspaceSource.setIssuer(WORKSPACE_ISSUER);
        workspaceSource.setHeaderName(WORKSPACE_HEADER);
        workspaceSource.setPublicKeyPem(TestKeyPairSupport.toPublicKeyPem(workspaceKeyPair.getPublic()));
        return properties;
    }

    private JsonNode assertProblemJson(MockHttpServletResponse response, int expectedStatus, String expectedInstance)
            throws Exception {
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode node = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(node.get("type").asText()).isEqualTo("about:blank");
        assertThat(node.get("status").asInt()).isEqualTo(expectedStatus);
        assertThat(node.get("title").asText()).isNotBlank();
        assertThat(node.get("detail").asText()).isNotBlank();
        assertThat(node.get("instance").asText()).isEqualTo(expectedInstance);
        assertThat(node.has("properties")).isFalse();
        return node;
    }

    private void assertContextsAreCleared() {
        assertThat(TenantContext.getTenantId()).isNull();
        assertThat(TenantContext.getUserId()).isNull();
        assertThat(TenantContext.getUserEmail()).isNull();
        assertThat(TenantContext.getRole()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        req.setServletPath(path);
        return req;
    }

    private static String signApim(String sub, String email, Instant exp) {
        return TestKeyPairSupport.signRs256(apimKeyPair, APIM_ISSUER, sub, email, null, null, exp, Map.of());
    }

    private static String signWorkspace(
            String sub,
            String email,
            String tenantId,
            String role,
            Instant exp,
            Map<String, Object> extraClaims
    ) {
        java.util.LinkedHashMap<String, Object> claims = new java.util.LinkedHashMap<>();
        if (tenantId != null) {
            claims.put("tenant_id", tenantId);
        }
        if (role != null) {
            claims.put("role", role);
        }
        if (extraClaims != null) {
            claims.putAll(extraClaims);
        }
        return TestKeyPairSupport.signRs256(workspaceKeyPair, WORKSPACE_ISSUER, sub, email, null, null, exp, claims);
    }
}
