package com.mockdashboard.backend.authorization.catalog;

public record PermissionDefinition(
    String permissionCode,
    String resourceType,
    String action,
    String description,
    boolean active,
    boolean directAssignmentAllowed
) {
}
