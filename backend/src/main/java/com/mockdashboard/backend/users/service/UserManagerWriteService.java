package com.mockdashboard.backend.users.service;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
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

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Profile("postgres")
public class UserManagerWriteService {

    private static final Profiles DEVELOPMENT_AUTH =
        Profiles.of("postgres & development-auth & !production");

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final PermissionAuthorizationService permissionAuthorizationService;
    private final PermissionGrantRepository permissionGrantRepository;
    private final IdentityRepository identityRepository;
    private final IdentityService identityService;
    private final UserHierarchyService userHierarchyService;
    private final Environment environment;

    public UserManagerWriteService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        PermissionAuthorizationService permissionAuthorizationService,
        PermissionGrantRepository permissionGrantRepository,
        IdentityRepository identityRepository,
        IdentityService identityService,
        UserHierarchyService userHierarchyService,
        Environment environment
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionAuthorizationService = permissionAuthorizationService;
        this.permissionGrantRepository = permissionGrantRepository;
        this.identityRepository = identityRepository;
        this.identityService = identityService;
        this.userHierarchyService = userHierarchyService;
        this.environment = environment;
    }

    @Transactional
    public DevUserSummaryResponse updateManager(
        String targetUserId,
        UUID managerUserId,
        Authentication authentication
    ) {
        if (!environment.acceptsProfiles(DEVELOPMENT_AUTH)) {
            throw forbidden();
        }

        var actor = authenticatedUserService.requireCurrentUser(authentication);
        UUID targetId = parseUserId(targetUserId);
        if (managerUserId == null || actor.userId().equals(targetId) || targetId.equals(managerUserId)) {
            throw forbidden();
        }

        identityRepository.lockHierarchyMutationUsers(List.of(actor.userId(), targetId, managerUserId));
        identityRepository.lockManagementTreeHeadForUpdate(actor.organizationId());
        permissionGrantRepository.lockStateForAuthorization(actor.userId());
        permissionAuthorizationService.requireUserManagerUpdateTarget(authentication, targetId);

        DbAppUser manager = requireActiveSameOrganizationManager(managerUserId, actor.organizationId());
        Map<UUID, UUID> currentTree = identityService.findCurrentManagerByUser(actor.organizationId())
            .orElseThrow(this::forbidden);
        Map<UUID, String> statuses = identityService.findUserStatuses(actor.organizationId());
        Set<UUID> activeUserIds = activeUserIds(statuses);
        requireValidHierarchy(currentTree, activeUserIds);

        ManagementRelationship currentTargetRelationship =
            userHierarchyService.relationship(actor.userId(), targetId);
        if (!isDescendant(currentTargetRelationship)) {
            throw forbidden();
        }

        Set<UUID> currentActorDescendants = descendantsOf(actor.userId(), currentTree);
        if (!actor.userId().equals(manager.id())
            && !currentActorDescendants.contains(manager.id())) {
            throw forbidden();
        }

        Map<UUID, UUID> proposedTree = new HashMap<>(currentTree);
        proposedTree.put(targetId, manager.id());
        requireValidHierarchy(proposedTree, activeUserIds);
        if (!currentActorDescendants.equals(descendantsOf(actor.userId(), proposedTree))) {
            throw forbidden();
        }

        if (manager.id().equals(currentTree.get(targetId))) {
            return identityService.buildRoleUpdateSummary(targetId);
        }
        return identityService.publishManagerChange(
            actor.organizationId(),
            targetId,
            manager.id(),
            actor.userId()
        );
    }

    private DbAppUser requireActiveSameOrganizationManager(UUID managerUserId, UUID organizationId) {
        DbAppUser manager;
        try {
            manager = identityService.requireUserById(managerUserId.toString());
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == HttpStatus.UNAUTHORIZED.value()
                || exception.getStatusCode().value() == HttpStatus.FORBIDDEN.value()) {
                throw forbidden();
            }
            throw exception;
        }
        if (!organizationId.equals(manager.organizationId())) {
            throw forbidden();
        }
        return manager;
    }

    private Set<UUID> activeUserIds(Map<UUID, String> statuses) {
        Set<UUID> activeIds = new HashSet<>();
        statuses.forEach((userId, status) -> {
            if ("ACTIVE".equalsIgnoreCase(status)) {
                activeIds.add(userId);
            }
        });
        return Set.copyOf(activeIds);
    }

    private void requireValidHierarchy(Map<UUID, UUID> managerByUser, Set<UUID> activeUserIds) {
        if (!managerByUser.keySet().equals(activeUserIds)
            || managerByUser.values().stream().filter(java.util.Objects::nonNull)
                .anyMatch(managerId -> !activeUserIds.contains(managerId))) {
            throw forbidden();
        }

        for (UUID userId : managerByUser.keySet()) {
            Set<UUID> visited = new HashSet<>();
            UUID current = userId;
            while (current != null) {
                if (!visited.add(current) || !managerByUser.containsKey(current)) {
                    throw forbidden();
                }
                current = managerByUser.get(current);
            }
        }
    }

    private Set<UUID> descendantsOf(UUID managerId, Map<UUID, UUID> managerByUser) {
        Set<UUID> descendants = new HashSet<>();
        for (UUID userId : managerByUser.keySet()) {
            if (userId.equals(managerId)) {
                continue;
            }
            Set<UUID> visited = new HashSet<>();
            UUID current = managerByUser.get(userId);
            while (current != null && visited.add(current)) {
                if (current.equals(managerId)) {
                    descendants.add(userId);
                    break;
                }
                current = managerByUser.get(current);
            }
        }
        return Set.copyOf(descendants);
    }

    private boolean isDescendant(ManagementRelationship relationship) {
        return relationship == ManagementRelationship.DIRECT_REPORT
            || relationship == ManagementRelationship.TRANSITIVE_DESCENDANT;
    }

    private UUID parseUserId(String userId) {
        try {
            return UUID.fromString(userId);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId must be a UUID.");
        }
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(
            HttpStatus.FORBIDDEN,
            "The required permission, target scope, or hierarchy change is not permitted."
        );
    }
}
