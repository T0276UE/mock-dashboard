package com.mockdashboard.backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("postgres")
public class AuthenticatedMarketplaceUserService {

    private static final Profiles DEVELOPMENT_AUTH = Profiles.of(
        "postgres & development-auth & !production"
    );

    private final IdentityService identityService;
    private final Environment environment;

    public AuthenticatedMarketplaceUserService(IdentityService identityService, Environment environment) {
        this.identityService = identityService;
        this.environment = environment;
    }

    public AuthenticatedMarketplaceUser requireCurrentUser(Authentication authentication) {
        if (authentication == null
            || !authentication.isAuthenticated()
            || authentication instanceof AnonymousAuthenticationToken) {
            throw unauthorized();
        }

        if (!(authentication.getPrincipal() instanceof MarketplaceUserPrincipal principal)) {
            throw unauthorized();
        }

        if (!environment.acceptsProfiles(DEVELOPMENT_AUTH)) {
            throw unauthorized();
        }

        DbAppUser user = identityService.requireUserById(principal.userId().toString());
        if (user.id() == null
            || user.organizationId() == null
            || !principal.userId().equals(user.id())) {
            throw unauthorized();
        }
        return new AuthenticatedMarketplaceUser(user);
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A valid authenticated user is required.");
    }
}
