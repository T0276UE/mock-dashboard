package com.mockdashboard.backend.authorization;

import java.util.UUID;

public record DevelopmentProvisionedGrant(
    UUID userId,
    long grantId,
    String permissionCode,
    String scopeType,
    String scopeId,
    long resultingStateVersion
) {
}
