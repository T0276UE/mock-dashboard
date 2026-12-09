package com.mockdashboard.backend.authorization.model;

import com.mockdashboard.backend.authorization.resolver.EffectivePermission;

import java.util.List;
import java.util.UUID;

public record PermissionCompatibilityComparison(
    UUID userId,
    List<String> legacyRolePermissions,
    List<EffectivePermission> directEffectivePermissions,
    List<String> legacyOnlyPermissions,
    List<String> grantOnlyPermissions
) {
    public PermissionCompatibilityComparison {
        legacyRolePermissions = List.copyOf(legacyRolePermissions);
        directEffectivePermissions = List.copyOf(directEffectivePermissions);
        legacyOnlyPermissions = List.copyOf(legacyOnlyPermissions);
        grantOnlyPermissions = List.copyOf(grantOnlyPermissions);
    }
}
