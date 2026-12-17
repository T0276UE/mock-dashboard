package com.mockdashboard.backend.authorization;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.env.MockEnvironment;

import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import com.mockdashboard.backend.authorization.development.DevelopmentProvisionedGrant;
import com.mockdashboard.backend.authorization.development.DevelopmentProvisioningSnapshot;
import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.identity.IdentityService;

import tools.jackson.databind.ObjectMapper;

class DevelopmentPermissionProvisioningServiceTest {

    private static final String HOST = "branch-123.neon.tech";
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ADMIN_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");

    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private PermissionGrantRepository grantRepository;
    private EffectivePermissionsResolver permissionsResolver;
    private IdentityService identityService;
    private UserHierarchyService hierarchyService;
    private DevelopmentPermissionProvisioningService service;
    private MockEnvironment environment;

    @TempDir
    private Path tempDirectory;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = mock(DataSource.class);
        jdbcTemplate = mock(JdbcTemplate.class);
        grantRepository = mock(PermissionGrantRepository.class);
        permissionsResolver = mock(EffectivePermissionsResolver.class);
        identityService = mock(IdentityService.class);
        hierarchyService = mock(UserHierarchyService.class);
        environment = new MockEnvironment()
                .withProperty("authorization.development-provisioning.enabled", "true")
                .withProperty("spring.main.web-application-type", "none")
                .withProperty(
                        "authorization.development-provisioning.snapshot-directory",
                        Path.of("backend", ".development-provisioning").toAbsolutePath().normalize().toString());
        environment.setActiveProfiles("postgres", "development-auth");
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getURL()).thenReturn(
                "jdbc:postgresql://" + HOST
                        + ":5432/neondb?sslmode=verify-full"
                        + "&channelBinding=require"
                        + "&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"
                        + "&gssEncMode=disable");
        when(jdbcTemplate.queryForObject("select current_database()", String.class)).thenReturn("neondb");
        when(jdbcTemplate.queryForObject("select current_schema()", String.class)).thenReturn("public");
        when(jdbcTemplate.queryForObject(contains("pg_stat_ssl"), eq(Boolean.class))).thenReturn(false);
        service = new DevelopmentPermissionProvisioningService(
                dataSource,
                jdbcTemplate,
                grantRepository,
                permissionsResolver,
                identityService,
                hierarchyService,
                new ObjectMapper(),
                environment,
                mock(ApplicationContext.class));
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
        assertThatThrownBy(() -> service.provisionCustomerAssignmentWrite(
                HOST, USER_ID, UUID.randomUUID(), ADMIN_ID, tempDirectory.resolve("guarded.json")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Provisioning requires");
        assertThatThrownBy(() -> service.provisionUserRoleUpdate(
                HOST, USER_ID, UUID.randomUUID(), ADMIN_ID, tempDirectory.resolve("role-guarded.json")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Provisioning requires");
        assertThatThrownBy(() -> service.provisionUserManagerUpdate(
                HOST, USER_ID, UUID.randomUUID(), ADMIN_ID, tempDirectory.resolve("manager-guarded.json")))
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
    void userVisibilityProvisioningCreatesOnlyTwoOrganizationScopedGrants() {
        UUID subordinateId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
        environment.setProperty("authorization.development-provisioning.snapshot-directory", tempDirectory.toString());
        when(identityService.requireUserById(USER_ID.toString())).thenReturn(activeUser(USER_ID, "Manager"));
        when(identityService.requireUserById(subordinateId.toString()))
                .thenReturn(activeUser(subordinateId, "Subordinate"));
        when(identityService.requireUserById(ADMIN_ID.toString()))
                .thenReturn(activeUser(ADMIN_ID, "Administrator"));
        when(hierarchyService.relationship(USER_ID, subordinateId))
                .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        when(jdbcTemplate.query(
                contains("select lower(coalesce(role"),
                any(ResultSetExtractor.class),
                any(UUID.class))).thenAnswer(invocation -> {
                    UUID userId = invocation.getArgument(2);
                    return ADMIN_ID.equals(userId) ? "admin" : "user";
                });
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    if (sql.contains("select permission_code, resource_type")) {
                        return List.of(
                                new PermissionDefinition("users:read", "user", "read", "Users", true, false),
                                new PermissionDefinition(
                                        "customer-access:read", "user", "read", "Customer access", true, false));
                    }

                    if (sql.contains("select direct_assignment_allowed, xmin")) {
                        return List.of(new DevelopmentPermissionProvisioningService.CatalogFlag(true, "tx-42"));
                    }
                    return List.of();
                });
        when(jdbcTemplate.queryForObject(contains("select count(*)"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbcTemplate.queryForObject(contains("select event_id"), eq(Long.class), any(Object[].class)))
                .thenReturn(301L, 302L);
        when(jdbcTemplate.update(contains("update permission_definition"), eq(true), anyString(), eq(true)))
                .thenReturn(1);
        when(grantRepository.findDirectGrants(any(UUID.class))).thenReturn(List.of());
        when(grantRepository.findStateVersion(any(UUID.class))).thenReturn(1L);
        when(grantRepository.grant(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString(),
                any(UUID.class),
                isNull(),
                anyLong(),
                anyString())).thenAnswer(invocation -> "users:read".equals(invocation.getArgument(1)) ? 201L : 202L);
        when(permissionsResolver.hasPermission(any(UUID.class), anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> USER_ID.equals(invocation.getArgument(0)));

        Path snapshotPath = tempDirectory.resolve("phase2c-test-snapshot.json");
        DevelopmentProvisioningSnapshot snapshot = service.provisionUserVisibility(
                HOST, USER_ID, subordinateId, ADMIN_ID, snapshotPath);

        assertThat(snapshot.provisionedGrants()).extracting(DevelopmentProvisionedGrant::permissionCode)
                .containsExactlyInAnyOrder("users:read", "customer-access:read");
        assertThat(snapshot.provisionedGrants()).extracting(DevelopmentProvisionedGrant::auditEventId)
                .containsExactlyInAnyOrder(301L, 302L);
        assertThat(snapshot.provisionedGrants())
                .allSatisfy(grant -> {
                    assertThat(grant.scopeType()).isEqualTo("organization");
                    assertThat(grant.scopeId()).isEqualTo(ORGANIZATION_ID.toString());
                });
        assertThat(snapshot.customerId()).isNull();
        verify(identityService, never()).hasCustomerAssignment(any(UUID.class), anyString());
        verify(permissionsResolver, never())
                .hasPermission(any(UUID.class), eq("vehicles:read"), anyString(), anyString());

        when(grantRepository.findDirectGrants(USER_ID)).thenReturn(List.of(
                directGrant(201L, "users:read", "organization", ORGANIZATION_ID.toString()),
                directGrant(202L, "customer-access:read", "organization", ORGANIZATION_ID.toString())));
        when(jdbcTemplate.queryForObject(contains("select exists"), eq(Boolean.class), any(Object[].class)))
                .thenReturn(true);
        when(jdbcTemplate.queryForList(contains("from user_permission_grant"), eq(Long.class), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbcTemplate.update(contains("update permission_definition"), eq(false), anyString(), eq(false)))
                .thenReturn(1);

        DevelopmentPermissionProvisioningService.CleanupResult cleanup = service.cleanup(HOST, snapshot);

        assertThat(cleanup.grantsRevoked()).isEqualTo(2);
        assertThat(cleanup.catalogFlagsRestored()).isEqualTo(2);
        verify(grantRepository, times(2)).revoke(
                eq(USER_ID),
                org.mockito.ArgumentMatchers.anyLong(),
                eq(ADMIN_ID),
                eq(1L),
                anyString());
    }

    @Test
    void roleUpdateProvisioningUsesTheExactProvisionalDefinitionAndOrganizationGrant() {
        UUID subordinateId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
        environment.setProperty("authorization.development-provisioning.snapshot-directory", tempDirectory.toString());
        when(identityService.requireUserById(USER_ID.toString())).thenReturn(activeUser(USER_ID, "Manager"));
        when(identityService.requireUserById(subordinateId.toString()))
                .thenReturn(activeUser(subordinateId, "Subordinate"));
        when(identityService.requireUserById(ADMIN_ID.toString()))
                .thenReturn(activeUser(ADMIN_ID, "Administrator"));
        when(hierarchyService.relationship(USER_ID, subordinateId))
                .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        when(jdbcTemplate.query(
                contains("select lower(coalesce(role"),
                any(ResultSetExtractor.class),
                any(UUID.class)))
                .thenAnswer(invocation -> ADMIN_ID.equals(invocation.getArgument(2)) ? "admin" : "user");
        when(grantRepository.findCatalogDefinition("users:role:update")).thenReturn(Optional.of(
                new PermissionDefinition(
                        "users:role:update",
                        "users",
                        "role:update",
                        "Modify roles of authorized subordinate users",
                        true,
                        false)));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    if (sql.contains("select permission_code, resource_type")) {
                        return List.of(new PermissionDefinition(
                                "users:role:update",
                                "users",
                                "role:update",
                                "Modify roles of authorized subordinate users",
                                true,
                                false));
                    }
                    if (sql.contains("select direct_assignment_allowed, xmin")) {
                        return List.of(new DevelopmentPermissionProvisioningService.CatalogFlag(true, "tx-role"));
                    }
                    return List.of();
                });
        when(jdbcTemplate.queryForObject(contains("select count(*)"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbcTemplate.queryForObject(contains("select event_id"), eq(Long.class), any(Object[].class)))
                .thenReturn(303L);
        when(jdbcTemplate.update(contains("update permission_definition"), eq(true), anyString(), eq(true)))
                .thenReturn(1);
        when(grantRepository.findDirectGrants(any(UUID.class))).thenReturn(List.of());
        when(grantRepository.findStateVersion(any(UUID.class))).thenReturn(0L, 1L, 1L, 1L, 1L);
        when(grantRepository.grant(
                eq(USER_ID),
                eq("users:role:update"),
                eq("organization"),
                eq(ORGANIZATION_ID.toString()),
                eq(ADMIN_ID),
                isNull(),
                anyLong(),
                anyString())).thenReturn(203L);
        when(permissionsResolver.hasPermission(USER_ID, "users:role:update", "organization",
                ORGANIZATION_ID.toString()))
                .thenReturn(true);

        Path snapshotPath = tempDirectory.resolve("phase2d2-role-snapshot.json");
        DevelopmentProvisioningSnapshot snapshot = service.provisionUserRoleUpdate(
                HOST, USER_ID, subordinateId, ADMIN_ID, snapshotPath);

        verify(grantRepository).insertCatalogDefinitionIfAbsent(new PermissionDefinition(
                "users:role:update",
                "users",
                "role:update",
                "Modify roles of authorized subordinate users",
                true,
                false));
        verify(grantRepository).grant(
                eq(USER_ID),
                eq("users:role:update"),
                eq("organization"),
                eq(ORGANIZATION_ID.toString()),
                eq(ADMIN_ID),
                isNull(),
                anyLong(),
                anyString());
        assertThat(snapshot.provisionedGrants()).singleElement().satisfies(grant -> {
            assertThat(grant.permissionCode()).isEqualTo("users:role:update");
            assertThat(grant.scopeType()).isEqualTo("organization");
            assertThat(grant.scopeId()).isEqualTo(ORGANIZATION_ID.toString());
        });
        assertThat(snapshot.originalAssignmentFlags()).containsEntry("users:role:update", false);
    }

    @Test
    void cleanupRevokesOnlyAuditedProvisionedGrantAndRestoresOriginalCatalogFlag() {
        List<DirectPermissionGrant> grants = List.of(
                directGrant(91L, "users:read", "organization", ORGANIZATION_ID.toString()),
                directGrant(92L, "customer-access:read", "organization", ORGANIZATION_ID.toString()),
                directGrant(93L, "customers:read", "customer", "CUSTOMER-1"),
                directGrant(94L, "vehicles:read", "customer", "CUSTOMER-1"),
                directGrant(95L, "vehicles:upload", "customer", "CUSTOMER-1"));
        when(grantRepository.findDirectGrants(USER_ID)).thenReturn(grants);
        when(grantRepository.findStateVersion(USER_ID)).thenReturn(3L);
        when(grantRepository.findCatalogDefinition(anyString())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            return Optional.of(new PermissionDefinition(code, "resource", "read", code, true, true));
        });
        when(jdbcTemplate.query(
                contains("select direct_assignment_allowed, xmin"),
                any(RowMapper.class),
                any(Object[].class)))
                .thenReturn(List.of(new DevelopmentPermissionProvisioningService.CatalogFlag(true, "tx-42")));
        when(jdbcTemplate.queryForList(
                contains("from user_permission_grant"),
                eq(Long.class),
                any(Object[].class)))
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
                        "vehicles:upload", false),
                Map.of(
                        "users:read", "tx-42",
                        "customer-access:read", "tx-42",
                        "customers:read", "tx-42",
                        "vehicles:read", "tx-42",
                        "vehicles:upload", "tx-42"),
                List.of(),
                0L,
                List.of(),
                List.of(
                        new DevelopmentProvisionedGrant(USER_ID, 91L, "users:read", "organization",
                                ORGANIZATION_ID.toString(), 1L),
                        new DevelopmentProvisionedGrant(USER_ID, 92L, "customer-access:read", "organization",
                                ORGANIZATION_ID.toString(), 2L),
                        new DevelopmentProvisionedGrant(USER_ID, 93L, "customers:read", "customer", "CUSTOMER-1", 3L),
                        new DevelopmentProvisionedGrant(USER_ID, 94L, "vehicles:read", "customer", "CUSTOMER-1", 4L),
                        new DevelopmentProvisionedGrant(USER_ID, 95L, "vehicles:upload", "customer", "CUSTOMER-1",
                                5L)));

        DevelopmentPermissionProvisioningService.CleanupResult result = service.cleanup(HOST, snapshot);

        assertThat(result.grantsRevoked()).isEqualTo(5);
        assertThat(result.catalogFlagsRestored()).isEqualTo(5);
        verify(grantRepository).revoke(
                USER_ID,
                91L,
                ADMIN_ID,
                3L,
                "Revoke controlled CVPDS-1620 Phase 2B development grant");
        verify(grantRepository, times(5)).revoke(
                eq(USER_ID),
                org.mockito.ArgumentMatchers.anyLong(),
                eq(ADMIN_ID),
                eq(3L),
                anyString());
        verify(jdbcTemplate, times(5)).update(
                contains("update permission_definition"),
                eq(false),
                anyString(),
                eq(false));
    }

    @Test
    void demoProfilePlanSeparatesAdministratorManagerOperatorAndRestrictedAccess() {
        UUID aliceId = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID bobId = UUID.fromString("10000000-0000-0000-0000-000000000002");
        UUID evaId = UUID.fromString("10000000-0000-0000-0000-000000000003");
        UUID jadeId = UUID.fromString("10000000-0000-0000-0000-000000000004");

        List<DevelopmentPermissionProvisioningService.ProfileGrantSpec> plan =
            DevelopmentPermissionProvisioningService.buildDemoProfileGrantPlan(
                aliceId,
                bobId,
                evaId,
                jadeId,
                ORGANIZATION_ID,
                Map.of(
                    aliceId, List.of("CUST-A", "CUST-B"),
                    bobId, List.of("CUST-A"),
                    evaId, List.of("CUST-B"),
                    jadeId, List.of()
                )
            );

        assertThat(plan).anySatisfy(grant -> {
            assertThat(grant.userId()).isEqualTo(aliceId);
            assertThat(grant.permissionCode()).isEqualTo("users:manager:update");
            assertThat(grant.scopeType()).isEqualTo("organization");
            assertThat(grant.scopeId()).isEqualTo(ORGANIZATION_ID.toString());
        });
        assertThat(plan).anySatisfy(grant -> {
            assertThat(grant.userId()).isEqualTo(bobId);
            assertThat(grant.permissionCode()).isEqualTo("vehicles:upload");
            assertThat(grant.scopeId()).isEqualTo("CUST-A");
        });
        assertThat(plan).anySatisfy(grant -> {
            assertThat(grant.userId()).isEqualTo(evaId);
            assertThat(grant.permissionCode()).isEqualTo("customer-access:update");
            assertThat(grant.scopeType()).isEqualTo("organization");
        });
        assertThat(plan.stream().filter(grant -> evaId.equals(grant.userId())))
            .extracting(DevelopmentPermissionProvisioningService.ProfileGrantSpec::permissionCode)
            .doesNotContain("vehicles:upload");
        assertThat(plan.stream().filter(grant -> jadeId.equals(grant.userId())))
            .extracting(DevelopmentPermissionProvisioningService.ProfileGrantSpec::permissionCode)
            .containsExactlyInAnyOrder("dashboard:view", "profile:read", "products:read");
        assertThat(plan).doesNotHaveDuplicates();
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
                true);
    }

    private com.mockdashboard.backend.identity.DbAppUser activeUser(UUID userId, String name) {
        return new com.mockdashboard.backend.identity.DbAppUser(
                userId, ORGANIZATION_ID, name, null, "ACTIVE");
    }
}
