package com.invox.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.ExceptionTranslationFilter;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.KeyPair;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InvoxSecurityAutoConfigurationTest {

    private static final String APIM_ISSUER = "wso2.org/products/am";
    private static final String WORKSPACE_ISSUER = "invox-tenant-service";
    private static final String APIM_HEADER = "X-JWT-Assertion";
    private static final String WORKSPACE_HEADER = "X-Workspace-Token";

    private static KeyPair apimKeyPair;
    private static KeyPair workspaceKeyPair;
    private static String apimPublicKeyPem;
    private static String workspacePublicKeyPem;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    WebMvcAutoConfiguration.class,
                    SecurityAutoConfiguration.class,
                    UserDetailsServiceAutoConfiguration.class,
                    InvoxSecurityAutoConfiguration.class
            ))
            .withUserConfiguration(TestEndpointConfiguration.class);

    @BeforeAll
    static void generateKeys() {
        apimKeyPair = TestKeyPairSupport.generateRsaKeyPair();
        workspaceKeyPair = TestKeyPairSupport.generateRsaKeyPair();
        apimPublicKeyPem = TestKeyPairSupport.toPublicKeyPem(apimKeyPair.getPublic());
        workspacePublicKeyPem = TestKeyPairSupport.toPublicKeyPem(workspaceKeyPair.getPublic());
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void validDualTokenConfigStartsAndEnforcesAuthorizationEndToEnd() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String accountantApim = signApim("user-a", "alice@invox.test");
        String accountantWorkspace = signWorkspace("user-a", tenantId, "ACCOUNTANT");
        String viewerWorkspace = signWorkspace("user-a", tenantId, "VIEWER");
        String splicedWorkspace = signWorkspace("user-b", tenantId, "ACCOUNTANT");

        withValidKeys().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SecurityFilterChain.class);
            assertThat(context).hasSingleBean(CorrelationIdFilter.class);
            assertThat(context).hasSingleBean(GlobalProblemDetailAdvice.class);
            assertThat(context).hasSingleBean(OptimisticLockingProblemDetailAdvice.class);
            assertThat(context).hasSingleBean(TenantIdentifierResolverImpl.class);
            assertThat(context).hasBean("apimJwtVerifier");
            assertThat(context).hasBean("workspaceJwtVerifier");

            MockMvc mockMvc = buildMockMvc(context);

            // Authorized ACCOUNTANT request succeeds and propagates correlation ID.
            mockMvc.perform(get("/api/v1/invoices/issue")
                            .header(CorrelationIdFilter.HEADER, "corr-ok-123")
                            .header(APIM_HEADER, accountantApim)
                            .header(WORKSPACE_HEADER, accountantWorkspace))
                    .andExpect(status().isOk())
                    .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-ok-123"))
                    .andExpect(jsonPath("$.tenantId").value(tenantId.toString()));

            // VIEWER lacks invoices:issue authority -> 403 ProblemDetail with correlationId.
            MvcResult viewerDenied = mockMvc.perform(get("/api/v1/invoices/issue")
                            .header(CorrelationIdFilter.HEADER, "corr-viewer-403")
                            .header(APIM_HEADER, accountantApim)
                            .header(WORKSPACE_HEADER, viewerWorkspace))
                    .andExpect(status().isForbidden())
                    .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-viewer-403"))
                    .andReturn();
            assertProblemDetail(viewerDenied.getResponse(), 403, "corr-viewer-403");

            // Permit-all readiness endpoint succeeds without tokens.
            mockMvc.perform(get("/actuator/health/readiness"))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(CorrelationIdFilter.HEADER))
                    .andExpect(jsonPath("$.status").value("UP"));

            // Protected route with no tokens returns 401 ProblemDetail with generated correlationId.
            MvcResult missingTokens = mockMvc.perform(get("/api/v1/invoices/issue"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().exists(CorrelationIdFilter.HEADER))
                    .andReturn();
            String generatedCorrId = missingTokens.getResponse().getHeader(CorrelationIdFilter.HEADER);
            assertThat(generatedCorrId).isNotBlank();
            assertProblemDetail(missingTokens.getResponse(), 401, generatedCorrId);

            // Cross-user token splicing (sub=user-a APIM + sub=user-b workspace) returns 403 ProblemDetail.
            MvcResult spliced = mockMvc.perform(get("/api/v1/invoices/issue")
                            .header(CorrelationIdFilter.HEADER, "corr-splice-403")
                            .header(APIM_HEADER, accountantApim)
                            .header(WORKSPACE_HEADER, splicedWorkspace))
                    .andExpect(status().isForbidden())
                    .andExpect(header().string(CorrelationIdFilter.HEADER, "corr-splice-403"))
                    .andReturn();
            assertProblemDetail(spliced.getResponse(), 403, "corr-splice-403");
        });
    }

    @Test
    void securityFilterChainExceptionHandlersWriteProblemDetailWithCorrelationId() {
        withValidKeys().run(context -> {
            assertThat(context).hasNotFailed();
            SecurityFilterChain chain = context.getBean(SecurityFilterChain.class);
            ExceptionTranslationFilter exceptionTranslationFilter = chain.getFilters().stream()
                    .filter(ExceptionTranslationFilter.class::isInstance)
                    .map(ExceptionTranslationFilter.class::cast)
                    .findFirst()
                    .orElseThrow();

            MDC.put(CorrelationIdFilter.MDC_KEY, "corr-etf-401");
            MockHttpServletRequest unauthRequest = new MockHttpServletRequest("GET", "/api/v1/invoices/issue");
            MockHttpServletResponse unauthResponse = new MockHttpServletResponse();
            exceptionTranslationFilter.doFilter(unauthRequest, unauthResponse, (req, res) -> {
                throw new InsufficientAuthenticationException("Authentication required");
            });
            assertProblemDetail(unauthResponse, 401, "corr-etf-401");

            MDC.put(CorrelationIdFilter.MDC_KEY, "corr-etf-403");
            MockHttpServletRequest deniedRequest = new MockHttpServletRequest("GET", "/api/v1/invoices/issue");
            MockHttpServletResponse deniedResponse = new MockHttpServletResponse();
            exceptionTranslationFilter.doFilter(deniedRequest, deniedResponse, (req, res) -> {
                throw new AccessDeniedException("Forbidden");
            });
            assertProblemDetail(deniedResponse, 403, "corr-etf-403");
        });
    }

    @Test
    void missingApimKeyConfigurationFailsContextStartup() {
        contextRunner
                .withPropertyValues(
                        "invox.security.apim-assertion.issuer=" + APIM_ISSUER,
                        "invox.security.workspace-token.issuer=" + WORKSPACE_ISSUER,
                        "invox.security.workspace-token.public-key-pem=" + workspacePublicKeyPem
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("APIM");
                });
    }

    @Test
    void missingWorkspaceKeyConfigurationFailsContextStartup() {
        contextRunner
                .withPropertyValues(
                        "invox.security.apim-assertion.issuer=" + APIM_ISSUER,
                        "invox.security.apim-assertion.public-key-pem=" + apimPublicKeyPem,
                        "invox.security.workspace-token.issuer=" + WORKSPACE_ISSUER
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("workspace");
                });
    }

    @Test
    void dualTokenAuthFilterIsRegisteredExactlyOnceInsideSecurityChain() {
        withValidKeys().run(context -> {
            assertThat(context).hasNotFailed();

            // Must NOT be exposed as a standalone servlet Filter bean outside SecurityFilterChain.
            assertThat(context.getBeansOfType(DualTokenAuthFilter.class)).isEmpty();

            List<FilterRegistrationBean<?>> registrations =
                    Arrays.stream(context.getBeanNamesForType(FilterRegistrationBean.class))
                            .<FilterRegistrationBean<?>>map(name -> (FilterRegistrationBean<?>) context.getBean(name))
                            .toList();

            long dualTokenRegistrations = registrations.stream()
                    .filter(reg -> reg.getFilter() instanceof DualTokenAuthFilter)
                    .count();
            assertThat(dualTokenRegistrations).isZero();

            List<FilterRegistrationBean<?>> correlationRegistrations = registrations.stream()
                    .filter(reg -> reg.getFilter() instanceof CorrelationIdFilter)
                    .toList();
            assertThat(correlationRegistrations).hasSize(1);
            assertThat(correlationRegistrations.get(0).getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);

            SecurityFilterChain chain = context.getBean(SecurityFilterChain.class);
            List<Filter> filters = chain.getFilters();

            int dualTokenIndex = -1;
            int dualTokenCount = 0;
            int anonymousIndex = -1;
            int exceptionTranslationIndex = -1;
            int authorizationIndex = -1;
            for (int i = 0; i < filters.size(); i++) {
                Filter filter = filters.get(i);
                if (filter instanceof DualTokenAuthFilter) {
                    dualTokenCount++;
                    dualTokenIndex = i;
                } else if (filter instanceof AnonymousAuthenticationFilter) {
                    anonymousIndex = i;
                } else if (filter instanceof ExceptionTranslationFilter) {
                    exceptionTranslationIndex = i;
                } else if (filter instanceof AuthorizationFilter) {
                    authorizationIndex = i;
                }
            }

            assertThat(dualTokenCount).isEqualTo(1);
            assertThat(dualTokenIndex).isGreaterThanOrEqualTo(0);
            assertThat(anonymousIndex).isGreaterThan(dualTokenIndex);
            assertThat(exceptionTranslationIndex).isGreaterThan(dualTokenIndex);
            assertThat(authorizationIndex).isGreaterThan(dualTokenIndex);
        });
    }

    @Test
    void autoConfigurationImportsRegistersInvoxSecurityAutoConfiguration() {
        ImportCandidates candidates = ImportCandidates.load(
                AutoConfiguration.class,
                InvoxSecurityAutoConfigurationTest.class.getClassLoader()
        );
        assertThat(candidates.getCandidates())
                .contains(InvoxSecurityAutoConfiguration.class.getName());
    }

    @Test
    void startsCleanlyWithoutOptionalHibernateOrSpringOrmOnClasspath() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        WebMvcAutoConfiguration.class,
                        SecurityAutoConfiguration.class,
                        UserDetailsServiceAutoConfiguration.class,
                        InvoxSecurityAutoConfiguration.class
                ))
                .withClassLoader(new FilteredClassLoader("org.hibernate", "org.springframework.orm"))
                .withPropertyValues(
                        "invox.security.apim-assertion.issuer=" + APIM_ISSUER,
                        "invox.security.apim-assertion.public-key-pem=" + apimPublicKeyPem,
                        "invox.security.workspace-token.issuer=" + WORKSPACE_ISSUER,
                        "invox.security.workspace-token.public-key-pem=" + workspacePublicKeyPem
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                    assertThat(context).hasSingleBean(CorrelationIdFilter.class);
                    assertThat(context).hasSingleBean(GlobalProblemDetailAdvice.class);
                    assertThat(context).doesNotHaveBean(UserDetailsService.class);
                    assertThat(context.containsBean("tenantIdentifierResolver")).isFalse();
                    assertThat(context.containsBean("invoxTenantIdentifierHibernatePropertiesCustomizer")).isFalse();
                    assertThat(context.containsBean("optimisticLockingProblemDetailAdvice")).isFalse();
                });
    }

    @Test
    void hibernatePropertiesCustomizerBindsTenantIdentifierResolverAndRespectsOverride() {
        withValidKeys().run(context -> {
            assertThat(context).hasNotFailed();
            TenantIdentifierResolverImpl resolver = context.getBean(TenantIdentifierResolverImpl.class);
            assertThat(resolver.isReady()).isTrue();
            assertThatThrownBy(resolver::resolveCurrentTenantIdentifier)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("TenantContext not set");
            HibernatePropertiesCustomizer customizer = context.getBean(HibernatePropertiesCustomizer.class);

            Map<String, Object> defaultProps = new HashMap<>();
            customizer.customize(defaultProps);
            assertThat(defaultProps).containsEntry("hibernate.tenant_identifier_resolver", resolver);

            Map<String, Object> overriddenProps = new HashMap<>();
            Object explicitOverride = "com.example.CustomTenantIdentifierResolver";
            overriddenProps.put("hibernate.tenant_identifier_resolver", explicitOverride);
            customizer.customize(overriddenProps);
            assertThat(overriddenProps).containsEntry("hibernate.tenant_identifier_resolver", explicitOverride);
        });
    }

    @Test
    void hibernatePropertiesCustomizerBindsCustomTenantIdentifierResolverBean() {
        withValidKeys()
                .withUserConfiguration(CustomTenantResolverConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(TenantIdentifierResolverImpl.class);
                    CurrentTenantIdentifierResolver<?> customResolver =
                            context.getBean(CurrentTenantIdentifierResolver.class);
                    HibernatePropertiesCustomizer customizer =
                            context.getBean(HibernatePropertiesCustomizer.class);

                    Map<String, Object> props = new HashMap<>();
                    customizer.customize(props);
                    assertThat(props).containsEntry("hibernate.tenant_identifier_resolver", customResolver);
                });
    }

    @Test
    void suppressesDefaultInMemoryUserDetailsServiceWithFailClosedAuthenticationManager() {
        withValidKeys().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(UserDetailsService.class);
            assertThat(context).hasSingleBean(AuthenticationManager.class);

            AuthenticationManager manager = context.getBean(AuthenticationManager.class);
            assertThatThrownBy(() -> manager.authenticate(
                    new UsernamePasswordAuthenticationToken("user", "password")
            )).isInstanceOf(AuthenticationServiceException.class);
        });
    }

    @Test
    void emailBootstrapFailsStartupUnlessAllowlistedDevProfileIsActive() {
        // Fails with no active profile, prod, azure, and staging
        for (String profile : new String[]{"", "prod", "azure", "staging"}) {
            WebApplicationContextRunner runner = withValidKeys()
                    .withPropertyValues(
                            "invox.security.super-admin.allow-email-bootstrap=true",
                            "invox.security.super-admin.bootstrap-emails=admin@invox.test"
                    );
            if (!profile.isEmpty()) {
                runner = runner.withPropertyValues("spring.profiles.active=" + profile);
            }
            runner.run(context -> {
                assertThat(context).as("profile=%s", profile).hasFailed();
                assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("allow-email-bootstrap");
            });
        }

        // Succeeds under allowlisted local, dev, and test profiles
        for (String profile : new String[]{"local", "dev", "test"}) {
            withValidKeys()
                    .withPropertyValues(
                            "spring.profiles.active=" + profile,
                            "invox.security.super-admin.allow-email-bootstrap=true",
                            "invox.security.super-admin.bootstrap-emails=admin@invox.test"
                    )
                    .run(context -> assertThat(context).as("profile=%s", profile).hasNotFailed());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomTenantResolverConfiguration {
        @Bean
        CurrentTenantIdentifierResolver<UUID> customTenantIdentifierResolver() {
            return new CurrentTenantIdentifierResolver<>() {
                @Override
                public UUID resolveCurrentTenantIdentifier() {
                    return UUID.randomUUID();
                }

                @Override
                public boolean validateExistingCurrentSessions() {
                    return true;
                }
            };
        }
    }

    private WebApplicationContextRunner withValidKeys() {
        return contextRunner.withPropertyValues(
                "invox.security.apim-assertion.issuer=" + APIM_ISSUER,
                "invox.security.apim-assertion.public-key-pem=" + apimPublicKeyPem,
                "invox.security.workspace-token.issuer=" + WORKSPACE_ISSUER,
                "invox.security.workspace-token.public-key-pem=" + workspacePublicKeyPem
        );
    }

    private MockMvc buildMockMvc(org.springframework.web.context.WebApplicationContext context) {
        CorrelationIdFilter correlationIdFilter = context.getBean(CorrelationIdFilter.class);
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter)
                .apply(springSecurity())
                .build();
    }

    private void assertProblemDetail(MockHttpServletResponse response, int expectedStatus, String expectedCorrelationId)
            throws Exception {
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).isNotNull();
        assertThat(MediaType.parseMediaType(response.getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .isTrue();
        JsonNode body = objectMapper.readTree(response.getContentAsByteArray());
        assertThat(body.path("status").asInt()).isEqualTo(expectedStatus);
        assertThat(body.path("title").asText()).isNotBlank();
        assertThat(body.path("detail").asText()).isNotBlank();
        assertThat(body.path("correlationId").asText()).isEqualTo(expectedCorrelationId);
    }

    private static String signApim(String sub, String email) {
        return TestKeyPairSupport.signRs256(
                apimKeyPair,
                APIM_ISSUER,
                sub,
                email,
                null,
                null,
                Instant.now().plusSeconds(300),
                Map.of()
        );
    }

    private static String signWorkspace(String sub, UUID tenantId, String role) {
        return TestKeyPairSupport.signRs256(
                workspaceKeyPair,
                WORKSPACE_ISSUER,
                sub,
                null,
                tenantId,
                role,
                Instant.now().plusSeconds(300),
                Map.of("membership_ver", 1)
        );
    }

    @Configuration(proxyBeanMethods = false)
    static class TestEndpointConfiguration {
        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    @RestController
    static class TestController {

        @GetMapping("/api/v1/invoices/issue")
        @PreAuthorize("hasAuthority('invoices:issue')")
        Map<String, String> issueInvoice() {
            UUID tenantId = TenantContext.getTenantId();
            return Map.of("tenantId", tenantId != null ? tenantId.toString() : "");
        }

        @GetMapping("/actuator/health/readiness")
        Map<String, String> readiness() {
            return Map.of("status", "UP");
        }
    }
}
