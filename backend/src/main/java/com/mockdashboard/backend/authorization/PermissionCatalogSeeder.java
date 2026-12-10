package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Service
@Profile("postgres")
public class PermissionCatalogSeeder {

    private final PermissionGrantRepository permissionGrantRepository;

    public PermissionCatalogSeeder(PermissionGrantRepository permissionGrantRepository) {
        this.permissionGrantRepository = permissionGrantRepository;
    }

    @Transactional
    public void seedApprovedDefinitions(List<PermissionDefinition> approvedDefinitions) {
        Objects.requireNonNull(approvedDefinitions, "approvedDefinitions is required.");
        for (PermissionDefinition definition : approvedDefinitions) {
            validate(definition);
            permissionGrantRepository.insertCatalogDefinitionIfAbsent(definition);
            PermissionDefinition persisted = permissionGrantRepository.findCatalogDefinition(definition.permissionCode())
                .orElseThrow(() -> new IllegalStateException("Permission catalog insert did not persist."));
            if (!definition.equals(persisted)) {
                throw new IllegalStateException(
                    "Approved catalog metadata conflicts with the persisted definition for "
                        + definition.permissionCode()
                        + ". Use a reviewed forward migration to change catalog metadata."
                );
            }
        }
    }

    private void validate(PermissionDefinition definition) {
        Objects.requireNonNull(definition, "Catalog definition must not be null.");
        if (definition.permissionCode() == null || definition.permissionCode().isBlank()
            || definition.permissionCode().length() > 128
            || definition.resourceType() == null || definition.resourceType().isBlank()
            || definition.resourceType().length() > 32
            || definition.action() == null || definition.action().isBlank()
            || definition.action().length() > 32
            || definition.description() == null || definition.description().isBlank()
            || definition.description().length() > 500) {
            throw new IllegalArgumentException("Catalog definition contains missing or oversized required metadata.");
        }
    }
}
