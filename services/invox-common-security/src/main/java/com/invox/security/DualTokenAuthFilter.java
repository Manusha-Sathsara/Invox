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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
    private static final String WSO2_ROLE_CLAIM = "http://wso2.org/claims/role";
    public static final String ROLE_PLATFORM_ADMIN = "ROLE_PLATFORM_ADMIN";
    public static final String PLATFORM_READ_AUTHORITY = "platform:read";
    public static final String PLATFORM_MANAGE_AUTHORITY = "platform:manage";
    private static final UUID NIL_TENANT_ID = new UUID(0L, 0L);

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
        return matchesAny(request, InvoxSecurityHttpSupport.resolvePath(request), properties.getPermitAllPaths());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = InvoxSecurityHttpSupport.resolvePath(request);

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
        if (!InvoxSecurityHttpSupport.hasText(sub)) {
            writeProblem(response, HttpStatus.UNAUTHORIZED, "Invalid gateway identity token subject", path);
            return;
        }
        String email = extractEmail(apimClaims);
        PlatformAccess platformAccess = resolvePlatformAccess(apimClaims, sub, email);

        if (matchesAny(request, path, properties.getIdentityOnlyPaths())) {
            proceedIdentityOnly(request, response, filterChain, sub, email, platformAccess);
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
            proceedIdentityOnly(request, response, filterChain, sub, email, platformAccess);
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

        // Tenant-scoped routes derive granted authorities strictly from WorkspaceRole (zero platform:* escalation).
        InvoxPrincipal principal = new InvoxPrincipal(
                sub,
                email,
                tenantId,
                role,
                permissions,
                membershipVersion,
                platformAccess.platformRoles(),
                platformAccess.platformScopes(),
                platformAccess.superAdminEligible()
        );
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
            String email,
            PlatformAccess platformAccess
    ) throws ServletException, IOException {
        InvoxPrincipal principal = new InvoxPrincipal(
                sub,
                email,
                null,
                null,
                Set.of(),
                0L,
                platformAccess.platformRoles(),
                platformAccess.platformScopes(),
                platformAccess.superAdminEligible()
        );
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, platformAccess.authorities());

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

    private PlatformAccess resolvePlatformAccess(JWTClaimsSet apimClaims, String sub, String email) {
        Set<String> platformRoles = extractPlatformRoles(apimClaims);
        Set<String> platformScopes = extractPlatformScopes(apimClaims);
        InvoxSecurityProperties.SuperAdminProperties cfg = properties.getSuperAdmin();

        String requiredRole = cfg.getRequiredRole() != null ? cfg.getRequiredRole().trim() : "";
        boolean hasRequiredRole = InvoxSecurityHttpSupport.hasText(requiredRole)
                && platformRoles.contains(requiredRole);

        boolean matchedBootstrap = isMatchedBootstrapAdmin(apimClaims, extractStrictEmail(apimClaims), cfg);
        boolean superAdminEligible = hasRequiredRole || matchedBootstrap;

        List<GrantedAuthority> authorities = new ArrayList<>(3);
        if (matchedBootstrap) {
            log.warn(
                    "Local-dev email bootstrap granted platform admin access [correlationId={}, sub={}, email={}]",
                    MDC.get(CorrelationIdFilter.MDC_KEY),
                    sub,
                    email
            );
            authorities.add(new SimpleGrantedAuthority(ROLE_PLATFORM_ADMIN));
            authorities.add(new SimpleGrantedAuthority(PLATFORM_READ_AUTHORITY));
            authorities.add(new SimpleGrantedAuthority(PLATFORM_MANAGE_AUTHORITY));
        } else if (hasRequiredRole) {
            if (!cfg.isRequireScopesWithRole()) {
                authorities.add(new SimpleGrantedAuthority(ROLE_PLATFORM_ADMIN));
                authorities.add(new SimpleGrantedAuthority(PLATFORM_READ_AUTHORITY));
                authorities.add(new SimpleGrantedAuthority(PLATFORM_MANAGE_AUTHORITY));
            } else {
                String readScope = cfg.getReadScope() != null ? cfg.getReadScope().trim() : "";
                String manageScope = cfg.getManageScope() != null ? cfg.getManageScope().trim() : "";
                boolean hasManage = InvoxSecurityHttpSupport.hasText(manageScope)
                        && platformScopes.contains(manageScope);
                boolean hasRead = (InvoxSecurityHttpSupport.hasText(readScope)
                        && platformScopes.contains(readScope)) || hasManage;
                if (hasRead) {
                    authorities.add(new SimpleGrantedAuthority(PLATFORM_READ_AUTHORITY));
                }
                if (hasManage) {
                    authorities.add(new SimpleGrantedAuthority(PLATFORM_MANAGE_AUTHORITY));
                }
                if (hasRead || hasManage) {
                    authorities.add(new SimpleGrantedAuthority(ROLE_PLATFORM_ADMIN));
                }
            }
        }

        return new PlatformAccess(platformRoles, platformScopes, superAdminEligible, List.copyOf(authorities));
    }

    private static boolean isMatchedBootstrapAdmin(
            JWTClaimsSet claims,
            String email,
            InvoxSecurityProperties.SuperAdminProperties cfg
    ) {
        if (!cfg.isAllowEmailBootstrap() || cfg.getBootstrapEmails().isEmpty() || !InvoxSecurityHttpSupport.hasText(email)) {
            return false;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        boolean emailMatches = cfg.getBootstrapEmails().stream()
                .filter(InvoxSecurityHttpSupport::hasText)
                .map(entry -> entry.trim().toLowerCase(Locale.ROOT))
                .anyMatch(normalizedEmail::equals);
        if (!emailMatches) {
            return false;
        }
        return !cfg.isRequireEmailVerifiedForBootstrap() || isEmailVerified(claims);
    }

    private static boolean isEmailVerified(JWTClaimsSet claims) {
        Object value = claims.getClaim("email_verified");
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String str) {
            return "true".equalsIgnoreCase(str.trim());
        }
        return false;
    }

    /**
     * Reads ONLY explicit role claims ({@code roles} and {@code http://wso2.org/claims/role}).
     * {@code groups} is intentionally ignored to preserve strict authorization boundaries.
     */
    private static Set<String> extractPlatformRoles(JWTClaimsSet claims) {
        Set<String> roles = new LinkedHashSet<>();
        addClaimTokens(claims.getClaim("roles"), ",", roles);
        addClaimTokens(claims.getClaim(WSO2_ROLE_CLAIM), ",", roles);
        return Set.copyOf(roles);
    }

    private static Set<String> extractPlatformScopes(JWTClaimsSet claims) {
        Set<String> scopes = new LinkedHashSet<>();
        addClaimTokens(claims.getClaim("scope"), "\\s+", scopes);
        addClaimTokens(claims.getClaim("scp"), "\\s+", scopes);
        return Set.copyOf(scopes);
    }

    private static void addClaimTokens(Object rawClaim, String delimiterRegex, Set<String> target) {
        if (rawClaim == null) {
            return;
        }
        if (rawClaim instanceof String str) {
            for (String token : str.split(delimiterRegex)) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty()) {
                    target.add(trimmed);
                }
            }
            return;
        }
        if (rawClaim instanceof Collection<?> items) {
            for (Object item : items) {
                if (item instanceof String str) {
                    String trimmed = str.trim();
                    if (!trimmed.isEmpty()) {
                        target.add(trimmed);
                    }
                }
            }
        }
    }

    private record PlatformAccess(
            Set<String> platformRoles,
            Set<String> platformScopes,
            boolean superAdminEligible,
            List<GrantedAuthority> authorities
    ) {
    }

    private boolean matchesAny(HttpServletRequest request, String path, List<String> patterns) {
        if (patterns == null || patterns.isEmpty() || containsUnsafePathSyntax(path)) {
            return false;
        }
        String requestUri = request.getRequestURI();
        if (requestUri != null && containsUnsafePathSyntax(requestUri)) {
            return false;
        }
        for (String pattern : patterns) {
            if (InvoxSecurityHttpSupport.hasText(pattern) && pathMatcher.match(pattern, path)) {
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
        if (values.hasMoreElements() || !InvoxSecurityHttpSupport.hasText(value)) {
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

    /**
     * Reads strictly explicit email claims ({@code email} or WSO2 email URI) without falling back
     * to {@code preferred_username}, used for local-dev bootstrap authorization matching.
     */
    private static String extractStrictEmail(JWTClaimsSet claims) {
        String email = extractStringClaim(claims, "email");
        if (email != null) {
            return email;
        }
        return extractStringClaim(claims, WSO2_EMAIL_CLAIM);
    }

    private static String extractStringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        if (value instanceof String str && InvoxSecurityHttpSupport.hasText(str)) {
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
        // Reject the nil UUID sentinel reserved strictly for non-root Hibernate bootstrap.
        if (NIL_TENANT_ID.equals(tenantId)) {
            throw new IllegalArgumentException("Nil tenant_id claim is not allowed");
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

        InvoxSecurityHttpSupport.writeProblem(objectMapper, response, status, detail, path);
    }

    private static final class InvalidTokenHeaderException extends RuntimeException {
    }
}
