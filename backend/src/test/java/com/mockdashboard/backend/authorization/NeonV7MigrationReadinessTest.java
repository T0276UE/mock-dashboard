package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.catalog.ProposedDevelopmentPermissionCatalog;
import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

@SpringBootTest(properties = "spring.flyway.enabled=false")
@ActiveProfiles("postgres")
@EnabledIfSystemProperty(named = "aida.permission.database.target", matches = "designated-development")
class NeonV7MigrationReadinessTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${EXPECTED_NEON_TEST_HOST:}")
    private String expectedTestHost;

    @Test
    @EnabledIfSystemProperty(named = "aida.permission.preflight-only", matches = "true")
    void verifiesDesignatedDatabaseIsReadyReadOnly() throws SQLException {
        String expectedHost = hostFrom(expectedTestHost);
        assertThat(expectedHost)
            .as("EXPECTED_NEON_TEST_HOST must provide the designated direct development hostname")
            .isNotBlank()
            .doesNotContain("pooler");

        try (Connection connection = dataSource.getConnection()) {
            String jdbcUrl = connection.getMetaData().getURL();
            String actualHost = hostFrom(jdbcUrl.substring("jdbc:".length()));
            assertThat(actualHost).isEqualTo(expectedHost);
            assertThat(actualHost).doesNotContain("pooler");
            assertThat(connection.getMetaData().getDatabaseProductVersion()).isNotBlank();
        }

        assertThat(jdbcTemplate.queryForObject("select 1", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select current_database()", String.class))
            .isEqualTo("neondb");
        assertThat(jdbcTemplate.queryForObject("select current_schema()", String.class))
            .isEqualTo("public");

        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .schemas("public")
            .table("flyway_schema_history")
            .ignoreMigrationPatterns("*:pending")
            .load()
            .validate();

        for (int version = 1; version <= 6; version++) {
            Integer successfulRows = jdbcTemplate.queryForObject(
                "select count(*) from public.flyway_schema_history where version = ? and success",
                Integer.class,
                Integer.toString(version)
            );
            assertThat(successfulRows).as("successful Flyway V%d row", version).isEqualTo(1);
        }
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from public.flyway_schema_history where not success",
            Integer.class
        )).as("failed Flyway history rows").isZero();

        for (String pendingVersion : List.of("7", "8")) {
            Integer versionRows = jdbcTemplate.queryForObject(
                "select count(*) from public.flyway_schema_history where version = ?",
                Integer.class,
                pendingVersion
            );
            assertThat(versionRows).as("V%s must be pending without an existing history row", pendingVersion).isZero();
        }

        assertThat(objectExists("permission_definition")).isTrue();
        assertThat(jdbcTemplate.queryForObject("""
            select count(*)
            from permission_definition
            where permission_code not in (
                'dashboard:view', 'profile:read', 'profile:update', 'customers:read',
                'customer-access:read', 'vehicles:read', 'vehicles:upload', 'products:read', 'users:read'
            )
            """, Integer.class)).as("unselected existing catalog definitions").isZero();
        List<PermissionDefinition> existingDefinitions = jdbcTemplate.query("""
            select permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            from permission_definition
            """,
            (resultSet, rowNum) -> new PermissionDefinition(
                resultSet.getString("permission_code"),
                resultSet.getString("resource_type"),
                resultSet.getString("action"),
                resultSet.getString("description"),
                resultSet.getBoolean("is_active"),
                resultSet.getBoolean("direct_assignment_allowed")
            )
        );
        for (PermissionDefinition existing : existingDefinitions) {
            ProposedDevelopmentPermissionCatalog.Entry expected =
                ProposedDevelopmentPermissionCatalog.entries().stream()
                    .filter(entry -> entry.permissionCode().equals(existing.permissionCode()))
                    .findFirst()
                    .orElseThrow();
            assertThat(existing).isEqualTo(new PermissionDefinition(
                expected.permissionCode(),
                expected.resourceType(),
                expected.action(),
                expected.description(),
                true,
                false
            ));
        }
        assertThat(objectExists("user_permission_state")).isFalse();
        assertThat(objectExists("user_permission_grant")).isFalse();
        assertThat(objectExists("permission_audit_event")).isFalse();
        assertThat(objectExists("user_permission_grant_unrevoked_scope_uniq")).isFalse();
        assertThat(objectExists("idx_user_permission_grant_permission")).isFalse();
        assertThat(objectExists("idx_permission_audit_event_target_time")).isFalse();
        assertThat(objectExists("idx_permission_audit_event_actor_time")).isFalse();
        assertThat(constraintExists("app_user_id_organization_unique")).isFalse();

        Boolean auditFunctionExists = jdbcTemplate.queryForObject(
            "select to_regprocedure('public.deny_permission_audit_event_mutation()') is not null",
            Boolean.class
        );
        assertThat(auditFunctionExists).isFalse();

        Integer existingTriggers = jdbcTemplate.queryForObject(
            """
            select count(*)
            from pg_trigger t
            join pg_class c on c.oid = t.tgrelid
            join pg_namespace n on n.oid = c.relnamespace
            where n.nspname = 'public'
              and not t.tgisinternal
              and t.tgname in (?, ?, ?)
            """,
            Integer.class,
            "trg_permission_audit_event_no_update",
            "trg_permission_audit_event_no_delete",
            "trg_permission_audit_event_no_truncate"
        );
        assertThat(existingTriggers).isZero();
    }

    @Test
    @EnabledIfSystemProperty(named = "aida.permission.apply-development-migrations", matches = "true")
    void appliesV7AndV8ToTheDesignatedDevelopmentDatabase() throws SQLException {
        verifiesDesignatedDatabaseIsReadyReadOnly();

        Flyway flyway = Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .schemas("public")
            .table("flyway_schema_history")
            .validateOnMigrate(true)
            .load();
        assertThat(List.of(flyway.info().pending()))
            .extracting(MigrationInfo::getVersion)
            .extracting(version -> version == null ? "" : version.getVersion())
            .containsExactly("7", "8");

        flyway.migrate();
        flyway.validate();

        for (int version = 1; version <= 8; version++) {
            assertThat(jdbcTemplate.queryForObject(
                "select count(*) from public.flyway_schema_history where version = ? and success",
                Integer.class,
                Integer.toString(version)
            )).as("successful Flyway V%d row", version).isEqualTo(1);
        }
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from public.flyway_schema_history where not success",
            Integer.class
        )).isZero();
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
        for (String table : List.of(
            "user_permission_state",
            "user_permission_grant",
            "permission_audit_event"
        )) {
            assertThat(jdbcTemplate.queryForObject(
                "select count(*) from public." + table,
                Integer.class
            )).as("no permission data created in %s", table).isZero();
        }
        assertThat(jdbcTemplate.queryForObject("""
            select count(*)
            from information_schema.columns
            where table_schema = 'public'
              and table_name in ('user_permission_grant', 'permission_audit_event')
              and column_name = 'scope_id'
              and is_nullable = 'YES'
            """, Integer.class)).isEqualTo(2);
        assertThat(constraintExists("app_user_id_organization_unique")).isTrue();
        assertThat(objectExists("user_permission_grant_unrevoked_scope_uniq")).isTrue();
    }

    private boolean objectExists(String name) {
        Boolean exists = jdbcTemplate.queryForObject(
            "select to_regclass('public.' || ?) is not null",
            Boolean.class,
            name
        );
        return Boolean.TRUE.equals(exists);
    }

    private boolean constraintExists(String name) {
        Boolean exists = jdbcTemplate.queryForObject(
            "select exists (select 1 from pg_constraint where conname = ?)",
            Boolean.class,
            name
        );
        return Boolean.TRUE.equals(exists);
    }

    private String hostFrom(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }

        String uriValue = value.startsWith("jdbc:")
            ? value.substring("jdbc:".length())
            : value;
        if (!uriValue.contains("://")) {
            uriValue = "//" + uriValue;
        }
        try {
            String host = URI.create(uriValue).getHost();
            return host == null ? "" : host.toLowerCase();
        } catch (IllegalArgumentException exception) {
            fail("Configured Neon host value is not a valid URI or hostname.");
            return "";
        }
    }
}
