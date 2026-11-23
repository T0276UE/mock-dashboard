package com.mockdashboard.backend.authorization.model;

public record PermissionDefinition(
    String permissionCode,
    String resourceType,
    String action,
    String description,
    boolean active,
    boolean directAssignmentAllowed
) {
}
