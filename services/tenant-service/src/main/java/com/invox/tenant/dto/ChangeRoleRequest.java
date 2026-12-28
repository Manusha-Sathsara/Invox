package com.invox.tenant.dto;

import com.invox.security.WorkspaceRole;
import jakarta.validation.constraints.NotNull;

public record ChangeRoleRequest(
        @NotNull(message = "Role is required")
        WorkspaceRole role
) {
}
