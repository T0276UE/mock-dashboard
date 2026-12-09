package com.mockdashboard.backend.hierarchy.model;

public record ManagementTreeSnapshot(
    String structureJson,
    int schemaVersion
) {
}
