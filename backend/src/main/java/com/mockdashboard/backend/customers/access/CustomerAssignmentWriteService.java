package com.mockdashboard.backend.customers.access;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.IdentityRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
@Profile("postgres")
public class CustomerAssignmentWriteService {

    private static final Profiles DEVELOPMENT_AUTH =
        Profiles.of("postgres & development-auth & !production");

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final PermissionAuthorizationService permissionAuthorizationService;
    private final IdentityRepository identityRepository;
    private final PermissionGrantRepository permissionGrantRepository;
    private final Environment environment;

    public CustomerAssignmentWriteService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        PermissionAuthorizationService permissionAuthorizationService,
        IdentityRepository identityRepository,
        PermissionGrantRepository permissionGrantRepository,
        Environment environment
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionAuthorizationService = permissionAuthorizationService;
        this.identityRepository = identityRepository;
        this.permissionGrantRepository = permissionGrantRepository;
        this.environment = environment;
    }

    @Transactional
    public List<String> replaceCustomerAssignments(
        String targetUserId,
        List<String> requestedCustomerIds,
        Authentication authentication
    ) {
        if (!environment.acceptsProfiles(DEVELOPMENT_AUTH)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Customer assignment writes are not enabled.");
        }

        var actor = authenticatedUserService.requireCurrentUser(authentication);
        UUID targetId = parseTargetUserId(targetUserId);
        permissionAuthorizationService.requireCustomerAssignmentWriteTarget(authentication, targetId);

        List<String> requested = normalizeRequestedCustomerIds(requestedCustomerIds);
        Set<String> initialTargetAssignments =
            normalizeAssignments(identityRepository.findCustomerIdsForUser(targetId));
        Set<String> initialActorAssignments =
            normalizeAssignments(identityRepository.findCustomerIdsForUser(actor.userId()));

        identityRepository.lockCustomerAssignmentUsers(actor.userId(), targetId);
        var lockedActor = authenticatedUserService.requireCurrentUser(authentication);
        if (!actor.organizationId().equals(lockedActor.organizationId())) {
            throw conflict();
        }
        identityRepository.lockManagementTreeHead(lockedActor.organizationId());
        permissionGrantRepository.lockStateForAuthorization(actor.userId());
        permissionAuthorizationService.requireCustomerAssignmentWriteTarget(authentication, targetId);

        Set<String> current = normalizeAssignments(identityRepository.findCustomerIdsForUser(targetId));
        Set<String> desired = Set.copyOf(requested);
        Set<String> actorScope = normalizeAssignments(identityRepository.findCustomerIdsForUser(actor.userId()));
        if (!initialTargetAssignments.equals(current) || !initialActorAssignments.equals(actorScope)) {
            throw conflict();
        }

        Set<String> added = new HashSet<>(desired);
        added.removeAll(current);
        Set<String> removed = new HashSet<>(current);
        removed.removeAll(desired);
        if (!actorScope.containsAll(added) || !actorScope.containsAll(removed)) {
            throw forbidden();
        }

        if (!added.isEmpty() || !removed.isEmpty()) {
            identityRepository.replaceCustomerAccessForUser(targetId, requested, actor.userId());
        }

        return currentAssignmentView(targetId, actorScope);
    }

    private List<String> normalizeRequestedCustomerIds(List<String> customerIds) {
        if (customerIds == null) {
            throw badRequest();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String customerId : customerIds) {
            if (customerId == null || customerId.isBlank()) {
                throw badRequest();
            }
            String canonicalId = customerId.trim().toUpperCase(Locale.ROOT);
            if (!CustomerCatalog.containsCustomerId(canonicalId)) {
                throw badRequest();
            }
            normalized.add(canonicalId);
        }
        return List.copyOf(normalized);
    }

    private Set<String> normalizeAssignments(List<String> customerIds) {
        return customerIds.stream()
            .map(customerId -> customerId.trim().toUpperCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private List<String> currentAssignmentView(UUID targetId, Set<String> actorScope) {
        return identityRepository.findCustomerIdsForUser(targetId).stream()
            .filter(customerId -> actorScope.contains(customerId.trim().toUpperCase(Locale.ROOT)))
            .sorted()
            .toList();
    }

    private UUID parseTargetUserId(String targetUserId) {
        try {
            return UUID.fromString(targetUserId);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw badRequest();
        }
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "The required permission or customer scope is not granted.");
    }

    private ResponseStatusException badRequest() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more customer IDs are invalid.");
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(
            HttpStatus.CONFLICT,
            "Customer assignments changed while the request was being authorized; reload and retry."
        );
    }
}
