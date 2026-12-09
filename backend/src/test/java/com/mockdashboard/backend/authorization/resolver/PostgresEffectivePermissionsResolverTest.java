package com.mockdashboard.backend.authorization.resolver;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostgresEffectivePermissionsResolverTest {

    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant NOW = Instant.parse("2026-11-23T12:00:00Z");

    private IdentityService identityService;
    private PermissionGrantRepository repository;
    private PostgresEffectivePermissionsResolver resolver;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        repository = mock(PermissionGrantRepository.class);
        resolver = new PostgresEffectivePermissionsResolver(
            identityService,
            repository,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        when(identityService.requireUserById(USER_ID.toString())).thenReturn(
            new DbAppUser(USER_ID, ORGANIZATION_ID, "Active user", null, "ACTIVE")
        );
        when(identityService.getCustomerAccess(USER_ID.toString())).thenReturn(List.of("CUST-1"));
        when(repository.findStateVersion(USER_ID)).thenReturn(3L);
    }

    @Test
    void resolvesOnlyValidDirectGrantsInAssignedCustomerScope() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "customers:read", "customer", "CUST-1", null, null, true, true),
            grant(2, "customers:update", "customer", "CUST-1", null, null, true, true),
            grant(3, "customers:read", "customer", "CUST-1", null, null, false, true),
            grant(4, "customers:read", "customer", "CUST-1", NOW.minusSeconds(1), null, true, true),
            grant(5, "customers:read", "customer", "CUST-1", null, NOW.minusSeconds(1), true, true),
            grant(6, "customers:read", "customer", "CUST-2", null, null, true, true),
            grant(7, "dashboard:view", "global", "*", null, null, true, true)
        ));

        var result = resolver.resolve(USER_ID);

        assertThat(result.userId()).isEqualTo(USER_ID);
        assertThat(result.version()).isEqualTo(3L);
        assertThat(result.permissions()).containsExactly(
            new EffectivePermission("customers:read", "customer", "CUST-1"),
            new EffectivePermission("customers:update", "customer", "CUST-1")
        );
        verify(identityService).getCustomerAccess(USER_ID.toString());
    }

    @Test
    void resolvesAnActiveDirectGrantAndAllowsTheExactCustomerScope() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "customers:read", "customer", "CUST-1", null, null, true, true)
        ));

        assertThat(resolver.hasPermission(USER_ID, "customers:read", "customer", "CUST-1")).isTrue();
    }

    @Test
    void customerAssignmentWritePermissionMustBeActiveUnexpiredAndUnrevoked() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "customer-access:update", "organization", ORGANIZATION_ID.toString(),
                null, null, true, true),
            grant(2, "customer-access:update", "organization", ORGANIZATION_ID.toString(),
                NOW.minusSeconds(1), null, true, true),
            grant(3, "customer-access:update", "organization", ORGANIZATION_ID.toString(),
                null, NOW.minusSeconds(1), true, true)
        ));

        assertThat(resolver.hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        )).isTrue();

        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(2, "customer-access:update", "organization", ORGANIZATION_ID.toString(),
                NOW.minusSeconds(1), null, true, true),
            grant(3, "customer-access:update", "organization", ORGANIZATION_ID.toString(),
                null, NOW.minusSeconds(1), true, true)
        ));
        assertThat(resolver.hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        )).isFalse();
    }

    @Test
    void userRoleUpdateGrantIsDeniedWhenExpiredRevokedOrWronglyScoped() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "users:role:update", "organization", ORGANIZATION_ID.toString(),
                NOW.minusSeconds(1), null, true, true),
            grant(2, "users:role:update", "organization", ORGANIZATION_ID.toString(),
                null, NOW.minusSeconds(1), true, true),
            grant(3, "users:role:update", "organization", UUID.randomUUID().toString(),
                null, null, true, true),
            grant(4, "users:role:update", "global", null,
                null, null, true, true)
        ));

        assertThat(resolver.hasPermission(
            USER_ID, "users:role:update", "organization", ORGANIZATION_ID.toString()
        )).isFalse();
    }

    @Test
    void returnsEmptySetForAdminWithoutDirectGrants() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of());

        assertThat(resolver.resolve(USER_ID).permissions()).isEmpty();
    }

    @Test
    void deniesUnsupportedOrMismatchedScope() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "customers:read", "customer", "CUST-1", null, null, true, true)
        ));

        assertThat(resolver.hasPermission(USER_ID, "customers:read", "customer", "CUST-2")).isFalse();
        assertThat(resolver.hasPermission(USER_ID, "dashboard:view", "global", "*")).isFalse();
        assertThat(resolver.hasPermission(USER_ID, "profile:read", "self", UUID.randomUUID().toString())).isFalse();
        assertThat(resolver.hasPermission(USER_ID, "users:read", "organization", UUID.randomUUID().toString())).isFalse();
        assertThat(resolver.hasPermission(USER_ID, " ", "customer", "CUST-1")).isFalse();
    }

    @Test
    void resolvesAllSupportedScopesWithoutExpandingTheirBoundaries() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of(
            grant(1, "dashboard:view", "global", null, null, null, true, true),
            grant(2, "profile:read", "self", null, null, null, true, true),
            grant(3, "users:read", "organization", ORGANIZATION_ID.toString(), null, null, true, true),
            grant(4, "customers:read", "customer", "CUST-1", null, null, true, true),
            grantWithOrganization(5, "users:read", "organization", UUID.randomUUID().toString(), true),
            grant(6, "users:read", "global", "*", null, null, true, true)
        ));

        assertThat(resolver.resolve(USER_ID).permissions()).containsExactly(
            new EffectivePermission("customers:read", "customer", "CUST-1"),
            new EffectivePermission("dashboard:view", "global", null),
            new EffectivePermission("profile:read", "self", null),
            new EffectivePermission("users:read", "organization", ORGANIZATION_ID.toString())
        );
        assertThat(resolver.hasPermission(USER_ID, "dashboard:view", "global", null)).isTrue();
        assertThat(resolver.hasPermission(USER_ID, "profile:read", "self", USER_ID.toString())).isTrue();
        assertThat(resolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString())).isTrue();
        assertThat(resolver.hasPermission(USER_ID, "users:read", "organization", UUID.randomUUID().toString())).isFalse();
    }

    @Test
    void rejectsUnknownOrInactiveUserUsingIdentityServiceContract() {
        when(identityService.requireUserById(USER_ID.toString()))
            .thenThrow(new IllegalStateException("Unknown or inactive user"));

        assertThatThrownBy(() -> resolver.resolve(USER_ID))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsNullUserIdWithoutCallingIdentityOrDatabaseServices() {
        assertThatThrownBy(() -> resolver.resolve(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("userId");
    }

    @Test
    void invalidPermissionRequestReturnsFalseAndDoesNotMaskValidResolutionErrors() {
        assertThat(resolver.hasPermission(null, "customers:read", "customer", "CUST-1")).isFalse();
        assertThat(resolver.hasPermission(USER_ID, null, "customer", "CUST-1")).isFalse();

        when(repository.findDirectGrants(USER_ID)).thenThrow(new IllegalStateException("database unavailable"));
        assertThatThrownBy(() -> resolver.hasPermission(USER_ID, "customers:read", "customer", "CUST-1"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("database unavailable");
    }

    @Test
    void deniesWhenThereAreNoDirectGrants() {
        when(repository.findDirectGrants(USER_ID)).thenReturn(List.of());

        assertThat(resolver.resolve(USER_ID).permissions()).isEmpty();
        assertThat(resolver.hasPermission(USER_ID, "customers:read", "customer", "CUST-1")).isFalse();
    }

    private DirectPermissionGrant grant(
        long id,
        String code,
        String scopeType,
        String scopeId,
        Instant expiresAt,
        Instant revokedAt,
        boolean defined,
        boolean active
    ) {
        return new DirectPermissionGrant(
            id,
            USER_ID,
            ORGANIZATION_ID,
            code,
            scopeType,
            scopeId,
            UUID.randomUUID(),
            NOW.minusSeconds(60),
            expiresAt,
            revokedAt,
            revokedAt == null ? null : UUID.randomUUID(),
            defined,
            active
        );
    }

    private DirectPermissionGrant grantWithOrganization(
        long id,
        String code,
        String scopeType,
        String scopeId,
        boolean permissionActive
    ) {
        return new DirectPermissionGrant(
            id,
            USER_ID,
            UUID.randomUUID(),
            code,
            scopeType,
            scopeId,
            UUID.randomUUID(),
            NOW.minusSeconds(60),
            null,
            null,
            null,
            true,
            permissionActive
        );
    }
}
