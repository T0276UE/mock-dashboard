package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.model.EffectivePermissionSet;

import java.util.UUID;

public interface EffectivePermissionsResolver {

    EffectivePermissionSet resolve(UUID userId);

    boolean hasPermission(UUID userId, String permissionCode, String scopeType, String scopeId);
}
