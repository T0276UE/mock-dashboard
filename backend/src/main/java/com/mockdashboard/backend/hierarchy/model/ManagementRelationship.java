package com.mockdashboard.backend.hierarchy.model;

public enum ManagementRelationship {
    SELF,
    DIRECT_REPORT,
    TRANSITIVE_DESCENDANT,
    UNRELATED,
    CROSS_ORGANIZATION,
    MISSING_HIERARCHY,
    INVALID_HIERARCHY
}
