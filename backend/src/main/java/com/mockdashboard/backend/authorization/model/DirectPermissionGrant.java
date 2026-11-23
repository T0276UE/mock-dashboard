package com.mockdashboard.backend.authorization.model;

import java.time.Instant;
import java.util.UUID;

public record DirectPermissionGrant(
    long grantId,
    UUID userId,
    UUID organizationId,
    String permissionCode,
    String scopeType,
    String scopeId,
    UUID grantedByUserId,
    Instant grantedAt,
    Instant expiresAt,
    Instant revokedAt,
    UUID revokedByUserId,
    boolean permissionDefined,
    boolean permissionActive
) {
    public boolean isEffectiveAt(Instant instant) {
        return permissionDefined
            && permissionActive
            && revokedAt == null
            && (expiresAt == null || expiresAt.isAfter(instant));
    }
}
