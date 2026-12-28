package com.invox.security;

import java.util.UUID;

/**
 * Thread-local holder for the active request's verified tenant and user context.
 * Callers must always invoke {@link #clear()} in a {@code finally} block to prevent
 * cross-tenant context leakage across pooled servlet threads.
 */
public final class TenantContext {

    private static final ThreadLocal<UUID> TENANT_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_EMAIL = new ThreadLocal<>();
    private static final ThreadLocal<WorkspaceRole> ROLE = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(UUID tenantId, String userId, String userEmail, WorkspaceRole role) {
        TENANT_ID.set(tenantId);
        USER_ID.set(userId);
        USER_EMAIL.set(userEmail);
        ROLE.set(role);
    }

    public static UUID getTenantId() {
        return TENANT_ID.get();
    }

    public static String getUserId() {
        return USER_ID.get();
    }

    public static String getUserEmail() {
        return USER_EMAIL.get();
    }

    public static WorkspaceRole getRole() {
        return ROLE.get();
    }

    public static void clear() {
        TENANT_ID.remove();
        USER_ID.remove();
        USER_EMAIL.remove();
        ROLE.remove();
    }
}
