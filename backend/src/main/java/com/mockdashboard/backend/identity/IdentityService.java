package com.mockdashboard.backend.identity;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.mockdashboard.backend.access.AccessUser;
import com.mockdashboard.backend.hierarchy.model.ManagementTreeHead;
import com.mockdashboard.backend.hierarchy.model.ManagementTreeSnapshot;
import com.mockdashboard.backend.identity.session.MeContextResponse;
import com.mockdashboard.backend.identity.session.SessionMeResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Profile("postgres")
public class IdentityService {

    private static final int MAX_MANAGEMENT_TREE_DEPTH = 20;

    private final IdentityRepository identityRepository;
    private final ObjectMapper objectMapper;

    public IdentityService(IdentityRepository identityRepository, ObjectMapper objectMapper) {
        this.identityRepository = identityRepository;
        this.objectMapper = objectMapper;
    }

    public List<DevUserSummaryResponse> listSelectableUsers() {
        List<DbUserProfile> profiles = identityRepository.findActiveUserProfiles();
        Map<UUID, Map<UUID, UUID>> managersByOrganization = new HashMap<>();

        return profiles.stream()
            .map(profile -> {
                Map<UUID, UUID> managerByUser = managersByOrganization.computeIfAbsent(
                    profile.organizationId(),
                    this::loadManagerByUser
                );
                return toUserSummary(profile, managerByUser.get(profile.id()));
            })
            .toList();
    }

    public List<AccessUser> listAccessUsers() {
        return listSelectableUsers().stream()
            .map(IdentityService::toAccessUser)
            .toList();
    }

    public List<AccessUser> listAccessUsers(UUID organizationId) {
        if (organizationId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "An organization scope is required.");
        }

        Map<UUID, UUID> managerByUser = loadManagerByUser(organizationId);
        return identityRepository.findActiveUserProfiles(organizationId).stream()
            .map(profile -> toUserSummary(profile, managerByUser.get(profile.id())))
            .map(IdentityService::toAccessUser)
            .toList();
    }

    public List<AccessUser> listAccessUsers(
        UUID organizationId,
        Set<UUID> visibleUserIds,
        Map<UUID, UUID> visibleManagerByUser
    ) {
        if (organizationId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "An organization scope is required.");
        }
        if (visibleUserIds == null || visibleUserIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> managerByUser = visibleManagerByUser == null ? Map.of() : visibleManagerByUser;
        return identityRepository.findActiveUserProfiles(organizationId, visibleUserIds).stream()
            .map(profile -> toUserSummary(profile, managerByUser.get(profile.id())))
            .map(IdentityService::toAccessUser)
            .toList();
    }

    private static AccessUser toAccessUser(DevUserSummaryResponse user) {
        return new AccessUser(
            user.userId().toString(),
            user.displayName(),
            user.email(),
            user.managerUserId(),
            user.role(),
            user.permissions(),
            user.status()
        );
    }

    public DbAppUser requireUserById(String userId) {
        UUID parsedUserId = parseUserId(userId);

        DbAppUser user = identityRepository.findUserById(parsedUserId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown user profile."));

        if (!"ACTIVE".equalsIgnoreCase(user.status())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "User profile is inactive.");
        }

        return user;
    }

    public MeContextResponse buildUserContext(UUID userId) {
        DbAppUser user = identityRepository.findUserById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Authenticated user was not found."));

        DbUserProfile profile = requireUserProfile(userId);
        String role = normalizeRole(profile.role());
        List<String> permissions = permissionsForRole(role);
        List<String> customerIds = identityRepository.findCustomerIdsForUser(userId);

        ManagementTreeHead head = identityRepository.findTreeHeadByOrganizationId(user.organizationId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No management tree configured for organization."));

        ManagementTreeSnapshot snapshot = identityRepository.findTreeSnapshot(head.treeId(), head.currentVersion())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Management tree snapshot not found."));

        Map<UUID, UUID> managerByUser = parseManagerByUser(snapshot.structureJson());

        UUID managerUserId = managerByUser.get(userId);
        List<UUID> directReports = managerByUser.entrySet().stream()
            .filter(entry -> userId.equals(entry.getValue()))
            .map(Map.Entry::getKey)
            .sorted()
            .toList();

        List<UUID> peers = managerByUser.entrySet().stream()
            .filter(entry -> managerUserId != null && managerUserId.equals(entry.getValue()))
            .map(Map.Entry::getKey)
            .filter(id -> !id.equals(userId))
            .sorted()
            .toList();

        List<UUID> pathToRoot = buildPathToRoot(userId, managerByUser);

        return new MeContextResponse(
            user.id(),
            user.organizationId(),
            role,
            effectiveRolesForRole(role),
            permissions,
            customerIds,
            head.treeId(),
            head.currentVersion(),
            managerUserId,
            directReports,
            peers,
            pathToRoot
        );
    }

    public SessionMeResponse buildSession(UUID userId) {
        DbUserProfile profile = requireUserProfile(userId);
        String role = normalizeRole(profile.role());
        return new SessionMeResponse(
            profile.id().toString(),
            profile.displayName(),
            role,
            normalizeStatus(profile.profileStatus(), profile.appStatus()),
            effectiveRolesForRole(role),
            permissionsForRole(role),
            identityRepository.findCustomerIdsForUser(userId)
        );
    }

    public ManagementTreeViewResponse buildManagementTree(UUID viewerUserId, Integer requestedDepth) {
        DbAppUser viewer = identityRepository.findUserById(viewerUserId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Authenticated user was not found."));
        DbUserProfile viewerProfile = requireUserProfile(viewerUserId);
        boolean administratorView = "admin".equals(normalizeRole(viewerProfile.role()));
        int depth = resolveManagementTreeDepth(requestedDepth, administratorView);

        ManagementTreeHead head = identityRepository.findTreeHeadByOrganizationId(viewer.organizationId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No management tree configured for organization."));
        ManagementTreeSnapshot snapshot = identityRepository.findTreeSnapshot(head.treeId(), head.currentVersion())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Management tree snapshot not found."));
        Map<UUID, UUID> managerByUser = parseManagerByUser(snapshot.structureJson());

        if (!managerByUser.containsKey(viewerUserId)) {
            throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Authenticated user is missing from the management tree snapshot."
            );
        }

        UUID rootUserId = administratorView
            ? Optional.ofNullable(managerByUser.get(viewerUserId)).orElse(viewerUserId)
            : viewerUserId;

        Map<UUID, DbUserProfile> profilesById = new HashMap<>();
        identityRepository.findUserProfilesByOrganizationId(viewer.organizationId())
            .forEach(profile -> profilesById.put(profile.id(), profile));

        if (!profilesById.containsKey(rootUserId)) {
            throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Management tree root does not have a user profile."
            );
        }

        Map<UUID, List<UUID>> childrenByManager = buildChildrenByManager(managerByUser, profilesById);
        int availableDepth = calculateAvailableDepth(rootUserId, childrenByManager, new LinkedHashSet<>());
        ManagementTreeNodeResponse root = buildManagementTreeNode(
            rootUserId,
            0,
            depth,
            managerByUser,
            profilesById,
            childrenByManager
        );

        return new ManagementTreeViewResponse(
            viewerUserId,
            administratorView ? "administrator" : "manager",
            head.treeId(),
            head.currentVersion(),
            rootUserId,
            depth,
            availableDepth,
            root
        );
    }

    public List<String> getCustomerAccess(String userId) {
        UUID parsedUserId = parseUserId(userId);
        requireUserById(userId);
        return identityRepository.findCustomerIdsForUser(parsedUserId);
    }

    public List<String> intersectCustomerAssignments(UUID actorUserId, UUID targetUserId) {
        if (actorUserId == null || targetUserId == null) {
            throw new IllegalArgumentException("Actor and target user IDs are required.");
        }
        List<String> targetAssignments = identityRepository.findCustomerIdsForUser(targetUserId);
        if (actorUserId.equals(targetUserId)) {
            return targetAssignments;
        }
        Set<String> actorAssignments = new HashSet<>(
            identityRepository.findCustomerIdsForUser(actorUserId)
        );
        return targetAssignments.stream().filter(actorAssignments::contains).toList();
    }

    public boolean hasCustomerAssignment(UUID userId, String customerId) {
        if (userId == null || customerId == null || customerId.isBlank()) {
            return false;
        }
        return identityRepository.hasCustomerAssignment(userId, customerId.trim());
    }

    public Optional<Map<UUID, UUID>> findCurrentManagerByUser(UUID organizationId) {
        Optional<ManagementTreeHead> head = identityRepository.findTreeHeadByOrganizationId(organizationId);
        if (head.isEmpty()) {
            return Optional.empty();
        }
        Optional<ManagementTreeSnapshot> snapshot = identityRepository.findTreeSnapshot(
            head.get().treeId(),
            head.get().currentVersion()
        );
        return snapshot.map(value ->
            Collections.unmodifiableMap(new HashMap<>(parseManagerByUser(value.structureJson())))
        );
    }

    public Set<UUID> findActiveUserIds(UUID organizationId) {
        return identityRepository.findActiveUserIds(organizationId);
    }

    public Map<UUID, String> findUserStatuses(UUID organizationId) {
        return identityRepository.findUserStatuses(organizationId);
    }

    public DevUserSummaryResponse buildRoleUpdateSummary(UUID userId) {
        DbUserProfile updated = requireUserProfile(userId);
        return toUserSummary(updated, loadManagerByUser(updated.organizationId()).get(userId));
    }

    public DevUserSummaryResponse publishManagerChange(
        UUID organizationId,
        UUID targetUserId,
        UUID managerUserId,
        UUID actorUserId
    ) {
        ManagementTreeHead head = identityRepository.findTreeHeadByOrganizationId(organizationId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The management hierarchy is unavailable."
            ));
        ManagementTreeSnapshot snapshot = identityRepository.findTreeSnapshot(head.treeId(), head.currentVersion())
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The current management hierarchy is unavailable."
            ));

        Map<UUID, UUID> managerByUser = parseManagerByUser(snapshot.structureJson());
        managerByUser.put(targetUserId, managerUserId);
        identityRepository.publishManagementTreeSnapshot(
            head.treeId(),
            head.currentVersion(),
            replaceManagerMap(snapshot.structureJson(), managerByUser),
            snapshot.schemaVersion(),
            actorUserId,
            "Reassigned manager for user " + targetUserId
        );
        return buildRoleUpdateSummary(targetUserId);
    }

    public DbUserProfile requireUserProfile(UUID userId) {
        return identityRepository.findUserProfileById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User profile was not found."));
    }

    public List<String> permissionsForRole(String role) {
        if ("admin".equals(normalizeRole(role))) {
            return List.of("dashboard:view", "customers:manage", "vehicles:manage", "products:view", "users:manage");
        }
        return List.of("dashboard:view", "customers:view", "vehicles:view", "products:view");
    }

    public List<String> effectiveRolesForRole(String role) {
        if ("admin".equals(normalizeRole(role))) {
            return List.of("user", "admin");
        }
        return List.of("user");
    }

    private DevUserSummaryResponse toUserSummary(DbUserProfile user, UUID managerUserId) {
        String role = normalizeRole(user.role());
        return new DevUserSummaryResponse(
            user.id(),
            user.organizationId(),
            user.displayName(),
            user.email(),
            normalizeStatus(user.profileStatus(), user.appStatus()),
            role,
            permissionsForRole(role),
            managerUserId == null ? null : managerUserId.toString(),
            identityRepository.findCustomerIdsForUser(user.id())
        );
    }

    private int resolveManagementTreeDepth(Integer requestedDepth, boolean administratorView) {
        int depth = requestedDepth == null ? (administratorView ? 2 : 1) : requestedDepth;
        if (depth < 0 || depth > MAX_MANAGEMENT_TREE_DEPTH) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "depth must be between 0 and " + MAX_MANAGEMENT_TREE_DEPTH + "."
            );
        }
        return depth;
    }

    private Map<UUID, List<UUID>> buildChildrenByManager(
        Map<UUID, UUID> managerByUser,
        Map<UUID, DbUserProfile> profilesById
    ) {
        Map<UUID, List<UUID>> childrenByManager = new HashMap<>();
        managerByUser.forEach((userId, managerUserId) -> {
            if (managerUserId != null && profilesById.containsKey(userId) && profilesById.containsKey(managerUserId)) {
                childrenByManager.computeIfAbsent(managerUserId, ignored -> new ArrayList<>()).add(userId);
            }
        });

        Comparator<UUID> byDisplayName = Comparator
            .comparing((UUID userId) -> profilesById.get(userId).displayName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(UUID::toString);
        childrenByManager.values().forEach(children -> children.sort(byDisplayName));
        return childrenByManager;
    }

    private int calculateAvailableDepth(
        UUID userId,
        Map<UUID, List<UUID>> childrenByManager,
        Set<UUID> path
    ) {
        if (!path.add(userId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Management tree contains a cycle.");
        }

        int availableDepth = 0;
        for (UUID childUserId : childrenByManager.getOrDefault(userId, List.of())) {
            availableDepth = Math.max(
                availableDepth,
                1 + calculateAvailableDepth(childUserId, childrenByManager, path)
            );
        }
        path.remove(userId);
        return availableDepth;
    }

    private ManagementTreeNodeResponse buildManagementTreeNode(
        UUID userId,
        int currentDepth,
        int requestedDepth,
        Map<UUID, UUID> managerByUser,
        Map<UUID, DbUserProfile> profilesById,
        Map<UUID, List<UUID>> childrenByManager
    ) {
        DbUserProfile profile = profilesById.get(userId);
        List<UUID> childUserIds = childrenByManager.getOrDefault(userId, List.of());
        boolean depthLimitReached = currentDepth >= requestedDepth;
        List<ManagementTreeNodeResponse> children = depthLimitReached
            ? List.of()
            : childUserIds.stream()
                .map(childUserId -> buildManagementTreeNode(
                    childUserId,
                    currentDepth + 1,
                    requestedDepth,
                    managerByUser,
                    profilesById,
                    childrenByManager
                ))
                .toList();

        return new ManagementTreeNodeResponse(
            userId,
            profile.displayName(),
            profile.email(),
            normalizeStatus(profile.profileStatus(), profile.appStatus()),
            normalizeRole(profile.role()),
            managerByUser.get(userId),
            currentDepth,
            childUserIds.size(),
            depthLimitReached && !childUserIds.isEmpty(),
            children
        );
    }

    private Map<UUID, UUID> loadManagerByUser(UUID organizationId) {
        Optional<ManagementTreeHead> head = identityRepository.findTreeHeadByOrganizationId(organizationId);
        if (head.isEmpty()) {
            return new HashMap<>();
        }

        Optional<ManagementTreeSnapshot> snapshot = identityRepository.findTreeSnapshot(
            head.get().treeId(),
            head.get().currentVersion()
        );
        return snapshot.map(value -> parseManagerByUser(value.structureJson())).orElseGet(HashMap::new);
    }

    private String replaceManagerMap(String structureJson, Map<UUID, UUID> managerByUser) {
        try {
            JsonNode parsed = objectMapper.readTree(structureJson);
            if (!(parsed instanceof ObjectNode root)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid snapshot structure.");
            }

            ObjectNode managers = objectMapper.createObjectNode();
            managerByUser.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    if (entry.getValue() == null) {
                        managers.putNull(entry.getKey().toString());
                    } else {
                        managers.put(entry.getKey().toString(), entry.getValue().toString());
                    }
                });
            root.set("managerByUser", managers);
            return objectMapper.writeValueAsString(root);
        } catch (JacksonException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid snapshot JSON format.");
        }
    }

    private UUID parseUserId(String userId) {
        try {
            return UUID.fromString(userId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId must be a UUID.");
        }
    }

    private String normalizeStatus(String profileStatus, String fallbackStatus) {
        String raw = profileStatus;
        if (raw == null || raw.isBlank()) {
            raw = fallbackStatus;
        }

        if (raw == null) {
            return "active";
        }

        String normalized = raw.trim().toLowerCase();
        return switch (normalized) {
            case "active", "pending", "inactive" -> normalized;
            case "suspended" -> "inactive";
            default -> "active";
        };
    }

    private String normalizeRole(String role) {
        return role != null && "admin".equalsIgnoreCase(role.trim()) ? "admin" : "user";
    }

    private List<String> parsePermissions(String permissionsJson) {
        if (permissionsJson == null || permissionsJson.isBlank()) {
            return List.of();
        }

        try {
            JsonNode parsed = objectMapper.readTree(permissionsJson);
            if (!parsed.isArray()) {
                return List.of();
            }

            List<String> permissions = new ArrayList<>();
            parsed.forEach(node -> {
                if (node.isString()) {
                    permissions.add(node.stringValue());
                }
            });
            return permissions;
        } catch (JacksonException ignored) {
            return List.of();
        }
    }

    private Map<UUID, UUID> parseManagerByUser(String structureJson) {
        try {
            JsonNode root = objectMapper.readTree(structureJson);
            JsonNode managerByUserNode = root.path("managerByUser");

            if (!managerByUserNode.isObject()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid snapshot structure: managerByUser object missing.");
            }

            Map<UUID, UUID> managerByUser = new HashMap<>();
            managerByUserNode.properties().forEach(field -> {
                UUID subjectId;
                try {
                    subjectId = UUID.fromString(field.getKey());
                } catch (IllegalArgumentException exception) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid UUID in managerByUser key: " + field.getKey());
                }

                JsonNode managerNode = field.getValue();
                if (managerNode == null || managerNode.isNull()) {
                    managerByUser.put(subjectId, null);
                    return;
                }

                String managerValue = managerNode.stringValue();
                if (managerValue == null || managerValue.isBlank()) {
                    managerByUser.put(subjectId, null);
                    return;
                }

                try {
                    managerByUser.put(subjectId, UUID.fromString(managerValue));
                } catch (IllegalArgumentException exception) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid UUID in managerByUser value: " + managerValue);
                }
            });

            return managerByUser;
        } catch (JacksonException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Invalid snapshot JSON format.");
        }
    }

    private List<UUID> buildPathToRoot(UUID userId, Map<UUID, UUID> managerByUser) {
        List<UUID> path = new ArrayList<>();
        Set<UUID> visited = new LinkedHashSet<>();
        UUID current = managerByUser.get(userId);

        while (current != null) {
            if (!visited.add(current)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Management tree contains a cycle.");
            }

            path.add(current);
            current = managerByUser.get(current);
        }

        return path;
    }
}
