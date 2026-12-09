package com.mockdashboard.backend.authorization.legacy;

import com.mockdashboard.backend.identity.session.SessionMeResponse;
import com.mockdashboard.backend.authorization.resolver.EffectivePermission;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionSet;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.identity.IdentityService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionCompatibilityServiceTest {

    @Test
    void comparesLegacyRoleProjectionWithDirectGrantsWithoutChangingEitherSource() {
        UUID userId = UUID.randomUUID();
        IdentityService identityService = mock(IdentityService.class);
        EffectivePermissionsResolver resolver = mock(EffectivePermissionsResolver.class);
        when(identityService.buildSession(userId)).thenReturn(new SessionMeResponse(
            userId.toString(),
            "Marketplace user",
            "admin",
            "active",
            List.of("user", "admin"),
            List.of("dashboard:view", "customers:manage"),
            List.of("CUST-1")
        ));
        when(resolver.resolve(userId)).thenReturn(new EffectivePermissionSet(
            userId,
            4,
            List.of(new EffectivePermission("customers:read", "customer", "CUST-1"))
        ));

        var comparison = new PermissionCompatibilityService(identityService, resolver)
            .compareSessionPermissions(userId);

        assertThat(comparison.legacyRolePermissions()).containsExactly("customers:manage", "dashboard:view");
        assertThat(comparison.directEffectivePermissions())
            .containsExactly(new EffectivePermission("customers:read", "customer", "CUST-1"));
        assertThat(comparison.legacyOnlyPermissions()).containsExactly("customers:manage", "dashboard:view");
        assertThat(comparison.grantOnlyPermissions()).containsExactly("customers:read");
    }
}
