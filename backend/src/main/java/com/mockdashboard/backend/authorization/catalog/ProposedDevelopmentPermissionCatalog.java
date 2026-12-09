package com.mockdashboard.backend.authorization.catalog;

import java.util.List;

public final class ProposedDevelopmentPermissionCatalog {

    private static final List<Entry> ENTRIES = List.of(
        new Entry("dashboard:view", "dashboard", "view", "Open the marketplace dashboard", "standard"),
        new Entry("profile:read", "profile", "read", "Read the current user's profile", "standard"),
        new Entry("profile:update", "profile", "update", "Update the current user's profile", "standard"),
        new Entry("customers:read", "customers", "read", "Read customers in assigned scope", "standard"),
        new Entry("customer-access:read", "customer-access", "read", "Read customer assignments", "standard"),
        new Entry("vehicles:read", "vehicles", "read", "Read vehicles in assigned scope", "standard"),
        new Entry("vehicles:upload", "vehicles", "upload", "Upload and validate vehicle records", "elevated"),
        new Entry("products:read", "products", "read", "Read the product catalog", "standard"),
        new Entry("users:read", "users", "read", "Read organization users", "standard")
    );

    private ProposedDevelopmentPermissionCatalog() {
    }

    public static List<Entry> entries() {
        return ENTRIES;
    }

    public record Entry(
        String permissionCode,
        String resourceType,
        String action,
        String description,
        String risk
    ) {
    }
}
