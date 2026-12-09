package com.mockdashboard.backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@Profile("postgres")
public class ManagementTreeController {

    private final IdentityService identityService;

    public ManagementTreeController(IdentityService identityService) {
        this.identityService = identityService;
    }

    @GetMapping("/api/v1/management-tree")
    public ManagementTreeViewResponse getManagementTree(
        @RequestParam(required = false) Integer depth,
        Authentication authentication
    ) {
        return identityService.buildManagementTree(currentUserId(authentication), depth);
    }

    private UUID currentUserId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No authenticated session.");
        }

        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated principal.");
        }
    }
}
