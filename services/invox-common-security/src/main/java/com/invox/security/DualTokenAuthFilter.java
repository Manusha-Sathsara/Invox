package com.invox.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Verifies WSO2 APIM {@code X-JWT-Assertion} and Invox {@code X-Workspace-Token}
 * headers offline, enforces subject equality, ignores any client-supplied tenant
 * header or query parameter, and clears thread-local contexts in {@code finally}.
 */
public class DualTokenAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(DualTokenAuthFilter.class);
    private static final String WSO2_EMAIL_CLAIM = "http://wso2.org/claims/emailaddress";

    private final RsaJwtVerifier apimVerifier;
    private final RsaJwtVerifier workspaceVerifier;
    private final InvoxSecurityProperties properties;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public DualTokenAuthFilter(
            RsaJwtVerifier apimVerifier,
            RsaJwtVerifier workspaceVerifier,
            InvoxSecurityProperties properties,
            ObjectMapper objectMapper
    ) {
        this.apimVerifier = Objects.requireNonNull(apimVerifier, "apimVerifier must not be null");
        this.workspaceVerifier = Objects.requireNonNull(workspaceVerifier, "workspaceVerifier must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return matchesAny(resolvePath(request), properties.getPermitAllPaths());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = resolvePath(request);

        String rawApimToken;
        try {
            rawApimToken = extractSingleHeader(request, apimVerifier.getHeaderName(), true);
        } catch (InvalidTokenHeaderException ex) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Missing or invalid gateway identity token", path);
            return;
        }

        final JWTClaimsSet apimClaims;
        try {
            apimClaims = apimVerifier.verify(rawApimToken);
        } catch (JwtVerificationException ex) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid or expired gateway identity token", path);
            return;
        }

        String sub = apimClaims.getSubject();
        if (!hasText(sub)) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid gateway identity token subject", path);
            return;
        }
        String email = extractEmail(apimClaims);

        if (matchesAny(path, properties.getIdentityOnlyPaths())) {
            proceedIdentityOnly(request, response, filterChain, sub, email);
            return;
        }

        final String rawWorkspaceToken;
        try {
            rawWorkspaceToken = extractSingleHeader(
                    request,
                    workspaceVerifier.getHeaderName(),
                    properties.isRequireWorkspaceTokenByDefault()
            );
        } catch (InvalidTokenHeaderException ex) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Missing or invalid workspace token", path);
            return;
        }

        if (rawWorkspaceToken == null) {
            proceedIdentityOnly(request, response, filterChain, sub, email);
            return;
        }

        final JWTClaimsSet workspaceClaims;
        try {
            workspaceClaims = workspaceVerifier.verify(rawWorkspaceToken);
        } catch (JwtVerificationException ex) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid or expired workspace token", path);
            return;
        }

        String workspaceSub = workspaceClaims.getSubject();
        if (!sub.equals(workspaceSub)) {
            writeProblem(response, HttpStatus.FORBIDDEN, "Workspace token subject does not match authenticated user", path);
            return;
        }

        final UUID tenantId;
        final WorkspaceRole role;
        final long membershipVersion;
        try {
            tenantId = parseTenantId(workspaceClaims);
            role = parseRole(workspaceClaims);
            membershipVersion = parseMembershipVersion(workspaceClaims);
        } catch (IllegalArgumentException ex) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid workspace token claims", path);
            return;
        }

        // Permissions are always derived from the verified WorkspaceRole; token perms claims are ignored.
        Set<InvoxPermission> permissions = InvoxPermission.forRole(role);
        Set<String> permissionAuthorities = InvoxPermission.authoritiesForRole(role);
        List<GrantedAuthority> authorities = new ArrayList<>(permissionAuthorities.size() + 1);
        for (String authority : permissionAuthorities) {
            authorities.add(new SimpleGrantedAuthority(authority));
        }
        authorities.add(new SimpleGrantedAuthority("ROLE_" + role.name()));

        InvoxPrincipal principal = new InvoxPrincipal(sub, email, tenantId, role, permissions, membershipVersion);
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);

        try {
            TenantContext.set(tenantId, sub, email, role);
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }
    }

    private void proceedIdentityOnly(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain,
            String sub,
            String email
    ) throws ServletException, IOException {
        InvoxPrincipal principal = new InvoxPrincipal(sub, email, null, null, Set.of(), 0L);
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());

        try {
            TenantContext.clear();
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }
    }

    private String resolvePath(HttpServletRequest request) {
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

    private boolean matchesAny(String path, List<String> patterns) {
        if (patterns == null || patterns.isEmpty() || containsUnsafePathSyntax(path)) {
            return false;
        }
        for (String pattern : patterns) {
            if (hasText(pattern) && pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsUnsafePathSyntax(String path) {
        if (path == null) {
            return true;
        }
        if (path.contains(";") || path.contains("\\")) {
            return true;
        }
        if (path.equals("..") || path.startsWith("../") || path.endsWith("/..") || path.contains("/../")) {
            return true;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c");
    }

    private static String extractSingleHeader(HttpServletRequest request, String headerName, boolean required) {
        Enumeration<String> values = request.getHeaders(headerName);
        if (values == null || !values.hasMoreElements()) {
            if (required) {
                throw new InvalidTokenHeaderException();
            }
            return null;
        }
        String value = values.nextElement();
        if (values.hasMoreElements() || !hasText(value)) {
            throw new InvalidTokenHeaderException();
        }
        return value;
    }

    private static String extractEmail(JWTClaimsSet claims) {
        String email = extractStringClaim(claims, "email");
        if (email != null) {
            return email;
        }
        String preferredUsername = extractStringClaim(claims, "preferred_username");
        if (preferredUsername != null) {
            return preferredUsername;
        }
        return extractStringClaim(claims, WSO2_EMAIL_CLAIM);
    }

    private static String extractStringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        if (value instanceof String str && hasText(str)) {
            return str;
        }
        return null;
    }

    private static UUID parseTenantId(JWTClaimsSet claims) {
        String rawTenantId = extractStringClaim(claims, "tenant_id");
        if (rawTenantId == null) {
            throw new IllegalArgumentException("Missing tenant_id claim");
        }
        UUID tenantId = UUID.fromString(rawTenantId);
        // Reject Java UUID.fromString non-canonical short segments (e.g. "1-1-1-1-1").
        if (!tenantId.toString().equalsIgnoreCase(rawTenantId)) {
            throw new IllegalArgumentException("Non-canonical tenant_id claim");
        }
        return tenantId;
    }

    private static WorkspaceRole parseRole(JWTClaimsSet claims) {
        String rawRole = extractStringClaim(claims, "role");
        if (rawRole == null) {
            throw new IllegalArgumentException("Missing role claim");
        }
        return WorkspaceRole.valueOf(rawRole.toUpperCase(Locale.ROOT));
    }

    private static long parseMembershipVersion(JWTClaimsSet claims) {
        Object raw = claims.getClaim("membership_ver");
        if (raw == null) {
            return 0L;
        }
        if (raw instanceof Long || raw instanceof Integer || raw instanceof Short || raw instanceof Byte) {
            long version = ((Number) raw).longValue();
            if (version < 0L) {
                throw new IllegalArgumentException("Negative membership_ver claim");
            }
            return version;
        }
        throw new IllegalArgumentException("Invalid membership_ver claim type");
    }

    private void writeProblem(HttpServletResponse response, HttpStatus status, String detail, String path)
            throws IOException {
        SecurityContextHolder.clearContext();
        TenantContext.clear();

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        log.debug("Authentication rejected [status={}, correlationId={}]: {}", status.value(), correlationId, detail);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        if (hasText(path)) {
            try {
                problem.setInstance(URI.create(path));
            } catch (IllegalArgumentException ignored) {
                // Skip setting instance if the raw request path is not a valid URI.
            }
        }
        if (hasText(correlationId)) {
            problem.setProperty(CorrelationIdFilter.MDC_KEY, correlationId);
        }

        // Flatten into an RFC 7807 map so output stays flat even with a plain ObjectMapper lacking ProblemDetailJacksonMixin.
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

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static final class InvalidTokenHeaderException extends RuntimeException {
    }
}
