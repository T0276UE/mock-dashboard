package com.mockdashboard.backend.users.service;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.users.policy.RoleTransitionPolicy;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.DbUserProfile;
import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserRoleWriteServiceTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID TARGET_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private AuthenticatedMarketplaceUserService authenticatedUserService;
    private PermissionAuthorizationService authorizationService;
    private PermissionGrantRepository permissionGrantRepository;
    private IdentityRepository identityRepository;
    private IdentityService identityService;
    private UserRoleWriteService service;
    private UsernamePasswordAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        authenticatedUserService = mock(AuthenticatedMarketplaceUserService.class);
        authorizationService = mock(PermissionAuthorizationService.class);
        permissionGrantRepository = mock(PermissionGrantRepository.class);
        identityRepository = mock(IdentityRepository.class);
        identityService = mock(IdentityService.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        service = new UserRoleWriteService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            identityService,
            new RoleTransitionPolicy(),
            environment
        );
        authentication = UsernamePasswordAuthenticationToken.authenticated(
            MarketplaceUserPrincipal.development(ACTOR_ID),
            null,
            List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        when(authenticatedUserService.requireCurrentUser(authentication)).thenReturn(
            new AuthenticatedMarketplaceUser(new DbAppUser(
                ACTOR_ID, ORGANIZATION_ID, "Actor", null, "ACTIVE"
            ))
        );
        when(identityService.requireUserProfile(TARGET_ID)).thenReturn(profile("admin"));
        when(identityService.buildRoleUpdateSummary(TARGET_ID)).thenReturn(new DevUserSummaryResponse(
            TARGET_ID, ORGANIZATION_ID, "Target", null, "active", "user",
            List.of("dashboard:view", "customers:view"), ACTOR_ID.toString(), List.of()
        ));
    }

    @Test
    void authorizedAdministratorDemotionUsesPrincipalAndEffectiveAuthorization() {
        service.updateRole(TARGET_ID.toString(), "user", authentication);

        verify(authorizationService).requireUserRoleUpdateTarget(authentication, TARGET_ID);
        verify(identityRepository).updateUserRole(TARGET_ID, "user");
        verify(identityRepository).lockUserRoleMutationRows(ACTOR_ID, TARGET_ID);
        verify(identityRepository).lockManagementTreeHead(ORGANIZATION_ID);
        verify(permissionGrantRepository).lockStateForAuthorization(ACTOR_ID);
        verify(identityRepository, never()).updateUserRole(ACTOR_ID, "user");
    }

    @Test
    void promotionIsDeniedAndRoleStateRemainsUnchangedEvenForStaleAdministratorAuthority() {
        when(identityService.requireUserProfile(TARGET_ID)).thenReturn(profile("user"));

        assertForbidden(() -> service.updateRole(TARGET_ID.toString(), "admin", authentication));

        verify(authorizationService).requireUserRoleUpdateTarget(authentication, TARGET_ID);
        verify(identityRepository, never()).updateUserRole(any(), any());
        verify(identityService, never()).buildRoleUpdateSummary(TARGET_ID);
    }

    @Test
    void noOpDoesNotRewriteRole() {
        when(identityService.requireUserProfile(TARGET_ID)).thenReturn(profile("user"));

        service.updateRole(TARGET_ID.toString(), "user", authentication);

        verify(identityRepository, never()).updateUserRole(any(), any());
        verify(identityService).buildRoleUpdateSummary(TARGET_ID);
    }

    @Test
    void unsupportedPersistedRoleIsDeniedWithoutWrite() {
        when(identityService.requireUserProfile(TARGET_ID)).thenReturn(profile("sysadmin"));

        assertForbidden(() -> service.updateRole(TARGET_ID.toString(), "user", authentication));

        verify(identityRepository, never()).updateUserRole(any(), any());
    }

    @Test
    void invalidTargetIdIsBadRequestBeforeAnyMutation() {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
            service.updateRole("not-a-uuid", "user", authentication)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verify(identityRepository, never()).updateUserRole(any(), any());
    }

    @Test
    void roleMutationIsUnavailableOutsideDevelopmentAuth() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("postgres", "production", "development-auth");
        UserRoleWriteService productionService = new UserRoleWriteService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            identityService,
            new RoleTransitionPolicy(),
            production
        );

        assertForbidden(() -> productionService.updateRole(TARGET_ID.toString(), "user", authentication));
        verify(identityRepository, never()).updateUserRole(any(), any());
    }

    private DbUserProfile profile(String role) {
        return new DbUserProfile(
            TARGET_ID, ORGANIZATION_ID, "Target", null, "ACTIVE",
            role, "[]", null, "active"
        );
    }

    private void assertForbidden(Runnable operation) {
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(ResponseStatusException.class, operation::run).getStatusCode()
        );
    }
}
