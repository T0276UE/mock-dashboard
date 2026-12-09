package com.mockdashboard.backend.hierarchy.service;

import com.mockdashboard.backend.access.AccessUser;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.repository.LegacyManagementHierarchyRepository;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class UserHierarchyService {

    private final IdentityService identityService;
    private final LegacyManagementHierarchyRepository legacyHierarchyRepository;

    @Autowired
    public UserHierarchyService(
            ObjectProvider<IdentityService> identityServiceProvider,
            ObjectProvider<LegacyManagementHierarchyRepository> legacyHierarchyRepositoryProvider) {
        this(identityServiceProvider.getIfAvailable(), legacyHierarchyRepositoryProvider.getIfAvailable());
    }

    UserHierarchyService(
        IdentityService identityService,
        LegacyManagementHierarchyRepository legacyHierarchyRepository
    ) {
        this.identityService = identityService;
        this.legacyHierarchyRepository = legacyHierarchyRepository;
    }

    public boolean managesUser(String managerUserId, String userId) {
        if (managerUserId == null || userId == null || managerUserId.equals(userId)) {
            return false;
        }

        if (identityService != null) {
            return managesUserInActiveTree(managerUserId, userId);
        }
        if (legacyHierarchyRepository != null) {
            return legacyHierarchyRepository.isInManagerHierarchy(managerUserId, userId);
        }
        throw new IllegalStateException("No management hierarchy implementation is available.");
    }

    public ManagementRelationship relationship(UUID managerUserId, UUID subjectUserId) {
        if (managerUserId == null || subjectUserId == null) {
            return ManagementRelationship.UNRELATED;
        }
        if (identityService == null) {
            throw new IllegalStateException("PostgreSQL management-tree data is unavailable.");
        }

        DbAppUser manager = identityService.requireUserById(managerUserId.toString());
        DbAppUser subject = identityService.requireUserById(subjectUserId.toString());
        if (!manager.organizationId().equals(subject.organizationId())) {
            return ManagementRelationship.CROSS_ORGANIZATION;
        }
        if (managerUserId.equals(subjectUserId)) {
            return ManagementRelationship.SELF;
        }

        Optional<Map<UUID, UUID>> currentTree;
        try {
            currentTree = identityService.findCurrentManagerByUser(manager.organizationId());
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 422) {
                return ManagementRelationship.INVALID_HIERARCHY;
            }
            throw exception;
        }
        if (currentTree.isEmpty()) {
            return ManagementRelationship.MISSING_HIERARCHY;
        }

        Map<UUID, UUID> managerByUser = currentTree.get();
        if (!managerByUser.containsKey(managerUserId) || !managerByUser.containsKey(subjectUserId)) {
            return ManagementRelationship.INVALID_HIERARCHY;
        }
        Set<UUID> visited = new HashSet<>();
        visited.add(subjectUserId);
        UUID current = managerByUser.get(subjectUserId);
        int depth = 0;
        int managerDepth = -1;
        List<UUID> ancestry = new java.util.ArrayList<>();
        ancestry.add(subjectUserId);
        while (current != null) {
            depth++;
            if (!visited.add(current)) {
                return ManagementRelationship.INVALID_HIERARCHY;
            }
            if (!managerByUser.containsKey(current)) {
                return ManagementRelationship.INVALID_HIERARCHY;
            }
            ancestry.add(current);
            if (current.equals(managerUserId)) {
                managerDepth = depth;
            }
            current = managerByUser.get(current);
        }

        Map<UUID, String> userStatuses = identityService.findUserStatuses(manager.organizationId());
        if (ancestry.stream().anyMatch(id -> !"ACTIVE".equalsIgnoreCase(userStatuses.get(id)))) {
            return ManagementRelationship.INVALID_HIERARCHY;
        }
        if (managerDepth < 0) {
            return ManagementRelationship.UNRELATED;
        }
        return managerDepth == 1
            ? ManagementRelationship.DIRECT_REPORT
            : ManagementRelationship.TRANSITIVE_DESCENDANT;
    }

    public boolean directlyManagesUser(UUID managerUserId, UUID subjectUserId) {
        return relationship(managerUserId, subjectUserId) == ManagementRelationship.DIRECT_REPORT;
    }

    public boolean managesDescendant(UUID managerUserId, UUID subjectUserId) {
        ManagementRelationship relationship = relationship(managerUserId, subjectUserId);
        return relationship == ManagementRelationship.DIRECT_REPORT
            || relationship == ManagementRelationship.TRANSITIVE_DESCENDANT;
    }

    public VisibleUsers visibleUsers(UUID actorUserId, UUID organizationId) {
        if (actorUserId == null || organizationId == null || identityService == null) {
            throw new IllegalStateException("PostgreSQL management-tree data is unavailable.");
        }
        DbAppUser actor = identityService.requireUserById(actorUserId.toString());
        if (!organizationId.equals(actor.organizationId())) {
            throw new IllegalArgumentException("The actor does not belong to the requested organization.");
        }

        Map<UUID, String> statuses = identityService.findUserStatuses(organizationId);
        Set<UUID> visibleIds = new HashSet<>();
        visibleIds.add(actorUserId);

        Optional<Map<UUID, UUID>> currentTree;
        try {
            currentTree = identityService.findCurrentManagerByUser(organizationId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 422) {
                return new VisibleUsers(Set.copyOf(visibleIds), Map.of());
            }
            throw exception;
        }
        if (currentTree.isEmpty()) {
            return new VisibleUsers(Set.copyOf(visibleIds), Map.of());
        }

        Map<UUID, UUID> managerByUser = currentTree.get();
        if (!managerByUser.containsKey(actorUserId)) {
            return new VisibleUsers(Set.copyOf(visibleIds), Map.of());
        }
        if (!isValidAncestryToRoot(actorUserId, managerByUser, statuses)) {
            return new VisibleUsers(Set.copyOf(visibleIds), Map.of());
        }

        Map<UUID, Boolean> descendantVisibility = new HashMap<>();
        statuses.forEach((candidateId, status) -> {
            if ("ACTIVE".equalsIgnoreCase(status)
                && (candidateId.equals(actorUserId)
                    || isVisibleDescendant(
                        candidateId,
                        actorUserId,
                        managerByUser,
                        statuses,
                        descendantVisibility
                    ))) {
                visibleIds.add(candidateId);
            }
        });

        Map<UUID, UUID> visibleManagerByUser = new HashMap<>();
        for (UUID visibleId : visibleIds) {
            UUID managerId = managerByUser.get(visibleId);
            if (managerId != null && visibleIds.contains(managerId)) {
                visibleManagerByUser.put(visibleId, managerId);
            }
        }
        return new VisibleUsers(Set.copyOf(visibleIds), Map.copyOf(visibleManagerByUser));
    }

    private boolean isValidAncestryToRoot(
        UUID userId,
        Map<UUID, UUID> managerByUser,
        Map<UUID, String> statuses
    ) {
        Set<UUID> visited = new HashSet<>();
        UUID current = userId;
        while (current != null) {
            if (!visited.add(current)
                || !managerByUser.containsKey(current)
                || !"ACTIVE".equalsIgnoreCase(statuses.get(current))) {
                return false;
            }
            current = managerByUser.get(current);
        }
        return true;
    }

    private boolean isVisibleDescendant(
        UUID candidateId,
        UUID actorUserId,
        Map<UUID, UUID> managerByUser,
        Map<UUID, String> statuses,
        Map<UUID, Boolean> visibilityMemo
    ) {
        Set<UUID> visited = new HashSet<>();
        List<UUID> path = new java.util.ArrayList<>();
        UUID current = candidateId;
        boolean visible = false;
        while (!current.equals(actorUserId)) {
            Boolean memoized = visibilityMemo.get(current);
            if (memoized != null) {
                visible = memoized;
                break;
            }
            if (!visited.add(current)
                || !managerByUser.containsKey(current)
                || !"ACTIVE".equalsIgnoreCase(statuses.get(current))) {
                visible = false;
                break;
            }
            path.add(current);
            current = managerByUser.get(current);
            if (current == null) {
                visible = false;
                break;
            }
            if (current.equals(actorUserId)) {
                visible = true;
            }
        }
        for (UUID pathUserId : path) {
            visibilityMemo.put(pathUserId, visible);
        }
        return visible;
    }

    public record VisibleUsers(Set<UUID> userIds, Map<UUID, UUID> managerByUser) {
    }

    private boolean managesUserInActiveTree(String managerUserId, String userId) {
        Map<String, String> managerByUser = new HashMap<>();
        for (AccessUser user : identityService.listAccessUsers()) {
            managerByUser.put(user.userId(), user.managerUserId());
        }
        if (!managerByUser.containsKey(managerUserId) || !managerByUser.containsKey(userId)) {
            return false;
        }

        Set<String> visited = new HashSet<>();
        visited.add(userId);
        boolean managesTarget = false;
        String currentManagerId = managerByUser.get(userId);
        while (currentManagerId != null) {
            if (!visited.add(currentManagerId)) {
                return false;
            }
            if (managerUserId.equals(currentManagerId)) {
                managesTarget = true;
            }
            currentManagerId = managerByUser.get(currentManagerId);
        }
        return managesTarget;
    }

}
