package com.mockdashboard.backend.authorization.resolver;

public record EffectivePermission(
    String permissionCode,
    String scopeType,
    String scopeId
) {
}
