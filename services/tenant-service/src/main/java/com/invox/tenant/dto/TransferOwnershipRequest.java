package com.invox.tenant.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record TransferOwnershipRequest(
        @NotNull(message = "Target membership ID is required")
        UUID targetMembershipId
) {
}
