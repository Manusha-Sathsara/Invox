package com.invox.security;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Fine-grained Invox permissions mapped from {@link WorkspaceRole} values.
 */
public enum InvoxPermission {
    WORKSPACE_DELETE("workspace:delete"),
    OWNERSHIP_TRANSFER("ownership:transfer"),
    SETTINGS_MANAGE("settings:manage"),
    MEMBERS_MANAGE("members:manage"),
    MEMBERS_INVITE("members:invite"),
    MEMBERS_READ("members:read"),
    AUDIT_READ("audit:read"),
    CUSTOMERS_READ("customers:read"),
    CUSTOMERS_WRITE("customers:write"),
    PRODUCTS_READ("products:read"),
    PRODUCTS_WRITE("products:write"),
    INVOICES_READ("invoices:read"),
    INVOICES_WRITE("invoices:write"),
    INVOICES_ISSUE("invoices:issue"),
    INVOICES_VOID("invoices:void"),
    PAYMENTS_READ("payments:read"),
    PAYMENTS_RECORD("payments:record"),
    PDF_DOWNLOAD("pdf:download");

    private static final Map<WorkspaceRole, Set<InvoxPermission>> ROLE_PERMISSIONS;
    private static final Map<WorkspaceRole, Set<String>> ROLE_AUTHORITIES;

    static {
        EnumMap<WorkspaceRole, Set<InvoxPermission>> permissionsByRole = new EnumMap<>(WorkspaceRole.class);

        EnumSet<InvoxPermission> ownerPermissions = EnumSet.allOf(InvoxPermission.class);
        EnumSet<InvoxPermission> adminPermissions = EnumSet.complementOf(
                EnumSet.of(WORKSPACE_DELETE, OWNERSHIP_TRANSFER)
        );
        EnumSet<InvoxPermission> accountantPermissions = EnumSet.of(
                MEMBERS_READ,
                CUSTOMERS_READ,
                CUSTOMERS_WRITE,
                PRODUCTS_READ,
                PRODUCTS_WRITE,
                INVOICES_READ,
                INVOICES_WRITE,
                INVOICES_ISSUE,
                INVOICES_VOID,
                PAYMENTS_READ,
                PAYMENTS_RECORD,
                PDF_DOWNLOAD
        );
        EnumSet<InvoxPermission> viewerPermissions = EnumSet.of(
                MEMBERS_READ,
                CUSTOMERS_READ,
                PRODUCTS_READ,
                INVOICES_READ,
                PAYMENTS_READ,
                PDF_DOWNLOAD
        );

        permissionsByRole.put(WorkspaceRole.OWNER, Collections.unmodifiableSet(ownerPermissions));
        permissionsByRole.put(WorkspaceRole.ADMIN, Collections.unmodifiableSet(adminPermissions));
        permissionsByRole.put(WorkspaceRole.ACCOUNTANT, Collections.unmodifiableSet(accountantPermissions));
        permissionsByRole.put(WorkspaceRole.VIEWER, Collections.unmodifiableSet(viewerPermissions));

        EnumMap<WorkspaceRole, Set<String>> authoritiesByRole = new EnumMap<>(WorkspaceRole.class);
        for (Map.Entry<WorkspaceRole, Set<InvoxPermission>> entry : permissionsByRole.entrySet()) {
            Set<String> authorities = new LinkedHashSet<>(entry.getValue().size());
            for (InvoxPermission permission : entry.getValue()) {
                authorities.add(permission.authority());
            }
            authoritiesByRole.put(entry.getKey(), Collections.unmodifiableSet(authorities));
        }

        ROLE_PERMISSIONS = Collections.unmodifiableMap(permissionsByRole);
        ROLE_AUTHORITIES = Collections.unmodifiableMap(authoritiesByRole);
    }

    private final String authority;

    InvoxPermission(String authority) {
        this.authority = authority;
    }

    public String authority() {
        return authority;
    }

    public static Set<InvoxPermission> forRole(WorkspaceRole role) {
        if (role == null) {
            throw new IllegalArgumentException("Workspace role must not be null");
        }
        return ROLE_PERMISSIONS.get(role);
    }

    public static Set<String> authoritiesForRole(WorkspaceRole role) {
        if (role == null) {
            throw new IllegalArgumentException("Workspace role must not be null");
        }
        return ROLE_AUTHORITIES.get(role);
    }
}
