package com.invox.notification.config;

import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code notification-pdf-service} intentionally omits Hibernate {@code @TenantId} on
 * {@code PdfJob}, {@code PdfArtifact}, and {@code EmailOutbox} because background workers
 * and lease sweepers claim rows across all tenants outside any HTTP {@code TenantContext}.
 * Every user-facing service and repository query explicitly enforces a non-null, non-nil
 * {@code tenant_id = TenantContext.getTenantId()} predicate.
 *
 * <p>Overriding {@code invoxTenantIdentifierHibernatePropertiesCustomizer} as a no-op
 * prevents Hibernate 6 from invoking the fail-closed {@code TenantIdentifierResolverImpl}
 * on background worker or repository session initialization.
 */
@Configuration
public class NotificationHibernateConfiguration {

    @Bean("invoxTenantIdentifierHibernatePropertiesCustomizer")
    public HibernatePropertiesCustomizer invoxTenantIdentifierHibernatePropertiesCustomizer() {
        return hibernateProperties -> {
            // Intentionally unbound in notification-pdf-service; no entities carry @TenantId.
        };
    }
}
