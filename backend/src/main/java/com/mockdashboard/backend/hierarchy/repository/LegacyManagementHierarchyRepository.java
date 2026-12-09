package com.mockdashboard.backend.hierarchy.repository;

public interface LegacyManagementHierarchyRepository {

    boolean isInManagerHierarchy(String managerUserId, String userId);
}
