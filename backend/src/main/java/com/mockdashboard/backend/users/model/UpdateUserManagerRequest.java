package com.mockdashboard.backend.users.model;

import java.util.UUID;

public record UpdateUserManagerRequest(
    UUID managerUserId
) {
}
