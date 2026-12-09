package com.mockdashboard.backend.authorization.model;

public record EffectivePermission(
    String permissionCode,
    String scopeType,
    String scopeId
) {
}
