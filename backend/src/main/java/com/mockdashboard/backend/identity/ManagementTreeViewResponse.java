package com.mockdashboard.backend.identity;

import java.util.UUID;

public record ManagementTreeViewResponse(
    UUID viewerUserId,
    String viewType,
    UUID treeId,
    long treeVersion,
    UUID rootUserId,
    int requestedDepth,
    int availableDepth,
    ManagementTreeNodeResponse root
) {
}
