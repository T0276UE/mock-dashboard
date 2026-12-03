package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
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
    private PermissionAuthorizationService authorizationService;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        resolver = mock(EffectivePermissionsResolver.class);

        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        AuthenticatedMarketplaceUserService authenticatedUserService =
            new AuthenticatedMarketplaceUserService(identityService, environment);
        authorizationService = new PermissionAuthorizationService(authenticatedUserService, resolver);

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
        verify(resolver).hasPermission(USER_ID, "users:read", "organization", OTHER_ORGANIZATION_ID.toString());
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
            new PermissionAuthorizationService(productionUserService, resolver);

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
