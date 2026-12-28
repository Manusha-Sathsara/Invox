package com.invox.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spring Boot auto-configuration wiring Invox dual-token zero-trust security,
 * correlation ID propagation, RFC 7807 ProblemDetail error responses, and optional
 * Hibernate multi-tenant identifier resolution and Spring ORM optimistic-lock handling.
 */
@AutoConfiguration(before = SecurityAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({SecurityFilterChain.class, HttpSecurity.class})
@EnableConfigurationProperties(InvoxSecurityProperties.class)
@EnableMethodSecurity
public class InvoxSecurityAutoConfiguration {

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
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain invoxSecurityFilterChain(
            HttpSecurity http,
            @Qualifier("apimJwtVerifier") RsaJwtVerifier apimJwtVerifier,
            @Qualifier("workspaceJwtVerifier") RsaJwtVerifier workspaceJwtVerifier,
            InvoxSecurityProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) throws Exception {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        // Constructed directly here so Spring Boot does not auto-register a duplicate servlet filter outside the chain.
        DualTokenAuthFilter dualTokenAuthFilter = new DualTokenAuthFilter(
                apimJwtVerifier,
                workspaceJwtVerifier,
                properties,
                objectMapper
        );

        String[] permitAll = properties.getPermitAllPaths().stream()
                .filter(InvoxSecurityAutoConfiguration::hasText)
                .toArray(String[]::new);

        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) ->
                                writeProblem(objectMapper, request, response, HttpStatus.UNAUTHORIZED, "Authentication required"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeProblem(objectMapper, request, response, HttpStatus.FORBIDDEN, "Access denied")))
                .authorizeHttpRequests(auth -> {
                    if (permitAll.length > 0) {
                        auth.requestMatchers(permitAll).permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .addFilterBefore(dualTokenAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    @ConditionalOnMissingBean
    public GlobalProblemDetailAdvice globalProblemDetailAdvice() {
        return new GlobalProblemDetailAdvice();
    }

    private static void writeProblem(
            ObjectMapper objectMapper,
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String detail
    ) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());

        String path = resolvePath(request);
        if (hasText(path)) {
            try {
                problem.setInstance(URI.create(path));
            } catch (IllegalArgumentException ignored) {
                // Skip setting instance if the raw request path is not a valid URI.
            }
        }

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (hasText(correlationId)) {
            problem.setProperty(CorrelationIdFilter.MDC_KEY, correlationId);
        }

        // Flatten to an RFC 7807 map so output stays flat even with a plain ObjectMapper lacking ProblemDetailJacksonMixin.
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", problem.getType().toString());
        payload.put("title", problem.getTitle());
        payload.put("status", problem.getStatus());
        payload.put("detail", problem.getDetail());
        if (problem.getInstance() != null) {
            payload.put("instance", problem.getInstance().toString());
        }
        if (problem.getProperties() != null) {
            payload.putAll(problem.getProperties());
        }

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), payload);
    }

    private static String resolvePath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (hasText(servletPath)) {
            return servletPath;
        }
        String requestUri = request.getRequestURI();
        if (!hasText(requestUri)) {
            return "/";
        }
        String contextPath = request.getContextPath();
        if (hasText(contextPath) && requestUri.startsWith(contextPath)) {
            String stripped = requestUri.substring(contextPath.length());
            return stripped.isEmpty() ? "/" : stripped;
        }
        return requestUri;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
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
            return new TenantIdentifierResolverImpl();
        }
    }
}
