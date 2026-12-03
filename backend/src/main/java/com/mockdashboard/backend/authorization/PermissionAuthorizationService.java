package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@Profile("postgres")
public class PermissionAuthorizationService {

    private static final String GLOBAL_SCOPE = "global";
    private static final String SELF_SCOPE = "self";
    private static final String ORGANIZATION_SCOPE = "organization";
    private static final String CUSTOMER_SCOPE = "customer";

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final EffectivePermissionsResolver permissionsResolver;

    public PermissionAuthorizationService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        EffectivePermissionsResolver permissionsResolver
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionsResolver = permissionsResolver;
    }

    public boolean hasPermission(
        Authentication authentication,
        String permissionCode,
        String scopeType,
        String scopeId
    ) {
        AuthenticatedMarketplaceUser user = authenticatedUserService.requireCurrentUser(authentication);
        if (!isValidRequest(user, permissionCode, scopeType, scopeId)) {
            return false;
        }
        return permissionsResolver.hasPermission(user.userId(), permissionCode, scopeType, scopeId);
    }

    public AuthenticatedMarketplaceUser requirePermission(
        Authentication authentication,
        String permissionCode,
        String scopeType,
        String scopeId
    ) {
        AuthenticatedMarketplaceUser user = authenticatedUserService.requireCurrentUser(authentication);
        if (!isValidRequest(user, permissionCode, scopeType, scopeId)
            || !permissionsResolver.hasPermission(user.userId(), permissionCode, scopeType, scopeId)) {
            throw forbidden();
        }
        return user;
    }

    public AuthenticatedMarketplaceUser requireOrganizationPermission(
        Authentication authentication,
        String permissionCode,
        UUID organizationId
    ) {
        if (organizationId == null) {
            throw forbidden();
        }
        return requirePermission(authentication, permissionCode, ORGANIZATION_SCOPE, organizationId.toString());
    }

    public AuthenticatedMarketplaceUser requireCurrentOrganizationPermission(
        Authentication authentication,
        String permissionCode
    ) {
        AuthenticatedMarketplaceUser user = authenticatedUserService.requireCurrentUser(authentication);
        if (user.organizationId() == null) {
            throw forbidden();
        }
        return requirePermission(
            user,
            permissionCode,
            ORGANIZATION_SCOPE,
            user.organizationId().toString()
        );
    }

    private AuthenticatedMarketplaceUser requirePermission(
        AuthenticatedMarketplaceUser user,
        String permissionCode,
        String scopeType,
        String scopeId
    ) {
        if (!isValidRequest(user, permissionCode, scopeType, scopeId)
            || !permissionsResolver.hasPermission(user.userId(), permissionCode, scopeType, scopeId)) {
            throw forbidden();
        }
        return user;
    }

    private boolean isValidRequest(
        AuthenticatedMarketplaceUser user,
        String permissionCode,
        String scopeType,
        String scopeId
    ) {
        if (permissionCode == null || permissionCode.isBlank() || scopeType == null) {
            return false;
        }

        return switch (scopeType) {
            case GLOBAL_SCOPE -> scopeId == null;
            case SELF_SCOPE -> user.userId().toString().equals(scopeId);
            case ORGANIZATION_SCOPE -> isUuid(scopeId);
            case CUSTOMER_SCOPE -> scopeId != null && !scopeId.isBlank();
            default -> false;
        };
    }

    private boolean isUuid(String value) {
        if (value == null) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "The required permission is not granted.");
    }
}
