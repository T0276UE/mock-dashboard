package com.mockdashboard.backend.authorization.model;

import java.util.List;
import java.util.UUID;

public record EffectivePermissionSet(
    UUID userId,
    long version,
    List<EffectivePermission> permissions
) {
    public EffectivePermissionSet {
        permissions = List.copyOf(permissions);
    }
}
