package com.mockdashboard.backend.authorization.development;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record DevelopmentProvisioningSnapshot(
    int formatVersion,
    String databaseHost,
    String database,
    String schema,
    String createdAt,
    UUID organizationId,
    UUID managerUserId,
    UUID subordinateUserId,
    UUID administratorUserId,
    String customerId,
    Map<String, Boolean> originalAssignmentFlags,
    Map<String, String> provisionedCatalogRowVersions,
    List<UserPermissionStateSnapshot> initialUserStates,
    long initialAuditEventCount,
    List<DevelopmentPermissionAuditSnapshot> initialAuditEvents,
    List<DevelopmentProvisionedGrant> provisionedGrants
) {
    public record UserPermissionStateSnapshot(
        UUID userId,
        long version,
        List<DirectPermissionGrant> grants
    ) {
    }
}
