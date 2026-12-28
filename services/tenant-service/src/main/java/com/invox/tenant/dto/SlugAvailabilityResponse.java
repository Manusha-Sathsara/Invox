package com.invox.tenant.dto;

public record SlugAvailabilityResponse(
        String slug,
        boolean available
) {
}
