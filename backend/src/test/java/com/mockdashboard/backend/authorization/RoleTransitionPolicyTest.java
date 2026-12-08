package com.mockdashboard.backend.authorization;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleTransitionPolicyTest {

    private final RoleTransitionPolicy policy = new RoleTransitionPolicy();

    @Test
    void allowsNoOpAndAdminDemotionOnly() {
        assertThat(policy.requireAllowedTransition("user", "USER")).isEqualTo("user");
        assertThat(policy.requireAllowedTransition("admin", "user")).isEqualTo("user");
        assertThat(policy.requireAllowedTransition("admin", "admin")).isEqualTo("admin");
    }

    @Test
    void deniesPromotionAndUnsupportedCurrentOrRequestedRoles() {
        assertThatDenied("user", "admin");
        assertThatDenied("sysadmin", "user");
        assertThatDenied("user", "sysadmin");
        assertThatDenied(null, "user");
        assertThatDenied("admin", " ");
    }

    private void assertThatDenied(String currentRole, String requestedRole) {
        assertThatThrownBy(() -> policy.requireAllowedTransition(currentRole, requestedRole))
            .isInstanceOf(RoleTransitionPolicy.RoleTransitionDeniedException.class);
    }
}
