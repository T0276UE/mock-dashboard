package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.resolver.EffectivePermission;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.authorization.resolver.PostgresEffectivePermissionsResolver;
import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.IdentityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "spring.flyway.enabled=false")
@ActiveProfiles("postgres")
@Transactional
@EnabledIfSystemProperty(named = "aida.permission.database.target", matches = "designated-development")
class PermissionGrantPostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PermissionGrantRepository permissionGrantRepository;

    @Autowired
    private EffectivePermissionsResolver effectivePermissionsResolver;

    @Autowired
    private IdentityRepository identityRepository;

    @Value("${EXPECTED_NEON_TEST_HOST:}")
    private String expectedTestHost;

    @Test
    void grantRevokeVersionAndAuditAreAtomicAndRepeatable() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);

        long grantId = permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            "integration test"
        );

        assertThat(grantId).isPositive();
        assertThat(permissionGrantRepository.findStateVersion(fixture.targetUserId())).isEqualTo(1L);
        assertThat(permissionGrantRepository.findDirectGrants(fixture.targetUserId()))
            .singleElement()
            .satisfies(grant -> {
                assertThat(grant.permissionCode()).isEqualTo(fixture.permissionCode());
                assertThat(grant.isEffectiveAt(Instant.now())).isTrue();
            });

        permissionGrantRepository.revoke(fixture.targetUserId(), grantId, fixture.actorUserId(), 1L, "integration test");

        assertThat(permissionGrantRepository.findStateVersion(fixture.targetUserId())).isEqualTo(2L);
        assertThat(permissionGrantRepository.findDirectGrants(fixture.targetUserId()).get(0).revokedAt())
            .isNotNull();
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where grant_id = ?",
            Integer.class,
            grantId
        )).isEqualTo(2);

        long replacementGrantId = permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            2L,
            "regrant after revocation"
        );
        assertThat(replacementGrantId).isNotEqualTo(grantId);
        assertThat(permissionGrantRepository.findStateVersion(fixture.targetUserId())).isEqualTo(3L);
    }

    @Test
    void customerAssignmentUpdatePermissionUsesAnIsolatedOrganizationGrantFixture() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        jdbcTemplate.update("""
            insert into permission_definition (
                permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            ) values (
                'customer-access:update', 'customer-access', 'update',
                'Modify customer assignments of authorized subordinates', true, true
            )
            on conflict (permission_code) do nothing
            """);

        long grantId = permissionGrantRepository.grant(
            fixture.actorUserId(),
            "customer-access:update",
            "organization",
            fixture.organizationId().toString(),
            fixture.actorUserId(),
            null,
            0L,
            "Isolated Phase 2D.1 test fixture"
        );

        assertThat(grantId).isPositive();
        assertThat(effectivePermissionsResolver.hasPermission(
            fixture.actorUserId(),
            "customer-access:update",
            "organization",
            fixture.organizationId().toString()
        )).isTrue();
        assertThat(effectivePermissionsResolver.hasPermission(
            fixture.actorUserId(),
            "customer-access:update",
            "customer",
            fixture.customerId()
        )).isFalse();
    }

    @Test
    void customerAssignmentReplacementPreservesRowsOutsideTheChangeSet() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        String customerA = "CUST-A-" + UUID.randomUUID();
        String customerB = "CUST-B-" + UUID.randomUUID();
        String customerC = "CUST-C-" + UUID.randomUUID();
        assignCustomer(fixture.targetUserId(), customerA, fixture.actorUserId());
        assignCustomer(fixture.targetUserId(), customerC, fixture.actorUserId());

        identityRepository.replaceCustomerAccessForUser(
            fixture.targetUserId(),
            List.of(customerA, customerB, customerC),
            fixture.actorUserId()
        );

        assertThat(identityRepository.findCustomerIdsForUser(fixture.targetUserId()))
            .containsExactly(customerA, customerB, customerC);
        assertThat(jdbcTemplate.queryForObject(
            "select granted_by from customer_access where user_id = ? and customer_id = ?",
            UUID.class,
            fixture.targetUserId(),
            customerC
        )).isEqualTo(fixture.actorUserId());

        identityRepository.replaceCustomerAccessForUser(
            fixture.targetUserId(),
            List.of(customerA, customerC),
            fixture.actorUserId()
        );
        assertThat(identityRepository.findCustomerIdsForUser(fixture.targetUserId()))
            .containsExactly(customerA, customerC);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from user_permission_grant where user_id = ?",
            Integer.class,
            fixture.targetUserId()
        )).isZero();
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where target_user_id = ?",
            Integer.class,
            fixture.targetUserId()
        )).isZero();
    }

    @Test
    void rolePersistenceDoesNotChangePermissionGrantsCustomerAssignmentsOrTheirAudit() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        jdbcTemplate.update("""
            insert into permission_definition (
                permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            ) values (
                'users:role:update', 'users', 'role:update',
                'Modify roles of authorized subordinate users', true, true
            )
            on conflict (permission_code) do nothing
            """);
        PermissionDefinition persistedDefinition = jdbcTemplate.queryForObject("""
            select permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            from permission_definition
            where permission_code = 'users:role:update'
            """,
            (rs, rowNum) -> new PermissionDefinition(
                rs.getString("permission_code"),
                rs.getString("resource_type"),
                rs.getString("action"),
                rs.getString("description"),
                rs.getBoolean("is_active"),
                rs.getBoolean("direct_assignment_allowed")
            )
        );
        assertThat(persistedDefinition).isEqualTo(new PermissionDefinition(
            "users:role:update",
            "users",
            "role:update",
            "Modify roles of authorized subordinate users",
            true,
            true
        ));

        jdbcTemplate.update(
            "update permission_definition set direct_assignment_allowed = true where permission_code = ?",
            "users:role:update"
        );
        permissionGrantRepository.grant(
            fixture.actorUserId(),
            "users:role:update",
            "organization",
            fixture.organizationId().toString(),
            fixture.actorUserId(),
            null,
            0L,
            "Isolated role update integration fixture"
        );
        String customerId = "ROLE-IT-" + UUID.randomUUID();
        assignCustomer(fixture.targetUserId(), customerId, fixture.actorUserId());
        identityRepository.updateUserRole(fixture.targetUserId(), "admin");
        long actorStateVersion = permissionGrantRepository.findStateVersion(fixture.actorUserId());
        long auditEventCount = jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where target_user_id = ?",
            Long.class,
            fixture.actorUserId()
        );

        identityRepository.updateUserRole(fixture.targetUserId(), "user");

        assertThat(identityServiceRole(fixture.targetUserId())).isEqualTo("user");
        assertThat(permissionGrantRepository.findStateVersion(fixture.actorUserId()))
            .isEqualTo(actorStateVersion);
        assertThat(permissionGrantRepository.findDirectGrants(fixture.actorUserId()))
            .filteredOn(grant -> "users:role:update".equals(grant.permissionCode()))
            .hasSize(1);
        assertThat(identityRepository.findCustomerIdsForUser(fixture.targetUserId()))
            .containsExactly(customerId);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where target_user_id = ?",
            Long.class,
            fixture.actorUserId()
        )).isEqualTo(auditEventCount);
    }

    private String identityServiceRole(UUID userId) {
        return jdbcTemplate.queryForObject(
            "select role from user_roles where userid = ?",
            String.class,
            userId
        );
    }

    @Test
    void duplicateUnrevokedGrantIsRejected() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);

        permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            null
        );

        assertThatThrownBy(() -> permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            1L,
            null
        )).hasMessageContaining("duplicate");
    }

    @Test
    void staleExpectedVersionPreventsPostgresGrantAndAuditWrites() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);

        permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            null
        );

        assertThatThrownBy(() -> permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            null
        )).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(permissionGrantRepository.findStateVersion(fixture.targetUserId())).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from user_permission_grant where user_id = ?",
            Integer.class,
            fixture.targetUserId()
        )).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where target_user_id = ?",
            Integer.class,
            fixture.targetUserId()
        )).isEqualTo(1);
    }

    @Test
    void expiredUnrevokedGrantIsAuditedAndReissuedAtomically() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);
        jdbcTemplate.update("""
            insert into user_permission_grant (
                user_id, organization_id, permission_code, scope_type, scope_id,
                granted_by_user_id, granted_at, expires_at
            ) values (?, ?, ?, 'customer', ?, ?, now() - interval '2 days', now() - interval '1 day')
            """,
            fixture.targetUserId(),
            fixture.organizationId(),
            fixture.permissionCode(),
            fixture.customerId(),
            fixture.actorUserId()
        );

        long replacementId = permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            "reissue"
        );

        assertThat(replacementId).isPositive();
        assertThat(permissionGrantRepository.findStateVersion(fixture.targetUserId())).isEqualTo(2L);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from permission_audit_event where target_user_id = ? and operation = 'REVOKE'",
            Integer.class,
            fixture.targetUserId()
        )).isEqualTo(1);
        assertThat(permissionGrantRepository.findDirectGrants(fixture.targetUserId()))
            .filteredOn(grant -> grant.grantId() == replacementId)
            .singleElement()
            .satisfies(grant -> assertThat(grant.isEffectiveAt(Instant.now())).isTrue());
    }

    @Test
    void resolvesGlobalSelfOrganizationAndCustomerScopesIndependently() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);
        String globalCode = fixture.permissionCode() + ":global";
        String selfCode = fixture.permissionCode() + ":self";
        String organizationCode = fixture.permissionCode() + ":organization";
        insertDefinition(globalCode, UUID.randomUUID().toString().replace("-", ""));
        insertDefinition(selfCode, UUID.randomUUID().toString().replace("-", ""));
        insertDefinition(organizationCode, UUID.randomUUID().toString().replace("-", ""));

        permissionGrantRepository.grant(
            fixture.targetUserId(), globalCode, "global", null, fixture.actorUserId(), null, 0L, null
        );
        permissionGrantRepository.grant(
            fixture.targetUserId(), selfCode, "self", null, fixture.actorUserId(), null, 1L, null
        );
        permissionGrantRepository.grant(
            fixture.targetUserId(), organizationCode, "organization", fixture.organizationId().toString(),
            fixture.actorUserId(), null, 2L, null
        );
        permissionGrantRepository.grant(
            fixture.targetUserId(), fixture.permissionCode(), "customer", fixture.customerId(),
            fixture.actorUserId(), null, 3L, null
        );

        var resolver = new PostgresEffectivePermissionsResolver(
            new IdentityService(identityRepository, new ObjectMapper()),
            permissionGrantRepository
        );
        assertThat(resolver.resolve(fixture.targetUserId()).permissions()).containsExactly(
            new EffectivePermission(fixture.permissionCode(), "customer", fixture.customerId()),
            new EffectivePermission(globalCode, "global", null),
            new EffectivePermission(organizationCode, "organization", fixture.organizationId().toString()),
            new EffectivePermission(selfCode, "self", null)
        );
        assertThat(resolver.hasPermission(fixture.targetUserId(), globalCode, "global", null)).isTrue();
        assertThat(resolver.hasPermission(
            fixture.targetUserId(), selfCode, "self", fixture.targetUserId().toString()
        )).isTrue();
        assertThat(resolver.hasPermission(
            fixture.targetUserId(), organizationCode, "organization", fixture.organizationId().toString()
        )).isTrue();
        assertThat(resolver.hasPermission(
            fixture.targetUserId(), organizationCode, "organization", UUID.randomUUID().toString()
        )).isFalse();
    }

    @Test
    void customerGrantRequiresAnExistingAssignmentAndOrganizationScopeMustMatch() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assertThatThrownBy(() -> permissionGrantRepository.grant(
            fixture.targetUserId(), fixture.permissionCode(), "customer", fixture.customerId(),
            fixture.actorUserId(), null, 0L, null
        )).hasMessageContaining("customer assignments");

        assertThatThrownBy(() -> permissionGrantRepository.grant(
            fixture.targetUserId(), fixture.permissionCode(), "organization", UUID.randomUUID().toString(),
            fixture.actorUserId(), null, 0L, null
        )).hasMessageContaining("target user's organization");
    }

    @Test
    void undefinedPermissionCannotBeGranted() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);

        assertThatThrownBy(() -> permissionGrantRepository.grant(
            fixture.targetUserId(),
            "unknown:" + UUID.randomUUID().toString().replace("-", ""),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            null
        )).hasMessageContaining("missing");
    }

    @Test
    void unknownUuidForeignKeysAreRejected() throws SQLException {
        verifyTestBranchBeforeWrites();
        UUID missingUserId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update("""
            insert into user_permission_state (user_id, version)
            values (?, 0)
            """, missingUserId)).hasMessageContaining("user_permission_state");
    }

    @Test
    void resolverRejectsExpiredInactiveRevokedAndUnassignedCustomerGrants() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        String expiredCode = fixture.permissionCode() + ":expired";
        String inactiveCode = fixture.permissionCode() + ":inactive";
        String revokedCode = fixture.permissionCode() + ":revoked";
        String unassignedCode = fixture.permissionCode() + ":unassigned";
        insertDefinition(expiredCode, "expired");
        insertDefinition(inactiveCode, "inactive");
        insertDefinition(revokedCode, "revoked");
        insertDefinition(unassignedCode, "unassigned");
        jdbcTemplate.update(
            "insert into customer_access (user_id, customer_id, granted_by) values (?, ?, ?)",
            fixture.targetUserId(),
            fixture.customerId(),
            fixture.actorUserId()
        );

        permissionGrantRepository.grant(
            fixture.targetUserId(), fixture.permissionCode(), "customer", fixture.customerId(),
            fixture.actorUserId(), null, 0L, null
        );
        long revokedGrant = permissionGrantRepository.grant(
            fixture.targetUserId(), revokedCode, "customer", fixture.customerId(),
            fixture.actorUserId(), null, 1L, null
        );
        permissionGrantRepository.revoke(fixture.targetUserId(), revokedGrant, fixture.actorUserId(), 2L, null);
        jdbcTemplate.update(
            """
            insert into user_permission_grant (
                user_id, organization_id, permission_code, scope_type, scope_id, granted_by_user_id
            ) values (?, ?, ?, 'customer', 'UNASSIGNED-CUSTOMER', ?)
            """,
            fixture.targetUserId(),
            fixture.organizationId(),
            unassignedCode,
            fixture.actorUserId()
        );
        jdbcTemplate.update(
            """
            insert into user_permission_grant (
                user_id, organization_id, permission_code, scope_type, scope_id,
                granted_by_user_id, granted_at, expires_at
            ) values (?, ?, ?, 'customer', ?, ?, now() - interval '2 days', now() - interval '1 day')
            """,
            fixture.targetUserId(),
            fixture.organizationId(),
            expiredCode,
            fixture.customerId(),
            fixture.actorUserId()
        );
        jdbcTemplate.update(
            "update permission_definition set is_active = false where permission_code = ?",
            inactiveCode
        );
        jdbcTemplate.update(
            """
            insert into user_permission_grant (
                user_id, organization_id, permission_code, scope_type, scope_id, granted_by_user_id
            ) values (?, ?, ?, 'customer', ?, ?)
            """,
            fixture.targetUserId(),
            fixture.organizationId(),
            inactiveCode,
            fixture.customerId(),
            fixture.actorUserId()
        );

        var identityService = new IdentityService(identityRepository, new ObjectMapper());
        var resolver = new PostgresEffectivePermissionsResolver(identityService, permissionGrantRepository);

        assertThat(resolver.resolve(fixture.targetUserId()).permissions())
            .containsExactly(new EffectivePermission(fixture.permissionCode(), "customer", fixture.customerId()));
    }

    @Test
    void removingCustomerAssignmentImmediatelyRemovesEffectivePermission() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);
        permissionGrantRepository.grant(
            fixture.targetUserId(),
            fixture.permissionCode(),
            "customer",
            fixture.customerId(),
            fixture.actorUserId(),
            null,
            0L,
            null
        );
        var resolver = new PostgresEffectivePermissionsResolver(
            new IdentityService(identityRepository, new ObjectMapper()),
            permissionGrantRepository
        );
        assertThat(resolver.resolve(fixture.targetUserId()).permissions())
            .containsExactly(new EffectivePermission(fixture.permissionCode(), "customer", fixture.customerId()));

        jdbcTemplate.update(
            "delete from customer_access where user_id = ? and customer_id = ?",
            fixture.targetUserId(),
            fixture.customerId()
        );

        assertThat(resolver.resolve(fixture.targetUserId()).permissions()).isEmpty();
    }

    @Test
    void inactiveUserDoesNotResolveDirectPermissions() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        jdbcTemplate.update(
            "update app_user set status = 'INACTIVE' where id = ?",
            fixture.targetUserId()
        );
        var resolver = new PostgresEffectivePermissionsResolver(
            new IdentityService(identityRepository, new ObjectMapper()),
            permissionGrantRepository
        );

        assertThatThrownBy(() -> resolver.resolve(fixture.targetUserId()))
            .hasMessageContaining("User profile is inactive");
    }

    @Test
    void roleMembershipDoesNotCreatePermissionsAndAuditCannotBeChanged() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        jdbcTemplate.update(
            "insert into user_roles (userid, role) values (?, 'admin')",
            fixture.targetUserId()
        );
        var identityService = new IdentityService(identityRepository, new ObjectMapper());
        var resolver = new PostgresEffectivePermissionsResolver(identityService, permissionGrantRepository);
        assertThat(resolver.resolve(fixture.targetUserId()).permissions()).isEmpty();

        assignCustomer(fixture);
        long grantId = permissionGrantRepository.grant(
            fixture.targetUserId(), fixture.permissionCode(), "customer", fixture.customerId(),
            fixture.actorUserId(), null, 0L, null
        );

        permissionGrantRepository.revoke(fixture.targetUserId(), grantId, fixture.actorUserId(), 1L, null);
        assertThat(resolver.resolve(fixture.targetUserId()).permissions()).isEmpty();
        assertThatThrownBy(() -> jdbcTemplate.update(
            "update permission_audit_event set reason = 'tampered' where grant_id = ?",
            grantId
        )).hasMessageContaining("permission_audit_event is append-only");
    }

    @Test
    void auditEventsCannotBeDeleted() throws SQLException {
        verifyTestBranchBeforeWrites();
        Fixture fixture = createFixture();
        assignCustomer(fixture);
        long grantId = permissionGrantRepository.grant(
        fixture.targetUserId(), fixture.permissionCode(), "customer", fixture.customerId(),
        fixture.actorUserId(), null, 0L, null
        );

        assertThatThrownBy(() -> jdbcTemplate.update(
        "delete from permission_audit_event where grant_id = ?",
        grantId
        )).hasMessageContaining("permission_audit_event is append-only");
    }

    @Test
    void auditEventsCannotBeTruncated() throws SQLException {
        verifyTestBranchBeforeWrites();

        assertThatThrownBy(() -> jdbcTemplate.execute("truncate table permission_audit_event"))
        .hasMessageContaining("permission_audit_event is append-only");
    }

    private void verifyTestBranchBeforeWrites() throws SQLException {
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
        for (int version = 1; version <= 8; version++) {
            assertThat(jdbcTemplate.queryForObject(
                "select exists (select 1 from flyway_schema_history where version = ? and success)",
                Boolean.class,
                Integer.toString(version)
            )).isTrue();
        }
        assertThat(jdbcTemplate.queryForObject(
            "select data_type from information_schema.columns where table_schema = 'public' and table_name = 'app_user' and column_name = 'id'",
            String.class
        )).isEqualTo("uuid");
        assertThat(jdbcTemplate.queryForObject(
            "select to_regclass('public.permission_definition') is not null",
            Boolean.class
        )).isTrue();
        for (String table : List.of(
            "user_permission_state",
            "user_permission_grant",
            "permission_audit_event"
        )) {
            assertThat(jdbcTemplate.queryForObject(
                "select to_regclass('public.' || ?) is not null",
                Boolean.class,
                table
            )).isTrue();
        }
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

    private void assignCustomer(Fixture fixture) {
        assignCustomer(fixture.targetUserId(), fixture.customerId(), fixture.actorUserId());
    }

    private void assignCustomer(UUID userId, String customerId, UUID grantedBy) {
        jdbcTemplate.update(
            """
            insert into customer_access (user_id, customer_id, granted_by)
            values (?, ?, ?)
            on conflict (user_id, customer_id) do nothing
            """,
            userId,
            customerId,
            grantedBy
        );
    }

    private Fixture createFixture() {
        UUID organizationId = UUID.randomUUID();
        UUID actorUserId = UUID.randomUUID();
        UUID targetUserId = UUID.randomUUID();
        String customerId = "IT-" + UUID.randomUUID();
        String permissionCode = "it:" + UUID.randomUUID().toString().replace("-", "");

        jdbcTemplate.update("insert into organization (id, name) values (?, ?)", organizationId, "Permission integration test");
        jdbcTemplate.update(
            "insert into app_user (id, organization_id, display_name, status) values (?, ?, ?, 'ACTIVE')",
            actorUserId,
            organizationId,
            "Permission integration actor"
        );
        jdbcTemplate.update(
            "insert into app_user (id, organization_id, display_name, status) values (?, ?, ?, 'ACTIVE')",
            targetUserId,
            organizationId,
            "Permission integration target"
        );
        insertDefinition(permissionCode, UUID.randomUUID().toString().replace("-", ""));
        return new Fixture(organizationId, actorUserId, targetUserId, customerId, permissionCode);
    }

    private void insertDefinition(String permissionCode, String resourceType) {
        jdbcTemplate.update("""
            insert into permission_definition (
                permission_code, resource_type, action, description, direct_assignment_allowed
            ) values (?, ?, 'read', 'Integration-only fixture', true)
            """,
            permissionCode,
            resourceType
        );
    }

    private record Fixture(
        UUID organizationId,
        UUID actorUserId,
        UUID targetUserId,
        String customerId,
        String permissionCode
    ) {
    }
}
