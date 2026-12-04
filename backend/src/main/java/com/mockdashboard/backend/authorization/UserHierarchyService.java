package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.access.AccessUser;
import com.mockdashboard.backend.authorization.repository.UserRepository;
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
    private final UserRepository userRepository;

    @Autowired
    public UserHierarchyService(
            ObjectProvider<IdentityService> identityServiceProvider,
            ObjectProvider<UserRepository> userRepositoryProvider) {
        this(identityServiceProvider.getIfAvailable(), userRepositoryProvider.getIfAvailable());
    }

    UserHierarchyService(IdentityService identityService, UserRepository userRepository) {
        this.identityService = identityService;
        this.userRepository = userRepository;
    }

    public boolean managesUser(String managerUserId, String userId) {
        if (managerUserId == null || userId == null || managerUserId.equals(userId)) {
            return false;
        }

        if (identityService != null) {
            return managesUserInActiveTree(managerUserId, userId);
        }
        if (userRepository != null) {
            return userRepository.isInManagerHierarchy(managerUserId, userId);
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
