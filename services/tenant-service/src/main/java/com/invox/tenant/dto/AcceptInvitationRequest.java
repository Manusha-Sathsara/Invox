package com.invox.tenant.dto;

import java.util.UUID;

public record AcceptInvitationRequest(
        String token,
        UUID invitationId
) {
}
