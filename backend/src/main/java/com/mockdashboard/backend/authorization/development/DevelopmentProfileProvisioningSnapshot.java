package com.mockdashboard.backend.authorization.development;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recovery record for the opt-in, non-web development profile scenario.
 * This is intentionally separate from the single-manager provisioning snapshot
 * so the existing CVPDS-1620 workflow remains backwards compatible.
 */
public record DevelopmentProfileProvisioningSnapshot(
    int formatVersion,
    String databaseHost,
    String database,
    String schema,
    String createdAt,
    UUID organizationId,
    UUID actorUserId,
    Map<UUID, String> originalRoles,
    Map<UUID, String> provisionedRoles,
    Map<String, Boolean> originalAssignmentFlags,
    Map<String, String> provisionedCatalogRowVersions,
    List<UserPermissionStateSnapshot> initialUserStates,
    List<DevelopmentProvisionedGrant> provisionedGrants
) {
    public record UserPermissionStateSnapshot(
        UUID userId,
        long version,
        List<DirectPermissionGrant> grants
    ) {
    }
}
