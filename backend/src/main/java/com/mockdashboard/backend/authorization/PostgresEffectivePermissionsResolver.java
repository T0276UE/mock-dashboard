package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.model.EffectivePermission;
import com.mockdashboard.backend.authorization.model.EffectivePermissionSet;
import com.mockdashboard.backend.identity.IdentityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@Profile("postgres")
public class PostgresEffectivePermissionsResolver implements EffectivePermissionsResolver {

    private static final String GLOBAL_SCOPE = "global";
    private static final String SELF_SCOPE = "self";
    private static final String ORGANIZATION_SCOPE = "organization";
    private static final String CUSTOMER_SCOPE = "customer";

    private final IdentityService identityService;
    private final PermissionGrantRepository permissionGrantRepository;
    private final Clock clock;

    @Autowired
    public PostgresEffectivePermissionsResolver(
        IdentityService identityService,
        PermissionGrantRepository permissionGrantRepository
    ) {
        this(identityService, permissionGrantRepository, Clock.systemUTC());
    }

    PostgresEffectivePermissionsResolver(
        IdentityService identityService,
        PermissionGrantRepository permissionGrantRepository,
        Clock clock
    ) {
        this.identityService = identityService;
        this.permissionGrantRepository = permissionGrantRepository;
        this.clock = clock;
    }

    @Override
    public EffectivePermissionSet resolve(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId is required.");
        }
        var user = identityService.requireUserById(userId.toString());

        List<DirectPermissionGrant> grants = permissionGrantRepository.findDirectGrants(userId);
        Instant now = clock.instant();
        List<DirectPermissionGrant> effectiveGrants = grants.stream()
            .filter(grant -> userId.equals(grant.userId()))
            .filter(grant -> user.organizationId().equals(grant.organizationId()))
            .filter(grant -> grant.isEffectiveAt(now))
            .toList();
        Set<String> customerIds = effectiveGrants.stream()
            .filter(grant -> CUSTOMER_SCOPE.equals(grant.scopeType()))
            .map(DirectPermissionGrant::scopeId)
            .filter(scopeId -> scopeId != null && !scopeId.isBlank())
            .collect(java.util.stream.Collectors.toSet());

        Set<String> assignedCustomerIds = customerIds.isEmpty()
            ? Set.of()
            : Set.copyOf(identityService.getCustomerAccess(userId.toString()));

        List<EffectivePermission> permissions = effectiveGrants.stream()
            .filter(grant -> grant.scopeType() != null && switch (grant.scopeType()) {
                    case GLOBAL_SCOPE, SELF_SCOPE -> grant.scopeId() == null;
                    case ORGANIZATION_SCOPE -> organizationScopeMatches(grant.scopeId(), user.organizationId());
                    case CUSTOMER_SCOPE -> grant.scopeId() != null
                        && assignedCustomerIds.contains(grant.scopeId());
                    default -> false;
                })
            .map(grant -> new EffectivePermission(grant.permissionCode(), grant.scopeType(), grant.scopeId()))
            .distinct()
            .sorted(Comparator.comparing(EffectivePermission::permissionCode)
                .thenComparing(EffectivePermission::scopeType)
                .thenComparing(
                    EffectivePermission::scopeId,
                    Comparator.nullsFirst(Comparator.naturalOrder())
                ))
            .toList();

        return new EffectivePermissionSet(
            userId,
            permissionGrantRepository.findStateVersion(userId),
            permissions
        );
    }

    @Override
    public boolean hasPermission(UUID userId, String permissionCode, String scopeType, String scopeId) {
        if (userId == null || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        String storedScopeId;
        if (GLOBAL_SCOPE.equals(scopeType)) {
            if (scopeId != null) {
                return false;
            }
            storedScopeId = null;
        } else if (SELF_SCOPE.equals(scopeType)) {
            if (!userId.toString().equals(scopeId)) {
                return false;
            }
            storedScopeId = null;
        } else if (ORGANIZATION_SCOPE.equals(scopeType)) {
            if (scopeId == null) {
                return false;
            }
            try {
                storedScopeId = UUID.fromString(scopeId).toString();
            } catch (IllegalArgumentException exception) {
                return false;
            }
        } else if (CUSTOMER_SCOPE.equals(scopeType) && scopeId != null && !scopeId.isBlank()) {
            storedScopeId = scopeId.trim();
        } else {
            return false;
        }
        return resolve(userId).permissions().contains(
            new EffectivePermission(permissionCode, scopeType, storedScopeId)
        );
    }

    private boolean organizationScopeMatches(String scopeId, UUID organizationId) {
        if (scopeId == null) {
            return false;
        }
        try {
            return organizationId.equals(UUID.fromString(scopeId));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
