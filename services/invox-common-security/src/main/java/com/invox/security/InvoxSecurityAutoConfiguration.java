package com.invox.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationManagerResolver;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Spring Boot auto-configuration wiring Invox dual-token zero-trust security,
 * correlation ID propagation, RFC 7807 ProblemDetail error responses, and optional
 * Hibernate multi-tenant identifier resolution and Spring ORM optimistic-lock handling.
 */
@AutoConfiguration(before = {SecurityAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({SecurityFilterChain.class, HttpSecurity.class})
@EnableConfigurationProperties(InvoxSecurityProperties.class)
@EnableMethodSecurity
public class InvoxSecurityAutoConfiguration {

    private static final Set<String> BOOTSTRAP_ALLOWED_PROFILES = Set.of("local", "dev", "test");

    @Bean
    @ConditionalOnMissingBean(name = "apimJwtVerifier")
    public RsaJwtVerifier apimJwtVerifier(InvoxSecurityProperties properties) {
        return new RsaJwtVerifier("APIM assertion", properties.getApimAssertion(), properties.getClockSkewSeconds());
    }

    @Bean
    @ConditionalOnMissingBean(name = "workspaceJwtVerifier")
    public RsaJwtVerifier workspaceJwtVerifier(InvoxSecurityProperties properties) {
        return new RsaJwtVerifier("workspace token", properties.getWorkspaceToken(), properties.getClockSkewSeconds());
    }

    @Bean
    @ConditionalOnMissingBean
    public CorrelationIdFilter correlationIdFilter() {
        return new CorrelationIdFilter();
    }

    @Bean
    @ConditionalOnMissingBean(name = "correlationIdFilterRegistration")
    public FilterRegistrationBean<CorrelationIdFilter> correlationIdFilterRegistration(
            CorrelationIdFilter correlationIdFilter
    ) {
        FilterRegistrationBean<CorrelationIdFilter> registration =
                new FilterRegistrationBean<>(correlationIdFilter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean({
            AuthenticationManager.class,
            AuthenticationProvider.class,
            UserDetailsService.class,
            AuthenticationManagerResolver.class
    })
    public AuthenticationManager invoxAuthenticationManager() {
        return authentication -> {
            throw new AuthenticationServiceException(
                    "Interactive authentication is disabled; use Invox dual-token headers"
            );
        };
    }

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain invoxSecurityFilterChain(
            HttpSecurity http,
            @Qualifier("apimJwtVerifier") RsaJwtVerifier apimJwtVerifier,
            @Qualifier("workspaceJwtVerifier") RsaJwtVerifier workspaceJwtVerifier,
            InvoxSecurityProperties properties,
            Environment environment,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) throws Exception {
        validateSuperAdminBootstrapConfiguration(properties, environment);
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        // Constructed directly here so Spring Boot does not auto-register a duplicate servlet filter outside the chain.
        DualTokenAuthFilter dualTokenAuthFilter = new DualTokenAuthFilter(
                apimJwtVerifier,
                workspaceJwtVerifier,
                properties,
                objectMapper
        );

        String[] permitAll = properties.getPermitAllPaths().stream()
                .filter(InvoxSecurityHttpSupport::hasText)
                .toArray(String[]::new);

        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) ->
                                InvoxSecurityHttpSupport.writeProblem(
                                        objectMapper,
                                        response,
                                        HttpStatus.UNAUTHORIZED,
                                        "Authentication required",
                                        InvoxSecurityHttpSupport.resolvePath(request)))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                InvoxSecurityHttpSupport.writeProblem(
                                        objectMapper,
                                        response,
                                        HttpStatus.FORBIDDEN,
                                        "Access denied",
                                        InvoxSecurityHttpSupport.resolvePath(request))))
                .authorizeHttpRequests(auth -> {
                    if (permitAll.length > 0) {
                        auth.requestMatchers(permitAll).permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .addFilterBefore(dualTokenAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    static void validateSuperAdminBootstrapConfiguration(
            InvoxSecurityProperties properties,
            Environment environment
    ) {
        if (properties == null || !properties.getSuperAdmin().isAllowEmailBootstrap()) {
            return;
        }
        String[] activeProfiles = environment != null ? environment.getActiveProfiles() : new String[0];
        boolean allowed = Arrays.stream(activeProfiles)
                .filter(InvoxSecurityHttpSupport::hasText)
                .map(profile -> profile.trim().toLowerCase(Locale.ROOT))
                .anyMatch(BOOTSTRAP_ALLOWED_PROFILES::contains);
        if (!allowed) {
            throw new IllegalStateException(
                    "invox.security.super-admin.allow-email-bootstrap may only be enabled when an allowlisted "
                            + "dev profile (local, dev, test) is active"
            );
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalProblemDetailAdvice globalProblemDetailAdvice() {
        return new GlobalProblemDetailAdvice();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.orm.ObjectOptimisticLockingFailureException")
    static class OptimisticLockingAdviceConfiguration {

        @Bean
        @ConditionalOnMissingBean
        OptimisticLockingProblemDetailAdvice optimisticLockingProblemDetailAdvice() {
            return new OptimisticLockingProblemDetailAdvice();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.hibernate.context.spi.CurrentTenantIdentifierResolver")
    static class HibernateTenantResolverConfiguration {

        @Bean
        @ConditionalOnMissingBean(type = "org.hibernate.context.spi.CurrentTenantIdentifierResolver")
        TenantIdentifierResolverImpl tenantIdentifierResolver() {
            return new TenantIdentifierResolverImpl(false);
        }

        @Bean
        @ConditionalOnBean(TenantIdentifierResolverImpl.class)
        ApplicationListener<ContextRefreshedEvent> invoxTenantResolverReadyListener(
                TenantIdentifierResolverImpl resolver,
                ApplicationContext applicationContext
        ) {
            return event -> {
                if (event.getApplicationContext() == applicationContext) {
                    resolver.markReady();
                }
            };
        }

        @Configuration(proxyBeanMethods = false)
        @ConditionalOnClass(name = "org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer")
        static class HibernatePropertiesCustomizerConfiguration {

            private static final String TENANT_IDENTIFIER_RESOLVER_PROPERTY =
                    "hibernate.tenant_identifier_resolver";

            @Bean
            @ConditionalOnMissingBean(name = "invoxTenantIdentifierHibernatePropertiesCustomizer")
            org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer
            invoxTenantIdentifierHibernatePropertiesCustomizer(
                    org.hibernate.context.spi.CurrentTenantIdentifierResolver<?> tenantIdentifierResolver
            ) {
                return hibernateProperties -> hibernateProperties.putIfAbsent(
                        TENANT_IDENTIFIER_RESOLVER_PROPERTY,
                        tenantIdentifierResolver
                );
            }
        }
    }
}
