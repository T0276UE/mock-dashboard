package com.mockdashboard.backend.authorization.development;

import java.time.Instant;
import java.util.UUID;

public record DevelopmentPermissionAuditSnapshot(
    long eventId,
    UUID organizationId,
    long grantId,
    UUID actorUserId,
    UUID targetUserId,
    String permissionCode,
    String operation,
    String scopeType,
    String scopeId,
    long stateVersion,
    String reason,
    Instant occurredAt
) {
}
