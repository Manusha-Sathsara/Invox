package com.invox.tenant.dto;

public record OwnershipTransferResponse(
        MemberResponse previousOwner,
        MemberResponse newOwner
) {
}
