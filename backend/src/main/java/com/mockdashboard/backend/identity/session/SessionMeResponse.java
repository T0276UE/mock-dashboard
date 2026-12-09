package com.mockdashboard.backend.identity.session;

import java.util.List;

public record SessionMeResponse(
    String userId,
    String name,
    String role,
    String status,
    List<String> effectiveRoles,
    List<String> effectivePermissions,
    List<String> managedCustomerIds
) {
}
