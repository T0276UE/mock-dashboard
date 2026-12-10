package com.mockdashboard.backend.access;

import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.customers.access.CustomerAssignmentWriteService;
import com.mockdashboard.backend.customers.access.UpdateUserCustomersRequest;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.session.SessionMeResponse;
import com.mockdashboard.backend.users.model.UpdateUserRoleRequest;
import com.mockdashboard.backend.users.model.UpdateUserManagerRequest;
import com.mockdashboard.backend.users.service.UserManagerWriteService;
import com.mockdashboard.backend.users.service.UserRoleWriteService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile("postgres")
public class PostgresAccessController {

    private final IdentityService identityService;
    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final PermissionAuthorizationService permissionAuthorizationService;
    private final CustomerAssignmentWriteService customerAssignmentWriteService;
    private final UserRoleWriteService userRoleWriteService;
    private final UserManagerWriteService userManagerWriteService;

    public PostgresAccessController(
        IdentityService identityService,
        AuthenticatedMarketplaceUserService authenticatedUserService,
        PermissionAuthorizationService permissionAuthorizationService,
        CustomerAssignmentWriteService customerAssignmentWriteService,
        UserRoleWriteService userRoleWriteService,
        UserManagerWriteService userManagerWriteService
    ) {
        this.identityService = identityService;
        this.authenticatedUserService = authenticatedUserService;
        this.permissionAuthorizationService = permissionAuthorizationService;
        this.customerAssignmentWriteService = customerAssignmentWriteService;
        this.userRoleWriteService = userRoleWriteService;
        this.userManagerWriteService = userManagerWriteService;
    }

    @GetMapping("/api/v1/session/me")
    public SessionMeResponse getSessionMe(Authentication authentication) {
        return identityService.buildSession(authenticatedUserService.requireCurrentUser(authentication).userId());
    }

    @GetMapping("/api/v1/users")
    public List<AccessUser> getUsers(Authentication authentication) {
        var caller = permissionAuthorizationService.requireCurrentOrganizationPermission(
            authentication,
            "users:read"
        );
        var visibleUsers = permissionAuthorizationService.visibleUsers(caller);
        return identityService.listAccessUsers(
            caller.organizationId(),
            visibleUsers.userIds(),
            visibleUsers.managerByUser()
        );
    }

    @GetMapping("/api/v1/users/{userId}/customers")
    public List<String> getUserCustomers(@PathVariable UUID userId, Authentication authentication) {
        var target = permissionAuthorizationService.requireCustomerAccessReadTarget(authentication, userId);
        var actor = authenticatedUserService.requireCurrentUser(authentication);
        return identityService.intersectCustomerAssignments(actor.userId(), target.id());
    }

    @PutMapping("/api/v1/users/{userId}/customers")
    public List<String> replaceUserCustomers(
        @PathVariable String userId,
        @Valid @RequestBody UpdateUserCustomersRequest request,
        Authentication authentication
    ) {
        return customerAssignmentWriteService.replaceCustomerAssignments(userId, request.customerIds(), authentication);
    }

    @PutMapping("/api/v1/users/{userId}/role")
    public DevUserSummaryResponse updateUserRole(
        @PathVariable String userId,
        @Valid @RequestBody UpdateUserRoleRequest request,
        Authentication authentication
    ) {
        return userRoleWriteService.updateRole(
            userId,
            request.role(),
            authentication
        );
    }

    @PutMapping("/api/v1/users/{userId}/manager")
    public DevUserSummaryResponse updateUserManager(
        @PathVariable String userId,
        @RequestBody UpdateUserManagerRequest request,
        Authentication authentication
    ) {
        return userManagerWriteService.updateManager(
            userId,
            request.managerUserId(),
            authentication
        );
    }
}
