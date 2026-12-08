package com.mockdashboard.backend.authorization;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

@Component
@Profile("postgres")
public class RoleTransitionPolicy {

    private static final Set<String> SUPPORTED_ROLES = Set.of("user", "admin");

    public String requireAllowedTransition(String currentRole, String requestedRole) {
        String current = normalizeSupportedRole(currentRole);
        String requested = normalizeSupportedRole(requestedRole);
        if (current.equals(requested)) {
            return requested;
        }
        if ("admin".equals(current) && "user".equals(requested)) {
            return requested;
        }
        throw new RoleTransitionDeniedException();
    }

    private String normalizeSupportedRole(String role) {
        if (role == null || role.isBlank()) {
            throw new RoleTransitionDeniedException();
        }
        String normalized = role.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_ROLES.contains(normalized)) {
            throw new RoleTransitionDeniedException();
        }
        return normalized;
    }

    public static final class RoleTransitionDeniedException extends RuntimeException {

        private RoleTransitionDeniedException() {
            super("The requested role transition is not permitted.");
        }
    }
}
