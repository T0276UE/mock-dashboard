package com.mockdashboard.backend.identity;

import java.security.Principal;
import java.util.UUID;

public record MarketplaceUserPrincipal(UUID userId) implements Principal {

    public MarketplaceUserPrincipal {
        if (userId == null) {
            throw new IllegalArgumentException("A user ID is required.");
        }
    }

    public static MarketplaceUserPrincipal development(UUID userId) {
        return new MarketplaceUserPrincipal(userId);
    }

    @Override
    public String getName() {
        return userId.toString();
    }

}
