package com.invox.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantIdentifierResolverImplTest {

    private final TenantIdentifierResolverImpl resolver = new TenantIdentifierResolverImpl();

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void returnsTenantIdWhenTenantContextIsSet() {
        UUID tenantId = UUID.randomUUID();
        TenantContext.set(tenantId, "user-1", "alice@invox.test", WorkspaceRole.ADMIN);

        assertThat(resolver.resolveCurrentTenantIdentifier()).isEqualTo(tenantId);
    }

    @Test
    void throwsIllegalStateExceptionWhenTenantContextIsUnset() {
        assertThatThrownBy(resolver::resolveCurrentTenantIdentifier)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TenantContext not set");
    }

    @Test
    void validatesExistingCurrentSessions() {
        assertThat(resolver.validateExistingCurrentSessions()).isTrue();
    }
}
