package com.invox.tenant.config;

import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code tenant-service} intentionally omits {@code @TenantId} on its entities because it serves
 * cross-tenant identity-only routes ({@code /my-workspaces}, {@code /invitations/me},
 * {@code /invitations/accept}, {@code /{slug}/context-token}) where {@code TenantContext} is {@code null}.
 * All {@code /current/**} operations explicitly require and filter by {@code TenantContext.getTenantId()}.
 *
 * <p>Overriding {@code invoxTenantIdentifierHibernatePropertiesCustomizer} as a no-op prevents Hibernate 6
 * from invoking the fail-closed {@code TenantIdentifierResolverImpl} during Spring Data repository
 * initialization or identity-only requests, without introducing any dummy or default tenant identifier.
 */
@Configuration
public class TenantServiceHibernateConfiguration {

    @Bean("invoxTenantIdentifierHibernatePropertiesCustomizer")
    public HibernatePropertiesCustomizer invoxTenantIdentifierHibernatePropertiesCustomizer() {
        return hibernateProperties -> {
            // Intentionally unbound in tenant-service; no entities carry @TenantId.
        };
    }
}
