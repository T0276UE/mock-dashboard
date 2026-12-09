package com.mockdashboard.backend.authorization.enforcement;

import com.mockdashboard.backend.authorization.resolver.EffectivePermission;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionSet;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionAuthorizationServiceTest {

    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ORGANIZATION_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private IdentityService identityService;
    private EffectivePermissionsResolver resolver;
    private UserHierarchyService hierarchyService;
    private PermissionAuthorizationService authorizationService;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        resolver = mock(EffectivePermissionsResolver.class);
        hierarchyService = mock(UserHierarchyService.class);

        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        AuthenticatedMarketplaceUserService authenticatedUserService =
            new AuthenticatedMarketplaceUserService(identityService, environment);
        authorizationService = new PermissionAuthorizationService(
            authenticatedUserService,
            resolver,
            identityService,
            hierarchyService
        );

        when(identityService.requireUserById(USER_ID.toString())).thenReturn(new DbAppUser(
            USER_ID,
            ORGANIZATION_ID,
            "Alex User",
            "alex@example.test",
            "ACTIVE"
        ));
    }

    @Test
    void hasPermissionUsesAuthenticatedUserAndMatchingOrganizationScope() {
        when(resolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(true);

        assertTrue(authorizationService.hasPermission(
            authentication(USER_ID, false),
            "users:read",
            "organization",
            ORGANIZATION_ID.toString()
        ));
    }

    @Test
    void requirePermissionRejectsMissingDirectGrantEvenForAdministrator() {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requirePermission(
                authentication(USER_ID, true),
                "users:read",
                "organization",
                ORGANIZATION_ID.toString()
            )
        ).getStatusCode());
    }

    @Test
    void hasPermissionRejectsAnotherOrganizationScope() {
        when(resolver.hasPermission(USER_ID, "users:read", "organization", OTHER_ORGANIZATION_ID.toString()))
            .thenReturn(false);
        assertFalse(authorizationService.hasPermission(
            authentication(USER_ID, false),
            "users:read",
            "organization",
            OTHER_ORGANIZATION_ID.toString()
        ));
        verify(resolver, never()).hasPermission(USER_ID, "users:read", "organization", OTHER_ORGANIZATION_ID.toString());
    }

    @Test
    void malformedScopeIsDeniedWithoutCallingResolver() {
        assertFalse(authorizationService.hasPermission(
            authentication(USER_ID, false),
            "users:read",
            "organization",
            "not-a-uuid"
        ));
        verify(resolver, never()).hasPermission(USER_ID, "users:read", "organization", "not-a-uuid");
    }

    @Test
    void scopePolicyRejectsUnapprovedPermissionScopeCombinations() {
        assertFalse(authorizationService.hasPermission(
            authentication(USER_ID, false),
            "users:read",
            "customer",
            "CUSTOMER-1"
        ));
        assertFalse(authorizationService.hasPermission(
            authentication(USER_ID, false),
            "products:read",
            "organization",
            ORGANIZATION_ID.toString()
        ));
        verify(resolver, never()).hasPermission(USER_ID, "users:read", "customer", "CUSTOMER-1");
    }

    @Test
    void customerAccessRequiresBothCurrentAssignmentAndEffectiveActionPermission() {
        when(identityService.hasCustomerAssignment(USER_ID, "CUSTOMER-1")).thenReturn(true);
        when(resolver.hasPermission(USER_ID, "vehicles:read", "customer", "CUSTOMER-1")).thenReturn(true);

        assertTrue(authorizationService.hasCustomerPermission(
            authentication(USER_ID, false),
            "vehicles:read",
            "CUSTOMER-1"
        ));

        when(identityService.hasCustomerAssignment(USER_ID, "CUSTOMER-2")).thenReturn(false);
        assertFalse(authorizationService.hasCustomerPermission(
            authentication(USER_ID, false),
            "vehicles:read",
            "CUSTOMER-2"
        ));
        verify(resolver, never()).hasPermission(USER_ID, "vehicles:read", "customer", "CUSTOMER-2");
    }

    @Test
    void managerUpdateRequiresItsOrganizationScopedActionPermissionAndDescendantTarget() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Target", null, "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.DIRECT_REPORT);
        when(resolver.hasPermission(
            USER_ID, "users:manager:update", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);

        assertEquals(
            targetId,
            authorizationService.requireUserManagerUpdateTarget(
                authentication(USER_ID, true),
                targetId
            ).id()
        );
        verify(resolver).hasPermission(
            USER_ID, "users:manager:update", "organization", ORGANIZATION_ID.toString()
        );

        UUID foreignTargetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb3");
        when(identityService.requireUserById(foreignTargetId.toString())).thenReturn(new DbAppUser(
            foreignTargetId, OTHER_ORGANIZATION_ID, "Foreign", null, "ACTIVE"
        ));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireUserManagerUpdateTarget(
                authentication(USER_ID, false), foreignTargetId
            )
        ).getStatusCode());
    }

    @Test
    void authorizedCustomerScopesAreIntersectedWithCurrentAssignmentsAndCatalog() {
        when(identityService.getCustomerAccess(USER_ID.toString()))
            .thenReturn(List.of("CUST-000124"));
        when(resolver.resolve(USER_ID)).thenReturn(new EffectivePermissionSet(USER_ID, 3L, List.of(
            new EffectivePermission("vehicles:read", "customer", "CUST-000124"),
            new EffectivePermission("vehicles:read", "customer", "CUST-000208"),
            new EffectivePermission("vehicles:read", "global", null),
            new EffectivePermission("customers:read", "customer", "CUST-000124")
        )));

        assertEquals(
            java.util.Set.of("CUST-000124"),
            authorizationService.authorizedCustomerIds(
                authentication(USER_ID, false), "vehicles:read"
            )
        );
    }

    @Test
    void customerAssignmentAloneDoesNotProvideActionPermission() {
        when(identityService.hasCustomerAssignment(USER_ID, "CUSTOMER-1")).thenReturn(true);
        when(resolver.hasPermission(USER_ID, "customers:read", "customer", "CUSTOMER-1")).thenReturn(false);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerPermission(
                authentication(USER_ID, false),
                "customers:read",
                "CUSTOMER-1"
            )
        ).getStatusCode());
    }

    @Test
    void managedTargetRequiresActiveSameOrganizationDescendantAndSeparatePermission() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId,
            ORGANIZATION_ID,
            "Target",
            null,
            "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        when(resolver.hasPermission(USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(true);

        DbAppUser target = authorizationService.requireManagedTargetPermission(
            authentication(USER_ID, false),
            "customer-access:read",
            targetId
        );

        assertEquals(targetId, target.id());
    }

    @Test
    void customerAccessReadAllowsSelfAndDescendantsButRejectsUnrelatedUpwardAndCrossOrganizationTargets() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Target", null, "ACTIVE"
        ));
        when(identityService.requireUserById(OTHER_ORGANIZATION_ID.toString())).thenReturn(new DbAppUser(
            OTHER_ORGANIZATION_ID, OTHER_ORGANIZATION_ID, "Other organization user", null, "ACTIVE"
        ));
        when(resolver.hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(hierarchyService.relationship(USER_ID, USER_ID)).thenReturn(ManagementRelationship.SELF);

        assertEquals(USER_ID, authorizationService.requireCustomerAccessReadTarget(
            authentication(USER_ID, false), USER_ID
        ).id());
        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(ManagementRelationship.DIRECT_REPORT);
        assertEquals(targetId, authorizationService.requireCustomerAccessReadTarget(
            authentication(USER_ID, false), targetId
        ).id());
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        assertEquals(targetId, authorizationService.requireCustomerAccessReadTarget(
            authentication(USER_ID, false), targetId
        ).id());

        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(ManagementRelationship.UNRELATED);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAccessReadTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAccessReadTarget(authentication(USER_ID, false), OTHER_ORGANIZATION_ID)
        ).getStatusCode());
    }

    @Test
    void customerAccessReadWithoutEffectivePermissionIsDeniedBeforeTargetLookup() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAccessReadTarget(authentication(USER_ID, true), targetId)
        ).getStatusCode());
        verify(identityService, never()).requireUserById(targetId.toString());
    }

    @Test
    void customerAssignmentWriteRequiresItsOwnPermissionAndRejectsRoleOrReadPermission() {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAssignmentWriteTarget(
                authentication(USER_ID, true),
                UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2")
            )
        ).getStatusCode());

        verify(resolver).hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        );
        verify(resolver, never()).hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        );
        verify(identityService, never()).requireUserById("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    }

    @Test
    void customerAssignmentWriteAllowsOnlyDirectOrTransitiveDescendants() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(resolver.hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Target", null, "ACTIVE"
        ));

        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(ManagementRelationship.DIRECT_REPORT);
        assertEquals(targetId, authorizationService.requireCustomerAssignmentWriteTarget(
            authentication(USER_ID, true), targetId
        ).id());
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        assertEquals(targetId, authorizationService.requireCustomerAssignmentWriteTarget(
            authentication(USER_ID, false), targetId
        ).id());

        for (ManagementRelationship relationship : List.of(
            ManagementRelationship.UNRELATED,
            ManagementRelationship.CROSS_ORGANIZATION,
            ManagementRelationship.MISSING_HIERARCHY,
            ManagementRelationship.INVALID_HIERARCHY,
            ManagementRelationship.SELF
        )) {
            when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(relationship);
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
                authorizationService.requireCustomerAssignmentWriteTarget(
                    authentication(USER_ID, false), targetId
                )
            ).getStatusCode());
        }

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAssignmentWriteTarget(
                authentication(USER_ID, false), USER_ID
            )
        ).getStatusCode());
    }

    @Test
    void customerAssignmentWriteRejectsInactiveAndCrossOrganizationTargets() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(resolver.hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN, "User profile is inactive.")
        );

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAssignmentWriteTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());

        org.mockito.Mockito.doReturn(new DbAppUser(
            targetId, OTHER_ORGANIZATION_ID, "Other organization user", null, "ACTIVE"
        )).when(identityService).requireUserById(targetId.toString());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireCustomerAssignmentWriteTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());
    }

    @Test
    void userRoleUpdateRequiresItsDedicatedPermissionNotRoleReadOrCustomerPermissions() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireUserRoleUpdateTarget(authentication(USER_ID, true), targetId)
        ).getStatusCode());

        verify(resolver).hasPermission(
            USER_ID, "users:role:update", "organization", ORGANIZATION_ID.toString()
        );
        verify(resolver, never()).hasPermission(
            USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()
        );
        verify(resolver, never()).hasPermission(
            USER_ID, "customer-access:update", "organization", ORGANIZATION_ID.toString()
        );
        verify(identityService, never()).requireUserById(targetId.toString());
    }

    @Test
    void userRoleUpdateRequiresActiveSameOrganizationDescendantAndRejectsSelf() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(resolver.hasPermission(
            USER_ID, "users:role:update", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Target", null, "ACTIVE"
        ));

        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(ManagementRelationship.DIRECT_REPORT);
        assertEquals(targetId, authorizationService.requireUserRoleUpdateTarget(
            authentication(USER_ID, true), targetId
        ).id());
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        assertEquals(targetId, authorizationService.requireUserRoleUpdateTarget(
            authentication(USER_ID, false), targetId
        ).id());

        for (ManagementRelationship relationship : List.of(
            ManagementRelationship.SELF,
            ManagementRelationship.UNRELATED,
            ManagementRelationship.CROSS_ORGANIZATION,
            ManagementRelationship.MISSING_HIERARCHY,
            ManagementRelationship.INVALID_HIERARCHY
        )) {
            when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(relationship);
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
                authorizationService.requireUserRoleUpdateTarget(authentication(USER_ID, false), targetId)
            ).getStatusCode());
        }

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireUserRoleUpdateTarget(authentication(USER_ID, false), USER_ID)
        ).getStatusCode());
    }

    @Test
    void userRoleUpdateRejectsInactiveAndCrossOrganizationTarget() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(resolver.hasPermission(
            USER_ID, "users:role:update", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN, "User profile is inactive.")
        );

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireUserRoleUpdateTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());

        org.mockito.Mockito.doReturn(new DbAppUser(
            targetId, OTHER_ORGANIZATION_ID, "Other organization user", null, "ACTIVE"
        )).when(identityService).requireUserById(targetId.toString());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireUserRoleUpdateTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());
    }

    @Test
    void visibilityCanEnforceDirectOrTransitiveRelationshipBoundaries() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId,
            ORGANIZATION_ID,
            "Target",
            null,
            "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireDirectReportTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());
        assertEquals(targetId, authorizationService.requireVisibleTarget(
            authentication(USER_ID, false), targetId, true
        ).id());
    }

    @Test
    void globalPermissionCannotAuthorizeManagedUserResources() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId,
            ORGANIZATION_ID,
            "Target",
            null,
            "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.DIRECT_REPORT);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireManagedTargetPermission(
                authentication(USER_ID, false),
                "dashboard:view",
                targetId
            )
        ).getStatusCode());
        org.mockito.Mockito.verifyNoInteractions(resolver);
    }

    @Test
    void usersReadCannotAuthorizeManagedUserMutationAndCrossOrganizationTargetIsDenied() {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId,
            OTHER_ORGANIZATION_ID,
            "Target",
            null,
            "ACTIVE"
        ));

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireManagedTargetPermission(
                authentication(USER_ID, false),
                "users:read",
                targetId
            )
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.requireSameOrganizationTarget(authentication(USER_ID, false), targetId)
        ).getStatusCode());
    }

    @Test
    void missingAndAnonymousAuthenticationAreUnauthorized() {
        ResponseStatusException missing = assertThrows(ResponseStatusException.class, () ->
            authorizationService.hasPermission(null, "users:read", "organization", ORGANIZATION_ID.toString())
        );
        assertEquals(HttpStatus.UNAUTHORIZED, missing.getStatusCode());

        var anonymous = new AnonymousAuthenticationToken(
            "test",
            "anonymousUser",
            List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class, () ->
            authorizationService.hasPermission(anonymous, "users:read", "organization", ORGANIZATION_ID.toString())
        ).getStatusCode());
    }

    @Test
    void malformedAndUnknownPrincipalsAreUnauthorized() {
        var malformed = UsernamePasswordAuthenticationToken.authenticated("not-a-uuid", null, List.of());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class, () ->
            authorizationService.hasPermission(malformed, "users:read", "organization", ORGANIZATION_ID.toString())
        ).getStatusCode());

        UUID unknownUserId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityService.requireUserById(unknownUserId.toString())).thenThrow(
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown user profile.")
        );
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class, () ->
            authorizationService.hasPermission(authentication(unknownUserId, false), "users:read", "organization", ORGANIZATION_ID.toString())
        ).getStatusCode());
    }

    @Test
    void inactivePrincipalIsForbidden() {
        when(identityService.requireUserById(USER_ID.toString())).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN, "User profile is inactive.")
        );

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class, () ->
            authorizationService.hasPermission(authentication(USER_ID, false), "users:read", "organization", ORGANIZATION_ID.toString())
        ).getStatusCode());
    }

    @Test
    void resolverFailurePropagatesForServiceUnavailableHandling() {
        when(resolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThrows(DataAccessResourceFailureException.class, () ->
            authorizationService.requirePermission(
                authentication(USER_ID, false),
                "users:read",
                "organization",
                ORGANIZATION_ID.toString()
            )
        );
    }

    @Test
    void developmentPrincipalIsRejectedOutsideExplicitDevelopmentAuthProfile() {
        MockEnvironment productionEnvironment = new MockEnvironment();
        productionEnvironment.setActiveProfiles("postgres", "production", "development-auth");
        AuthenticatedMarketplaceUserService productionUserService =
            new AuthenticatedMarketplaceUserService(identityService, productionEnvironment);
        PermissionAuthorizationService productionAuthorization =
            new PermissionAuthorizationService(productionUserService, resolver, identityService, hierarchyService);

        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class, () ->
            productionAuthorization.hasPermission(
                authentication(USER_ID, false),
                "users:read",
                "organization",
                ORGANIZATION_ID.toString()
            )
        ).getStatusCode());
        verify(identityService, never()).requireUserById(USER_ID.toString());
    }

    private UsernamePasswordAuthenticationToken authentication(UUID userId, boolean administrator) {
        List<SimpleGrantedAuthority> authorities = administrator
            ? List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
            : List.of();
        return UsernamePasswordAuthenticationToken.authenticated(
            MarketplaceUserPrincipal.development(userId),
            null,
            authorities
        );
    }
}
