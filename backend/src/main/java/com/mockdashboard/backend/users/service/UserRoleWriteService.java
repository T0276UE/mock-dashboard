package com.mockdashboard.backend.users.service;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.users.policy.RoleTransitionPolicy;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.IdentityService;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@Profile("postgres")
public class UserRoleWriteService {

    private static final Profiles DEVELOPMENT_AUTH =
        Profiles.of("postgres & development-auth & !production");

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final PermissionAuthorizationService permissionAuthorizationService;
    private final PermissionGrantRepository permissionGrantRepository;
    private final IdentityRepository identityRepository;
    private final IdentityService identityService;
    private final RoleTransitionPolicy roleTransitionPolicy;
    private final Environment environment;

    public UserRoleWriteService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        PermissionAuthorizationService permissionAuthorizationService,
        PermissionGrantRepository permissionGrantRepository,
        IdentityRepository identityRepository,
        IdentityService identityService,
        RoleTransitionPolicy roleTransitionPolicy,
        Environment environment
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionAuthorizationService = permissionAuthorizationService;
        this.permissionGrantRepository = permissionGrantRepository;
        this.identityRepository = identityRepository;
        this.identityService = identityService;
        this.roleTransitionPolicy = roleTransitionPolicy;
        this.environment = environment;
    }

    @Transactional
    public DevUserSummaryResponse updateRole(
        String targetUserId,
        String requestedRole,
        Authentication authentication
    ) {
        if (!environment.acceptsProfiles(DEVELOPMENT_AUTH)) {
            throw forbidden();
        }

        var actor = authenticatedUserService.requireCurrentUser(authentication);
        UUID targetId = parseTargetUserId(targetUserId);
        identityRepository.lockUserRoleMutationRows(actor.userId(), targetId);
        identityRepository.lockManagementTreeHead(actor.organizationId());
        permissionGrantRepository.lockStateForAuthorization(actor.userId());
        permissionAuthorizationService.requireUserRoleUpdateTarget(authentication, targetId);

        var target = identityService.requireUserProfile(targetId);
        String allowedRole;
        try {
            allowedRole = roleTransitionPolicy.requireAllowedTransition(target.role(), requestedRole);
        } catch (RoleTransitionPolicy.RoleTransitionDeniedException exception) {
            throw forbidden();
        }

        if (!target.role().equals(allowedRole)) {
            identityRepository.updateUserRole(targetId, allowedRole);
        }
        return identityService.buildRoleUpdateSummary(targetId);
    }

    private UUID parseTargetUserId(String targetUserId) {
        try {
            return UUID.fromString(targetUserId);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId must be a UUID.");
        }
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(
            HttpStatus.FORBIDDEN,
            "The required permission, target scope, or role transition is not permitted."
        );
    }
}
