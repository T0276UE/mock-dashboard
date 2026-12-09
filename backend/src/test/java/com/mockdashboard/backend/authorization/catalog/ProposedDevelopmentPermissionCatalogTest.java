package com.mockdashboard.backend.authorization.catalog;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProposedDevelopmentPermissionCatalogTest {

    @Test
    void containsOnlyTheNineProposedDevelopmentKeysAndNoApprovalSemantics() {
        assertThat(ProposedDevelopmentPermissionCatalog.entries())
            .extracting(ProposedDevelopmentPermissionCatalog.Entry::permissionCode)
            .containsExactly(
                "dashboard:view",
                "profile:read",
                "profile:update",
                "customers:read",
                "customer-access:read",
                "vehicles:read",
                "vehicles:upload",
                "products:read",
                "users:read"
            )
            .doesNotContain("users:update");

        assertThat(ProposedDevelopmentPermissionCatalog.entries())
            .allSatisfy(entry -> {
                assertThat(entry.resourceType()).isNotBlank();
                assertThat(entry.action()).isNotBlank();
                assertThat(entry.description()).isNotBlank();
                assertThat(entry.risk()).isIn("standard", "elevated", "critical");
            });
        assertThat(ProposedDevelopmentPermissionCatalog.entries().get(6).risk()).isEqualTo("elevated");
    }
}
