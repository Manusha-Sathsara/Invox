package com.invox.security;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceRolePermissionsTest {

    @Test
    void ownerHasAllEighteenPermissions() {
        Set<InvoxPermission> permissions = InvoxPermission.forRole(WorkspaceRole.OWNER);

        assertThat(InvoxPermission.values()).hasSize(18);
        assertThat(permissions).containsExactlyInAnyOrder(InvoxPermission.values());
        assertThat(permissions).containsExactlyInAnyOrder(
                InvoxPermission.WORKSPACE_DELETE,
                InvoxPermission.OWNERSHIP_TRANSFER,
                InvoxPermission.SETTINGS_MANAGE,
                InvoxPermission.MEMBERS_MANAGE,
                InvoxPermission.MEMBERS_INVITE,
                InvoxPermission.MEMBERS_READ,
                InvoxPermission.AUDIT_READ,
                InvoxPermission.CUSTOMERS_READ,
                InvoxPermission.CUSTOMERS_WRITE,
                InvoxPermission.PRODUCTS_READ,
                InvoxPermission.PRODUCTS_WRITE,
                InvoxPermission.INVOICES_READ,
                InvoxPermission.INVOICES_WRITE,
                InvoxPermission.INVOICES_ISSUE,
                InvoxPermission.INVOICES_VOID,
                InvoxPermission.PAYMENTS_READ,
                InvoxPermission.PAYMENTS_RECORD,
                InvoxPermission.PDF_DOWNLOAD
        );
    }

    @Test
    void adminHasAllPermissionsExceptWorkspaceDeleteAndOwnershipTransfer() {
        Set<InvoxPermission> permissions = InvoxPermission.forRole(WorkspaceRole.ADMIN);

        assertThat(permissions)
                .hasSize(16)
                .containsExactlyInAnyOrder(
                        InvoxPermission.SETTINGS_MANAGE,
                        InvoxPermission.MEMBERS_MANAGE,
                        InvoxPermission.MEMBERS_INVITE,
                        InvoxPermission.MEMBERS_READ,
                        InvoxPermission.AUDIT_READ,
                        InvoxPermission.CUSTOMERS_READ,
                        InvoxPermission.CUSTOMERS_WRITE,
                        InvoxPermission.PRODUCTS_READ,
                        InvoxPermission.PRODUCTS_WRITE,
                        InvoxPermission.INVOICES_READ,
                        InvoxPermission.INVOICES_WRITE,
                        InvoxPermission.INVOICES_ISSUE,
                        InvoxPermission.INVOICES_VOID,
                        InvoxPermission.PAYMENTS_READ,
                        InvoxPermission.PAYMENTS_RECORD,
                        InvoxPermission.PDF_DOWNLOAD
                )
                .doesNotContain(
                        InvoxPermission.WORKSPACE_DELETE,
                        InvoxPermission.OWNERSHIP_TRANSFER
                );
    }

    @Test
    void accountantHasOperationalBillingPermissionsOnly() {
        Set<InvoxPermission> permissions = InvoxPermission.forRole(WorkspaceRole.ACCOUNTANT);

        assertThat(permissions)
                .hasSize(12)
                .containsExactlyInAnyOrder(
                        InvoxPermission.MEMBERS_READ,
                        InvoxPermission.CUSTOMERS_READ,
                        InvoxPermission.CUSTOMERS_WRITE,
                        InvoxPermission.PRODUCTS_READ,
                        InvoxPermission.PRODUCTS_WRITE,
                        InvoxPermission.INVOICES_READ,
                        InvoxPermission.INVOICES_WRITE,
                        InvoxPermission.INVOICES_ISSUE,
                        InvoxPermission.INVOICES_VOID,
                        InvoxPermission.PAYMENTS_READ,
                        InvoxPermission.PAYMENTS_RECORD,
                        InvoxPermission.PDF_DOWNLOAD
                )
                .doesNotContain(
                        InvoxPermission.WORKSPACE_DELETE,
                        InvoxPermission.OWNERSHIP_TRANSFER,
                        InvoxPermission.SETTINGS_MANAGE,
                        InvoxPermission.MEMBERS_MANAGE,
                        InvoxPermission.MEMBERS_INVITE,
                        InvoxPermission.AUDIT_READ
                );
    }

    @Test
    void viewerHasReadAndPdfDownloadPermissionsOnly() {
        Set<InvoxPermission> permissions = InvoxPermission.forRole(WorkspaceRole.VIEWER);

        assertThat(permissions)
                .hasSize(6)
                .containsExactlyInAnyOrder(
                        InvoxPermission.MEMBERS_READ,
                        InvoxPermission.CUSTOMERS_READ,
                        InvoxPermission.PRODUCTS_READ,
                        InvoxPermission.INVOICES_READ,
                        InvoxPermission.PAYMENTS_READ,
                        InvoxPermission.PDF_DOWNLOAD
                )
                .doesNotContain(
                        InvoxPermission.WORKSPACE_DELETE,
                        InvoxPermission.OWNERSHIP_TRANSFER,
                        InvoxPermission.SETTINGS_MANAGE,
                        InvoxPermission.MEMBERS_MANAGE,
                        InvoxPermission.MEMBERS_INVITE,
                        InvoxPermission.AUDIT_READ,
                        InvoxPermission.CUSTOMERS_WRITE,
                        InvoxPermission.PRODUCTS_WRITE,
                        InvoxPermission.INVOICES_WRITE,
                        InvoxPermission.INVOICES_ISSUE,
                        InvoxPermission.INVOICES_VOID,
                        InvoxPermission.PAYMENTS_RECORD
                );
    }

    @Test
    void forRoleAndAuthoritiesForRoleRejectNull() {
        assertThatThrownBy(() -> InvoxPermission.forRole(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InvoxPermission.authoritiesForRole(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void authoritiesForRoleAccountantReturnsExactAuthorityStrings() {
        Set<String> authorities = InvoxPermission.authoritiesForRole(WorkspaceRole.ACCOUNTANT);

        assertThat(authorities)
                .containsExactlyInAnyOrder(
                        "members:read",
                        "customers:read",
                        "customers:write",
                        "products:read",
                        "products:write",
                        "invoices:read",
                        "invoices:write",
                        "invoices:issue",
                        "invoices:void",
                        "payments:read",
                        "payments:record",
                        "pdf:download"
                )
                .doesNotContain(
                        "workspace:delete",
                        "ownership:transfer",
                        "members:invite",
                        "members:manage",
                        "settings:manage",
                        "audit:read"
                );
    }

    @Test
    void allPermissionAuthorityStringsMatchSpecVerbatim() {
        assertThat(InvoxPermission.WORKSPACE_DELETE.authority()).isEqualTo("workspace:delete");
        assertThat(InvoxPermission.OWNERSHIP_TRANSFER.authority()).isEqualTo("ownership:transfer");
        assertThat(InvoxPermission.SETTINGS_MANAGE.authority()).isEqualTo("settings:manage");
        assertThat(InvoxPermission.MEMBERS_MANAGE.authority()).isEqualTo("members:manage");
        assertThat(InvoxPermission.MEMBERS_INVITE.authority()).isEqualTo("members:invite");
        assertThat(InvoxPermission.MEMBERS_READ.authority()).isEqualTo("members:read");
        assertThat(InvoxPermission.AUDIT_READ.authority()).isEqualTo("audit:read");
        assertThat(InvoxPermission.CUSTOMERS_READ.authority()).isEqualTo("customers:read");
        assertThat(InvoxPermission.CUSTOMERS_WRITE.authority()).isEqualTo("customers:write");
        assertThat(InvoxPermission.PRODUCTS_READ.authority()).isEqualTo("products:read");
        assertThat(InvoxPermission.PRODUCTS_WRITE.authority()).isEqualTo("products:write");
        assertThat(InvoxPermission.INVOICES_READ.authority()).isEqualTo("invoices:read");
        assertThat(InvoxPermission.INVOICES_WRITE.authority()).isEqualTo("invoices:write");
        assertThat(InvoxPermission.INVOICES_ISSUE.authority()).isEqualTo("invoices:issue");
        assertThat(InvoxPermission.INVOICES_VOID.authority()).isEqualTo("invoices:void");
        assertThat(InvoxPermission.PAYMENTS_READ.authority()).isEqualTo("payments:read");
        assertThat(InvoxPermission.PAYMENTS_RECORD.authority()).isEqualTo("payments:record");
        assertThat(InvoxPermission.PDF_DOWNLOAD.authority()).isEqualTo("pdf:download");
    }

    @Test
    void returnedSetsAreUnmodifiableForAllRoles() {
        for (WorkspaceRole role : WorkspaceRole.values()) {
            Set<InvoxPermission> permissions = InvoxPermission.forRole(role);
            Set<String> authorities = InvoxPermission.authoritiesForRole(role);

            assertThatThrownBy(() -> permissions.add(InvoxPermission.WORKSPACE_DELETE))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> permissions.remove(InvoxPermission.MEMBERS_READ))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> authorities.add("workspace:delete"))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> authorities.remove("members:read"))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Test
    void invoxPrincipalRejectsBlankSub() {
        UUID tenantId = UUID.randomUUID();
        Set<InvoxPermission> perms = Set.of(InvoxPermission.INVOICES_READ);

        assertThatThrownBy(() -> new InvoxPrincipal(null, "a@invox.test", tenantId, WorkspaceRole.VIEWER, perms, 1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InvoxPrincipal("", "a@invox.test", tenantId, WorkspaceRole.VIEWER, perms, 1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InvoxPrincipal("   ", "a@invox.test", tenantId, WorkspaceRole.VIEWER, perms, 1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invoxPrincipalDefensivelyCopiesPermissionsAndAllowsNullTenantAndRole() {
        Set<InvoxPermission> mutable = new HashSet<>(EnumSet.of(InvoxPermission.INVOICES_READ));
        InvoxPrincipal principal = new InvoxPrincipal("user-sub-1", "a@invox.test", null, null, mutable, 0L);

        mutable.add(InvoxPermission.WORKSPACE_DELETE);

        assertThat(principal.sub()).isEqualTo("user-sub-1");
        assertThat(principal.email()).isEqualTo("a@invox.test");
        assertThat(principal.tenantId()).isNull();
        assertThat(principal.role()).isNull();
        assertThat(principal.membershipVersion()).isZero();
        assertThat(principal.permissions()).containsExactly(InvoxPermission.INVOICES_READ);
        assertThatThrownBy(() -> principal.permissions().add(InvoxPermission.SETTINGS_MANAGE))
                .isInstanceOf(UnsupportedOperationException.class);

        InvoxPrincipal nullPerms = new InvoxPrincipal("user-sub-2", "b@invox.test", null, null, null, 2L);
        assertThat(nullPerms.permissions()).isEmpty();
        assertThatThrownBy(() -> nullPerms.permissions().add(InvoxPermission.MEMBERS_READ))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void tenantContextStoresAndClearsAllFourFields() {
        UUID tenantId = UUID.randomUUID();
        TenantContext.set(tenantId, "user-123", "alice@invox.test", WorkspaceRole.ACCOUNTANT);

        assertThat(TenantContext.getTenantId()).isEqualTo(tenantId);
        assertThat(TenantContext.getUserId()).isEqualTo("user-123");
        assertThat(TenantContext.getUserEmail()).isEqualTo("alice@invox.test");
        assertThat(TenantContext.getRole()).isEqualTo(WorkspaceRole.ACCOUNTANT);

        TenantContext.clear();

        assertThat(TenantContext.getTenantId()).isNull();
        assertThat(TenantContext.getUserId()).isNull();
        assertThat(TenantContext.getUserEmail()).isNull();
        assertThat(TenantContext.getRole()).isNull();
    }
}
