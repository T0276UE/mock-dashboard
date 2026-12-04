package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.model.PermissionDefinition;
import com.mockdashboard.backend.identity.IdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DevelopmentPermissionProvisioningServiceTest {

    private static final String HOST = "branch-123.neon.tech";
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ADMIN_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");

    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private PermissionGrantRepository grantRepository;
    private DevelopmentPermissionProvisioningService service;
    private MockEnvironment environment;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = mock(DataSource.class);
        jdbcTemplate = mock(JdbcTemplate.class);
        grantRepository = mock(PermissionGrantRepository.class);
        environment = new MockEnvironment()
            .withProperty("authorization.development-provisioning.enabled", "true")
            .withProperty("spring.main.web-application-type", "none")
            .withProperty(
                "authorization.development-provisioning.snapshot-directory",
                Path.of("backend", ".development-provisioning").toAbsolutePath().normalize().toString()
            );
        environment.setActiveProfiles("postgres", "development-auth");
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getURL()).thenReturn(
            "jdbc:postgresql://" + HOST + ":5432/neondb?sslmode=require&channelBinding=require"
        );
        when(jdbcTemplate.queryForObject("select current_database()", String.class)).thenReturn("neondb");
        when(jdbcTemplate.queryForObject("select current_schema()", String.class)).thenReturn("public");
        when(jdbcTemplate.queryForObject(contains("pg_stat_ssl"), eq(Boolean.class))).thenReturn(true);
        service = new DevelopmentPermissionProvisioningService(
            dataSource,
            jdbcTemplate,
            grantRepository,
            mock(EffectivePermissionsResolver.class),
            mock(IdentityService.class),
            mock(UserHierarchyService.class),
            new ObjectMapper(),
            environment,
            mock(ApplicationContext.class)
        );
    }

    @Test
    void targetConfirmationRequiresExactExpectedDirectHostAndSecureConnection() {
        assertThat(service.confirmTarget(HOST))
            .satisfies(target -> {
                assertThat(target.database()).isEqualTo("neondb");
                assertThat(target.schema()).isEqualTo("public");
                assertThat(target.ssl()).isTrue();
                assertThat(target.channelBinding()).isTrue();
            });

        assertThatThrownBy(() -> service.confirmTarget("other-branch.neon.tech"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("target check failed");
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void productionOrWebExecutionIsRejectedBeforeOpeningDatabaseConnection() throws Exception {
        environment.setActiveProfiles("postgres", "production", "development-auth");

        assertThatThrownBy(() -> service.confirmTarget(HOST))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Provisioning requires");
        verify(dataSource, never()).getConnection();

        environment.setActiveProfiles("postgres", "development-auth");
        environment.setProperty("spring.main.web-application-type", "servlet");
        assertThatThrownBy(() -> service.listCandidates())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("non-web");
        verify(jdbcTemplate, never()).query(anyString(), any(RowMapper.class));
    }

    @Test
    void cleanupRevokesOnlyAuditedProvisionedGrantAndRestoresOriginalCatalogFlag() {
        List<DirectPermissionGrant> grants = List.of(
            directGrant(91L, "users:read", "organization", ORGANIZATION_ID.toString()),
            directGrant(92L, "customer-access:read", "organization", ORGANIZATION_ID.toString()),
            directGrant(93L, "customers:read", "customer", "CUSTOMER-1"),
            directGrant(94L, "vehicles:read", "customer", "CUSTOMER-1"),
            directGrant(95L, "vehicles:upload", "customer", "CUSTOMER-1")
        );
        when(grantRepository.findDirectGrants(USER_ID)).thenReturn(grants);
        when(grantRepository.findStateVersion(USER_ID)).thenReturn(3L);
        when(grantRepository.findCatalogDefinition(anyString())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            return Optional.of(new PermissionDefinition(code, "resource", "read", code, true, true));
        });
        when(jdbcTemplate.query(
            contains("select direct_assignment_allowed, xmin"),
            any(RowMapper.class),
            any(Object[].class)
        )).thenReturn(List.of(new DevelopmentPermissionProvisioningService.CatalogFlag(true, "tx-42")));
        when(jdbcTemplate.queryForList(
            contains("from user_permission_grant"),
            eq(Long.class),
            any(Object[].class)
        ))
            .thenReturn(List.of());
        when(jdbcTemplate.queryForObject(contains("select exists"), eq(Boolean.class), any(Object[].class)))
            .thenReturn(true);
        when(jdbcTemplate.update(contains("update permission_definition"), eq(false), anyString(), eq(false)))
            .thenReturn(1);

        DevelopmentProvisioningSnapshot snapshot = new DevelopmentProvisioningSnapshot(
            1,
            HOST,
            "neondb",
            "public",
            "2026-01-01T00:00:00Z",
            ORGANIZATION_ID,
            USER_ID,
            UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3"),
            ADMIN_ID,
            "CUSTOMER-1",
            Map.of(
                "users:read", false,
                "customer-access:read", false,
                "customers:read", false,
                "vehicles:read", false,
                "vehicles:upload", false
            ),
            Map.of(
                "users:read", "tx-42",
                "customer-access:read", "tx-42",
                "customers:read", "tx-42",
                "vehicles:read", "tx-42",
                "vehicles:upload", "tx-42"
            ),
            List.of(),
            0L,
            List.of(),
            List.of(
                new DevelopmentProvisionedGrant(USER_ID, 91L, "users:read", "organization", ORGANIZATION_ID.toString(), 1L),
                new DevelopmentProvisionedGrant(USER_ID, 92L, "customer-access:read", "organization", ORGANIZATION_ID.toString(), 2L),
                new DevelopmentProvisionedGrant(USER_ID, 93L, "customers:read", "customer", "CUSTOMER-1", 3L),
                new DevelopmentProvisionedGrant(USER_ID, 94L, "vehicles:read", "customer", "CUSTOMER-1", 4L),
                new DevelopmentProvisionedGrant(USER_ID, 95L, "vehicles:upload", "customer", "CUSTOMER-1", 5L)
            )
        );

        DevelopmentPermissionProvisioningService.CleanupResult result = service.cleanup(HOST, snapshot);

        assertThat(result.grantsRevoked()).isEqualTo(5);
        assertThat(result.catalogFlagsRestored()).isEqualTo(5);
        verify(grantRepository).revoke(
            USER_ID,
            91L,
            ADMIN_ID,
            3L,
            "Revoke controlled CVPDS-1620 Phase 2B development grant"
        );
        verify(grantRepository, times(5)).revoke(
            eq(USER_ID),
            org.mockito.ArgumentMatchers.anyLong(),
            eq(ADMIN_ID),
            eq(3L),
            anyString()
        );
        verify(jdbcTemplate, times(5)).update(
            contains("update permission_definition"),
            eq(false),
            anyString(),
            eq(false)
        );
    }

    private DirectPermissionGrant directGrant(long id, String code, String scopeType, String scopeId) {
        return new DirectPermissionGrant(
            id,
            USER_ID,
            ORGANIZATION_ID,
            code,
            scopeType,
            scopeId,
            ADMIN_ID,
            Instant.parse("2026-01-01T00:00:00Z"),
            null,
            null,
            null,
            true,
            true
        );
    }
}
