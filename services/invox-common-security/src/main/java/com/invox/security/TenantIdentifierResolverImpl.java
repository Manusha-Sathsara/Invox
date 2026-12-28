package com.invox.security;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fail-closed Hibernate 6 {@link CurrentTenantIdentifierResolver} backed by
 * {@link TenantContext}. Standalone instances always throw when no tenant is bound.
 * When wired by {@link InvoxSecurityAutoConfiguration}, a non-root sentinel UUID is
 * returned strictly during Spring context bootstrap (while Spring Data JPA inspects
 * the persistence provider via an unbound {@code EntityManager}), after which
 * {@link #markReady()} permanently enforces fail-closed rejection.
 */
public class TenantIdentifierResolverImpl implements CurrentTenantIdentifierResolver<UUID> {

    static final UUID BOOTSTRAP_TENANT_ID = new UUID(0L, 0L);

    private final AtomicBoolean ready;

    public TenantIdentifierResolverImpl() {
        this(true);
    }

    TenantIdentifierResolverImpl(boolean startReady) {
        this.ready = new AtomicBoolean(startReady);
    }

    @Override
    public UUID resolveCurrentTenantIdentifier() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            if (!ready.get()) {
                return BOOTSTRAP_TENANT_ID;
            }
            throw new IllegalStateException("TenantContext not set");
        }
        return tenantId;
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }

    @Override
    public boolean isRoot(UUID tenantId) {
        return false;
    }

    void markReady() {
        ready.set(true);
    }

    boolean isReady() {
        return ready.get();
    }
}
