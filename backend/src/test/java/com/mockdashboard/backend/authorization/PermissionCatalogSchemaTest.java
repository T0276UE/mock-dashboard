package com.mockdashboard.backend.authorization;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.flyway.enabled=false")
@ActiveProfiles("postgres")
@EnabledIfSystemProperty(named = "aida.permission.database.target", matches = "designated-development")
class PermissionCatalogSchemaTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    DataSource dataSource;

    @Value("${EXPECTED_NEON_TEST_HOST:}")
    String expectedTestHost;

    @Test
    void permissionCatalogAndGrantFoundationMatchTheDevelopmentBaseline() throws SQLException {
        String expectedHost = hostFrom(expectedTestHost);
        if (expectedHost.isBlank()) {
            throw new IllegalStateException("Set the designated development endpoint host before running this test.");
        }
        try (Connection connection = dataSource.getConnection()) {
            String jdbcUrl = connection.getMetaData().getURL();
            String actualHost = URI.create(jdbcUrl.substring("jdbc:".length())).getHost();
            if (!expectedHost.equalsIgnoreCase(actualHost)) {
                throw new IllegalStateException("Connected PostgreSQL endpoint does not match the designated development target.");
            }
        }
        assertThat(jdbcTemplate.queryForObject("select current_database()", String.class)).isEqualTo("neondb");
        assertThat(jdbcTemplate.queryForObject("select current_schema()", String.class)).isEqualTo("public");

        Integer currentFlywayVersion = jdbcTemplate.queryForObject(
            "select max(cast(version as integer)) from flyway_schema_history where success",
            Integer.class
        );
        assertThat(currentFlywayVersion        ).isEqualTo(8);
        for (int version = 1; version <= 8; version++) {
            assertThat(jdbcTemplate.queryForObject(
                "select exists (select 1 from flyway_schema_history where version = ? and success)",
                Boolean.class,
                Integer.toString(version)
            )).isTrue();
        }

        Boolean exists = jdbcTemplate.queryForObject(
            "select to_regclass('public.permission_definition') is not null",
            Boolean.class
        );
        assertThat(exists).isTrue();

        assertThat(jdbcTemplate.queryForList(
            "select permission_code from permission_definition order by permission_code",
            String.class
        )).containsExactly(
            "customer-access:read",
            "customers:read",
            "dashboard:view",
            "products:read",
            "profile:read",
            "profile:update",
            "users:read",
            "vehicles:read",
            "vehicles:upload"
        );
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_definition where direct_assignment_allowed",
            Integer.class
        )).isZero();

        List<Map<String, Object>> columns = jdbcTemplate.queryForList("""
            select column_name, data_type, is_nullable
            from information_schema.columns
            where table_schema = 'public'
              and table_name = 'permission_definition'
            order by ordinal_position
            """);

        assertThat(columns).extracting(row -> row.get("column_name"))
            .contains(
                "permission_code",
                "resource_type",
                "action",
                "description",
                "is_active",
                "direct_assignment_allowed"
            );

        for (String table : List.of(
            "user_permission_state",
            "user_permission_grant",
            "permission_audit_event"
        )) {
            Boolean proposedTableExists = jdbcTemplate.queryForObject(
                "select to_regclass('public.' || ?) is not null",
                Boolean.class,
                table
            );
            assertThat(proposedTableExists).isTrue();
            Integer rowCount = jdbcTemplate.queryForObject("select count(*) from " + table, Integer.class);
            assertThat(rowCount).isZero();
        }
        assertThat(jdbcTemplate.queryForObject("""
            select count(*)
            from pg_indexes
            where schemaname = 'public'
              and indexname = 'user_permission_grant_unrevoked_scope_uniq'
              and indexdef ilike '%NULLS NOT DISTINCT%'
            """, Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForList("""
            select conname
            from pg_constraint
            where conrelid in (
                'public.app_user'::regclass,
                'public.permission_definition'::regclass,
                'public.user_permission_state'::regclass,
                'public.user_permission_grant'::regclass,
                'public.permission_audit_event'::regclass
            )
            """, String.class)).contains(
            "app_user_id_organization_unique",
            "permission_definition_resource_action_unique",
            "user_permission_state_version_chk",
            "user_permission_grant_scope_chk",
            "user_permission_grant_organization_scope_chk",
            "user_permission_grant_expiration_chk",
            "user_permission_grant_revocation_chk",
            "user_permission_grant_grant_org_fk",
            "user_permission_grant_actor_org_fk",
            "user_permission_grant_id_org_unique",
            "permission_audit_event_scope_chk",
            "permission_audit_event_organization_scope_chk",
            "permission_audit_event_actor_org_fk",
            "permission_audit_event_target_org_fk",
            "permission_audit_event_grant_org_fk",
            "permission_audit_event_version_chk"
        );
        assertThat(jdbcTemplate.queryForList("""
            select indexname
            from pg_indexes
            where schemaname = 'public'
            """, String.class)).contains(
            "idx_permission_definition_active",
            "idx_user_permission_grant_permission",
            "user_permission_grant_unrevoked_scope_uniq",
            "idx_permission_audit_event_target_time",
            "idx_permission_audit_event_actor_time"
        );
        assertThat(jdbcTemplate.queryForObject("""
            select count(*)
            from pg_trigger
            where not tgisinternal
              and tgname in (
                  'trg_permission_audit_event_no_update',
                  'trg_permission_audit_event_no_delete',
                  'trg_permission_audit_event_no_truncate'
              )
            """, Integer.class)).isEqualTo(3);
    }

    private String hostFrom(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String uriValue = value.contains("://") ? value : "//" + value;
        try {
            String host = URI.create(uriValue).getHost();
            return host == null ? "" : host.toLowerCase();
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Configured development endpoint host is not a valid hostname.");
        }
    }
}
