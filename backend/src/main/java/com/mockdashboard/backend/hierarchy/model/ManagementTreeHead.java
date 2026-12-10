package com.mockdashboard.backend.hierarchy.model;

import java.util.UUID;

public record ManagementTreeHead(
    UUID treeId,
    UUID organizationId,
    long currentVersion
) {
}
