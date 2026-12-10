package com.mockdashboard.backend.authorization.enforcement;

import com.mockdashboard.backend.authorization.resolver.EffectivePermission;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

@Service
@Profile("postgres")
public class PermissionAuthorizationService {

    private static final Map<String, String> DEVELOPMENT_SCOPE_POLICIES = Map.ofEntries(
        Map.entry("users:read", "organization"),
        Map.entry("users:role:update", "organization"),
        Map.entry("users:manager:update", "organization"),
        Map.entry("customer-access:read", "organization"),
        Map.entry("customer-access:update", "organization"),
        Map.entry("customers:read", "customer"),
        Map.entry("vehicles:read", "customer"),
        Map.entry("vehicles:upload", "customer"),
        Map.entry("dashboard:view", "global"),
        Map.entry("profile:read", "self"),
        Map.entry("profile:update", "self"),
        Map.entry("products:read", "global")
    );

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final EffectivePermissionsResolver permissionsResolver;
    private final IdentityService identityService;
    private final UserHierarchyService userHierarchyService;

    public PermissionAuthorizationService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        EffectivePermissionsResolver permissionsResolver,
        IdentityService identityService,
        UserHierarchyService userHierarchyService
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionsResolver = permissionsResolver;
        this.identityService = identityService;
        this.userHierarchyService = userHierarchyService;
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
        AuthenticatedMarketplaceUser user = authenticatedUserService.requireCurrentUser(authentication);
        if (organizationId == null || !organizationId.equals(user.organizationId())) {
            throw forbidden();
        }
        return requirePermission(user, permissionCode, organizationId.toString());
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
            user.organizationId().toString()
        );
    }

    public UserHierarchyService.VisibleUsers visibleUsers(AuthenticatedMarketplaceUser actor) {
        if (actor == null || actor.organizationId() == null) {
            throw forbidden();
        }
        return userHierarchyService.visibleUsers(actor.userId(), actor.organizationId());
    }

    public AuthenticatedMarketplaceUser requireSelfPermission(
        Authentication authentication,
        String permissionCode,
        UUID targetUserId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        if (targetUserId == null || !actor.userId().equals(targetUserId)) {
            throw forbidden();
        }
        return requirePermission(actor, permissionCode, targetUserId.toString());
    }

    public DbAppUser requireSameOrganizationTarget(Authentication authentication, UUID targetUserId) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        if (targetUserId == null) {
            throw forbidden();
        }
        DbAppUser target = identityService.requireUserById(targetUserId.toString());
        if (!actor.organizationId().equals(target.organizationId())) {
            throw forbidden();
        }
        return target;
    }

    public DbAppUser requireManagedTarget(Authentication authentication, UUID targetUserId) {
        return requireVisibleTarget(authentication, targetUserId, true);
    }

    public DbAppUser requireDirectReportTarget(Authentication authentication, UUID targetUserId) {
        return requireVisibleTarget(authentication, targetUserId, false);
    }

    public DbAppUser requireVisibleTarget(
        Authentication authentication,
        UUID targetUserId,
        boolean includeTransitiveDescendants
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        DbAppUser target = requireSameOrganizationTarget(authentication, targetUserId);
        ManagementRelationship relationship = userHierarchyService.relationship(actor.userId(), target.id());
        if (relationship != ManagementRelationship.DIRECT_REPORT
            && (!includeTransitiveDescendants || relationship != ManagementRelationship.TRANSITIVE_DESCENDANT)) {
            throw forbidden();
        }
        return target;
    }

    public DbAppUser requireManagedTargetPermission(
        Authentication authentication,
        String permissionCode,
        UUID targetUserId
    ) {
        if ("users:read".equals(permissionCode)) {
            throw forbidden();
        }
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        DbAppUser target = requireManagedTarget(authentication, targetUserId);
        String scopeType = DEVELOPMENT_SCOPE_POLICIES.get(permissionCode);
        if (!"organization".equals(scopeType)) {
            throw forbidden();
        }
        requirePermission(actor, permissionCode, scopeType, actor.organizationId().toString());
        return target;
    }

    public DbAppUser requireCustomerAccessReadTarget(
        Authentication authentication,
        UUID targetUserId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        requirePermission(
            actor,
            "customer-access:read",
            "organization",
            actor.organizationId().toString()
        );
        if (targetUserId == null) {
            throw forbidden();
        }

        DbAppUser target = identityService.requireUserById(targetUserId.toString());
        if (!actor.organizationId().equals(target.organizationId())) {
            throw forbidden();
        }
        ManagementRelationship relationship = userHierarchyService.relationship(actor.userId(), targetUserId);
        if (relationship != ManagementRelationship.SELF
            && relationship != ManagementRelationship.DIRECT_REPORT
            && relationship != ManagementRelationship.TRANSITIVE_DESCENDANT) {
            throw forbidden();
        }
        return target;
    }

    public DbAppUser requireCustomerAssignmentWriteTarget(
        Authentication authentication,
        UUID targetUserId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        requirePermission(
            actor,
            "customer-access:update",
            "organization",
            actor.organizationId().toString()
        );
        if (targetUserId == null || actor.userId().equals(targetUserId)) {
            throw forbidden();
        }

        DbAppUser target;
        try {
            target = requireSameOrganizationTarget(authentication, targetUserId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()) {
                throw forbidden();
            }
            throw exception;
        }
        ManagementRelationship relationship = userHierarchyService.relationship(actor.userId(), targetUserId);
        if (relationship != ManagementRelationship.DIRECT_REPORT
            && relationship != ManagementRelationship.TRANSITIVE_DESCENDANT) {
            throw forbidden();
        }
        return target;
    }

    public DbAppUser requireUserRoleUpdateTarget(
        Authentication authentication,
        UUID targetUserId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        requirePermission(
            actor,
            "users:role:update",
            "organization",
            actor.organizationId().toString()
        );
        if (targetUserId == null || actor.userId().equals(targetUserId)) {
            throw forbidden();
        }

        DbAppUser target;
        try {
            target = requireSameOrganizationTarget(authentication, targetUserId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()
                || exception.getStatusCode().value() == HttpStatus.FORBIDDEN.value()) {
                throw forbidden();
            }
            throw exception;
        }
        ManagementRelationship relationship = userHierarchyService.relationship(actor.userId(), targetUserId);
        if (relationship != ManagementRelationship.DIRECT_REPORT
            && relationship != ManagementRelationship.TRANSITIVE_DESCENDANT) {
            throw forbidden();
        }
        return target;
    }

    public DbAppUser requireUserManagerUpdateTarget(
        Authentication authentication,
        UUID targetUserId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        requirePermission(
            actor,
            "users:manager:update",
            "organization",
            actor.organizationId().toString()
        );
        if (targetUserId == null || actor.userId().equals(targetUserId)) {
            throw forbidden();
        }

        DbAppUser target;
        try {
            target = requireSameOrganizationTarget(authentication, targetUserId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()) {
                throw forbidden();
            }
            throw exception;
        }
        ManagementRelationship relationship = userHierarchyService.relationship(actor.userId(), targetUserId);
        if (relationship != ManagementRelationship.DIRECT_REPORT
            && relationship != ManagementRelationship.TRANSITIVE_DESCENDANT) {
            throw forbidden();
        }
        return target;
    }

    public Set<String> authorizedCustomerIds(
        Authentication authentication,
        String permissionCode
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        if (!"customer".equals(DEVELOPMENT_SCOPE_POLICIES.get(permissionCode))) {
            throw forbidden();
        }
        Set<String> assignedCustomerIds = identityService.getCustomerAccess(actor.userId().toString()).stream()
            .filter(customerId -> customerId != null && !customerId.isBlank())
            .map(customerId -> customerId.trim().toUpperCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return permissionsResolver.resolve(actor.userId()).permissions().stream()
            .filter(permission -> permissionCode.equals(permission.permissionCode()))
            .filter(permission -> "customer".equals(permission.scopeType()))
            .map(EffectivePermission::scopeId)
            .filter(scopeId -> scopeId != null && !scopeId.isBlank())
            .map(scopeId -> scopeId.trim().toUpperCase(Locale.ROOT))
            .filter(assignedCustomerIds::contains)
            .filter(CustomerCatalog::containsCustomerId)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public AuthenticatedMarketplaceUser requireCustomerPermission(
        Authentication authentication,
        String permissionCode,
        String customerId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        if (!"customer".equals(DEVELOPMENT_SCOPE_POLICIES.get(permissionCode))
            || customerId == null
            || customerId.isBlank()
            || !identityService.hasCustomerAssignment(actor.userId(), customerId)) {
            throw forbidden();
        }
        return requirePermission(actor, permissionCode, customerId.trim());
    }

    public boolean hasCustomerPermission(
        Authentication authentication,
        String permissionCode,
        String customerId
    ) {
        AuthenticatedMarketplaceUser actor = authenticatedUserService.requireCurrentUser(authentication);
        if (!"customer".equals(DEVELOPMENT_SCOPE_POLICIES.get(permissionCode))
            || customerId == null
            || customerId.isBlank()
            || !identityService.hasCustomerAssignment(actor.userId(), customerId)) {
            return false;
        }
        return hasPermission(actor, permissionCode, customerId.trim());
    }

    private AuthenticatedMarketplaceUser requirePermission(
        AuthenticatedMarketplaceUser user,
        String permissionCode,
        String scopeId
    ) {
        String scopeType = DEVELOPMENT_SCOPE_POLICIES.get(permissionCode);
        return requirePermission(user, permissionCode, scopeType, scopeId);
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

    private boolean hasPermission(
        AuthenticatedMarketplaceUser user,
        String permissionCode,
        String scopeId
    ) {
        String scopeType = DEVELOPMENT_SCOPE_POLICIES.get(permissionCode);
        return isValidRequest(user, permissionCode, scopeType, scopeId)
            && permissionsResolver.hasPermission(user.userId(), permissionCode, scopeType, scopeId);
    }

    private boolean isValidRequest(
        AuthenticatedMarketplaceUser user,
        String permissionCode,
        String scopeType,
        String scopeId
    ) {
        if (permissionCode == null || permissionCode.isBlank() || scopeType == null
            || !scopeType.equals(DEVELOPMENT_SCOPE_POLICIES.get(permissionCode))) {
            return false;
        }

        return switch (scopeType) {
            case "global" -> scopeId == null;
            case "self" -> user.userId().toString().equals(scopeId);
            case "organization" -> isUuid(scopeId)
                && user.organizationId().toString().equals(scopeId);
            case "customer" -> scopeId != null && !scopeId.isBlank();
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
