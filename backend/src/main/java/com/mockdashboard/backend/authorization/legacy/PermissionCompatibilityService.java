package com.mockdashboard.backend.authorization.legacy;

import com.mockdashboard.backend.identity.session.SessionMeResponse;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionSet;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.authorization.model.PermissionCompatibilityComparison;
import com.mockdashboard.backend.identity.IdentityService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Profile("postgres")
public class PermissionCompatibilityService {

    private final IdentityService identityService;
    private final EffectivePermissionsResolver permissionsResolver;

    public PermissionCompatibilityService(
        IdentityService identityService,
        EffectivePermissionsResolver permissionsResolver
    ) {
        this.identityService = identityService;
        this.permissionsResolver = permissionsResolver;
    }

    public PermissionCompatibilityComparison compareSessionPermissions(UUID userId) {
        SessionMeResponse legacySession = identityService.buildSession(userId);
        EffectivePermissionSet directPermissions = permissionsResolver.resolve(userId);

        Set<String> legacyCodes = new TreeSet<>(legacySession.effectivePermissions());
        Set<String> directCodes = directPermissions.permissions().stream()
            .map(permission -> permission.permissionCode())
            .collect(Collectors.toCollection(TreeSet::new));

        return new PermissionCompatibilityComparison(
            userId,
            List.copyOf(legacyCodes),
            directPermissions.permissions(),
            legacyCodes.stream().filter(code -> !directCodes.contains(code)).toList(),
            directCodes.stream().filter(code -> !legacyCodes.contains(code)).toList()
        );
    }
}
