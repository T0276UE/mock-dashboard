package com.mockdashboard.backend.identity;

import java.util.List;
import java.util.UUID;

public record ManagementTreeNodeResponse(
    UUID userId,
    String displayName,
    String email,
    String status,
    String role,
    UUID managerUserId,
    int depth,
    int directReportCount,
    boolean hasMoreChildren,
    List<ManagementTreeNodeResponse> children
) {
}
