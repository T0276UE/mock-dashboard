package com.mockdashboard.backend.authorization;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class PermissionGrantSchemaContractTest {

    @Test
    void v7DefinesUuidGrantLifecycleVersionAndAppendOnlyAudit() throws IOException {
        String migration = new ClassPathResource("db/migration/V7__permission_grant_foundation.sql")
            .getContentAsString(StandardCharsets.UTF_8);

        assertThat(migration)
            .contains("CREATE TABLE user_permission_state")
            .contains("user_id UUID PRIMARY KEY REFERENCES app_user (id)")
            .contains("version BIGINT NOT NULL DEFAULT 0")
            .contains("CREATE TABLE user_permission_grant")
            .contains("REFERENCES permission_definition (permission_code)")
            .contains("granted_by_user_id UUID NOT NULL REFERENCES app_user (id)")
            .contains("expires_at TIMESTAMPTZ")
            .contains("revoked_at TIMESTAMPTZ")
            .contains("revoked_by_user_id UUID REFERENCES app_user (id)")
            .contains("REFERENCES permission_definition (permission_code) ON DELETE RESTRICT")
            .contains("WHERE revoked_at IS NULL")
            .contains("CREATE TABLE permission_audit_event")
            .contains("actor_user_id UUID NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT")
            .contains("target_user_id UUID NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT")
            .contains("operation IN ('GRANT', 'REVOKE')")
            .contains("CREATE TRIGGER trg_permission_audit_event_no_update")
            .contains("CREATE TRIGGER trg_permission_audit_event_no_delete")
            .contains("CREATE TRIGGER trg_permission_audit_event_no_truncate")
            .contains("CHECK (scope_type = 'customer')");
    }

    @Test
    void v8AddsTenantBoundScopesReissueIndexAndExactDevelopmentCatalog() throws IOException {
        String migration = new ClassPathResource(
            "db/migration/V8__permission_scopes_reissue_and_development_catalog.sql"
        ).getContentAsString(StandardCharsets.UTF_8);

        assertThat(migration)
            .contains("ADD COLUMN organization_id UUID")
            .contains("user_permission_grant_grant_org_fk")
            .contains("user_permission_grant_actor_org_fk")
            .contains("permission_audit_event_target_org_fk")
            .contains("scope_type IN ('global', 'self')")
            .contains("scope_type IN ('organization', 'customer')")
            .contains("ALTER COLUMN scope_id DROP NOT NULL")
            .contains("NULLS NOT DISTINCT")
            .contains("WHERE revoked_at IS NULL")
            .contains("ON CONFLICT (permission_code) DO NOTHING")
            .contains("'dashboard:view'")
            .contains("'profile:read'")
            .contains("'profile:update'")
            .contains("'customers:read'")
            .contains("'customer-access:read'")
            .contains("'vehicles:read'")
            .contains("'vehicles:upload'")
            .contains("'products:read'")
            .contains("'users:read'")
            .doesNotContain("'users:update'");

        String repository = Files.readString(Path.of(
            "src/main/java/com/mockdashboard/backend/authorization/PermissionGrantRepository.java"
        ));
        assertThat(repository)
            .contains("expires_at <= now()")
            .contains("Expired grant superseded by a new grant")
            .contains("user_permission_state")
            .contains("for update");
    }
}
