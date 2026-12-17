package com.mockdashboard.backend.identity;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("postgres")
public class ManagementTreeController {

    private final IdentityService identityService;
    private final PermissionAuthorizationService permissionAuthorizationService;

    public ManagementTreeController(
        IdentityService identityService,
        PermissionAuthorizationService permissionAuthorizationService
    ) {
        this.identityService = identityService;
        this.permissionAuthorizationService = permissionAuthorizationService;
    }

    @GetMapping("/api/v1/management-tree")
    public ManagementTreeViewResponse getManagementTree(
        @RequestParam(required = false) Integer depth,
        Authentication authentication
    ) {
        AuthenticatedMarketplaceUser viewer = permissionAuthorizationService.requireCurrentOrganizationPermission(
            authentication,
            "users:read"
        );
        return identityService.buildManagementTree(viewer.userId(), depth);
    }
}
