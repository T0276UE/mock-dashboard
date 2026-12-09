package com.mockdashboard.backend.authorization.development;

import java.util.UUID;

public record DevelopmentProvisionedGrant(
    UUID userId,
    long grantId,
    String permissionCode,
    String scopeType,
    String scopeId,
    long resultingStateVersion,
    long auditEventId
) {
    public DevelopmentProvisionedGrant(
        UUID userId,
        long grantId,
        String permissionCode,
        String scopeType,
        String scopeId,
        long resultingStateVersion
    ) {
        this(userId, grantId, permissionCode, scopeType, scopeId, resultingStateVersion, 0L);
    }
}
