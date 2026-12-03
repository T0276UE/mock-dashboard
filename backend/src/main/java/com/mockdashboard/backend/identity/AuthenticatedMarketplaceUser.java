package com.mockdashboard.backend.identity;

import java.util.UUID;

public record AuthenticatedMarketplaceUser(DbAppUser user) {

    public UUID userId() {
        return user.id();
    }

    public UUID organizationId() {
        return user.organizationId();
    }
}
