package com.invox.security;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

import java.util.UUID;

/**
 * Fail-closed Hibernate 6 {@link CurrentTenantIdentifierResolver} backed by
 * {@link TenantContext}. Throws when no tenant is bound to prevent defaulting
 * to a shared or arbitrary tenant identifier.
 */
public class TenantIdentifierResolverImpl implements CurrentTenantIdentifierResolver<UUID> {

    @Override
    public UUID resolveCurrentTenantIdentifier() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }
}
