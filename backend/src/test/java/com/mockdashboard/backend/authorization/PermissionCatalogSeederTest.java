package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionCatalogSeederTest {

    private PermissionGrantRepository repository;
    private PermissionCatalogSeeder seeder;
    private PermissionDefinition definition;

    @BeforeEach
    void setUp() {
        repository = mock(PermissionGrantRepository.class);
        seeder = new PermissionCatalogSeeder(repository);
        definition = new PermissionDefinition(
            "customers:read",
            "customers",
            "read",
            "Read customers in the approved customer scope",
            true,
            true
        );
        when(repository.findCatalogDefinition(definition.permissionCode()))
            .thenReturn(Optional.of(definition));
    }

    @Test
    void seedingTheSameApprovedDefinitionRepeatedlyIsIdempotent() {
        seeder.seedApprovedDefinitions(List.of(definition));
        seeder.seedApprovedDefinitions(List.of(definition));

        verify(repository, times(2)).insertCatalogDefinitionIfAbsent(definition);
    }

    @Test
    void conflictingPersistedMetadataFailsWithoutOverwritingIt() {
        PermissionDefinition persisted = new PermissionDefinition(
            definition.permissionCode(),
            definition.resourceType(),
            definition.action(),
            "Different description",
            true,
            true
        );
        when(repository.findCatalogDefinition(definition.permissionCode())).thenReturn(Optional.of(persisted));

        assertThatThrownBy(() -> seeder.seedApprovedDefinitions(List.of(definition)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("conflicts");
        verify(repository).insertCatalogDefinitionIfAbsent(definition);
    }

    @Test
    void missingOrInvalidCatalogRowsAreRejected() {
        assertThatThrownBy(() -> seeder.seedApprovedDefinitions(null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> seeder.seedApprovedDefinitions(List.of(
            new PermissionDefinition("", "customers", "read", "Description", true, true)
        ))).isInstanceOf(IllegalArgumentException.class);
    }
}
