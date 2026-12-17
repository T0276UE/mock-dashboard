package com.mockdashboard.backend.authorization;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import com.mockdashboard.backend.authorization.development.DevelopmentPermissionAuditSnapshot;
import com.mockdashboard.backend.authorization.development.DevelopmentProvisionedGrant;
import com.mockdashboard.backend.authorization.development.DevelopmentProvisioningSnapshot;
import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;

import tools.jackson.databind.ObjectMapper;

@Service
@Profile("postgres & development-auth & !production")
@ConditionalOnProperty(prefix = "authorization.development-provisioning", name = "enabled", havingValue = "true")
public class DevelopmentPermissionProvisioningService {

        private static final Profiles DEVELOPMENT_PROVISIONING = Profiles
                        .of("postgres & development-auth & !production");
        private static final String REASON = "Controlled CVPDS-1620 Phase 2B development provisioning";
        private static final List<String> SELECTED_PERMISSIONS = List.of(
                        "users:read",
                        "customer-access:read",
                        "customers:read",
                        "vehicles:read",
                        "vehicles:upload");
        private static final List<String> USER_VISIBILITY_PERMISSIONS = List.of(
                        "users:read",
                        "customer-access:read");
        private static final String CUSTOMER_ASSIGNMENT_WRITE_PERMISSION = "customer-access:update";
        private static final String USER_ROLE_UPDATE_PERMISSION = "users:role:update";
        private static final String USER_MANAGER_UPDATE_PERMISSION = "users:manager:update";
        private static final List<String> CUSTOMER_ASSIGNMENT_WRITE_PERMISSIONS = List
                        .of(CUSTOMER_ASSIGNMENT_WRITE_PERMISSION);
        private static final List<String> USER_ROLE_UPDATE_PERMISSIONS = List.of(USER_ROLE_UPDATE_PERMISSION);
        private static final List<String> USER_MANAGER_UPDATE_PERMISSIONS = List.of(USER_MANAGER_UPDATE_PERMISSION);
        private static final Set<String> ORGANIZATION_SCOPED_PERMISSIONS = Set.of(
                        "users:read",
                        "customer-access:read",
                        CUSTOMER_ASSIGNMENT_WRITE_PERMISSION,
                        USER_ROLE_UPDATE_PERMISSION,
                        USER_MANAGER_UPDATE_PERMISSION);
        private static final Set<String> ALLOWED_PROVISIONED_PERMISSIONS = java.util.stream.Stream.concat(
                        java.util.stream.Stream.concat(
                                        SELECTED_PERMISSIONS.stream(),
                                        CUSTOMER_ASSIGNMENT_WRITE_PERMISSIONS.stream()),
                        java.util.stream.Stream.concat(
                                        USER_ROLE_UPDATE_PERMISSIONS.stream(),
                                        USER_MANAGER_UPDATE_PERMISSIONS.stream()))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());

        private final DataSource dataSource;
        private final JdbcTemplate jdbcTemplate;
        private final PermissionGrantRepository grantRepository;
        private final EffectivePermissionsResolver permissionsResolver;
        private final IdentityService identityService;
        private final UserHierarchyService hierarchyService;
        private final ObjectMapper objectMapper;
        private final Environment environment;
        private final ApplicationContext applicationContext;

        public DevelopmentPermissionProvisioningService(
                        DataSource dataSource,
                        JdbcTemplate jdbcTemplate,
                        PermissionGrantRepository grantRepository,
                        EffectivePermissionsResolver permissionsResolver,
                        IdentityService identityService,
                        UserHierarchyService hierarchyService,
                        ObjectMapper objectMapper,
                        Environment environment,
                        ApplicationContext applicationContext) {
                this.dataSource = dataSource;
                this.jdbcTemplate = jdbcTemplate;
                this.grantRepository = grantRepository;
                this.permissionsResolver = permissionsResolver;
                this.identityService = identityService;
                this.hierarchyService = hierarchyService;
                this.objectMapper = objectMapper;
                this.environment = environment;
                this.applicationContext = applicationContext;
        }

        public DatabaseTarget confirmTarget(String expectedHost) {
                requireDevelopmentExecution();
                if (expectedHost == null || expectedHost.isBlank()) {
                        throw new IllegalStateException(
                                        "EXPECTED_NEON_TEST_HOST must be set before development provisioning.");
                }
                Connection connection = DataSourceUtils.getConnection(dataSource);
                try {
                        String actualHost = connection.getMetaData().getURL().replaceFirst("^jdbc:postgresql://", "");
                        actualHost = actualHost.substring(0, actualHost.indexOf('/')).split(":", 2)[0];
                        String database = jdbcTemplate.queryForObject("select current_database()", String.class);
                        String schema = jdbcTemplate.queryForObject("select current_schema()", String.class);
                        Boolean server_side_ssl = jdbcTemplate.queryForObject(
                                        "select ssl from pg_stat_ssl where pid = pg_backend_pid()",
                                        Boolean.class);
                        String configuredUrl = connection.getMetaData().getURL();

                        int queryIndex = configuredUrl.indexOf('?');
                        String[] options = queryIndex >= 0
                                        ? configuredUrl.substring(queryIndex + 1)
                                                        .split("&", -1)
                                        : new String[0];
                        Set<String> requiredOptions = Set.of(
                                        "sslmode=verify-full",
                                        "channelBinding=require",
                                        "sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory",
                                        "gssEncMode=disable");
                        boolean secureConnectionPolicy = options.length == requiredOptions.size()
                                        && Set.copyOf(Arrays.asList(options))
                                                        .equals(requiredOptions);
                        System.out.println(
                                        "Client security policy matches: "
                                                        + secureConnectionPolicy);
                        Set<String> actualOptions = Set.copyOf(Arrays.asList(options));
                        System.out.println("=== TARGET VALIDATION ===");
                        System.out.println("Host matches: "
                                        + expectedHost.equalsIgnoreCase(actualHost));
                        System.out.println("Direct connection: "
                                        + !actualHost.toLowerCase(Locale.ROOT).contains("-pooler"));
                        System.out.println("Database matches: "
                                        + "neondb".equals(database));
                        System.out.println("Schema matches: "
                                        + "public".equals(schema));
                        System.out.println("SSL verify-full: "
                                        + actualOptions.contains("sslmode=verify-full"));
                        System.out.println("Channel binding: "
                                        + actualOptions.contains("channelBinding=require"));
                        System.out.println("SSL factory: "
                                        + actualOptions.contains(
                                                        "sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"));
                        System.out.println("GSS encryption disabled: "
                                        + actualOptions.contains("gssEncMode=disable"));
                        System.out.println("Expected option count: "
                                        + requiredOptions.size());
                        System.out.println("Actual option count: "
                                        + options.length);
                        System.out.println("Secure connection policy: "
                                        + secureConnectionPolicy);

                        if (!expectedHost.equalsIgnoreCase(actualHost)
                                        || actualHost.toLowerCase(Locale.ROOT).contains("-pooler")
                                        || !"neondb".equals(database)
                                        || !"public".equals(schema)
                                        || !secureConnectionPolicy) {
                                throw new IllegalStateException(
                                                "Development database target check failed: "
                                                                + "expected the designated direct Neon test branch, "
                                                                + "neondb/public, verified TLS and channel binding.");
                        }
                        return new DatabaseTarget(
                                        actualHost,
                                        database,
                                        schema,
                                        secureConnectionPolicy,
                                        secureConnectionPolicy);
                } catch (SQLException exception) {
                        throw new IllegalStateException("Development database target could not be verified.",
                                        exception);
                } finally {
                        DataSourceUtils.releaseConnection(connection, dataSource);
                }
        }

        public List<DevelopmentIdentityCandidate> listCandidates() {
                requireDevelopmentExecution();
                return jdbcTemplate.query(
                                """
                                                select u.id, u.organization_id, lower(coalesce(r.role, 'user')) as role,
                                                       coalesce(array_agg(distinct ca.customer_id) filter (where ca.customer_id is not null), '{}') as customer_ids
                                                from app_user u
                                                left join user_roles r on r.userid = u.id
                                                left join customer_access ca on ca.user_id = u.id
                                                where u.status = 'ACTIVE'
                                                group by u.id, u.organization_id, r.role
                                                order by u.organization_id, role, u.id
                                                """,
                                (rs, rowNum) -> new DevelopmentIdentityCandidate(
                                                rs.getObject("id", UUID.class),
                                                rs.getObject("organization_id", UUID.class),
                                                rs.getString("role"),
                                                List.of((String[]) rs.getArray("customer_ids").getArray())));
        }

        @Transactional(rollbackFor = Exception.class)
        public DevelopmentProvisioningSnapshot provision(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        String customerId,
                        Path snapshotPath) {
                return provision(
                                expectedHost,
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                customerId,
                                snapshotPath,
                                SELECTED_PERMISSIONS);
        }

        @Transactional(rollbackFor = Exception.class)
        public DevelopmentProvisioningSnapshot provisionUserVisibility(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        Path snapshotPath) {
                return provision(
                                expectedHost,
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                null,
                                snapshotPath,
                                USER_VISIBILITY_PERMISSIONS);
        }

        @Transactional(rollbackFor = Exception.class)
        public DevelopmentProvisioningSnapshot provisionCustomerAssignmentWrite(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        Path snapshotPath) {
                requireDevelopmentExecution();
                requireSnapshotPath(snapshotPath);
                confirmTarget(expectedHost);
                PermissionDefinition definition = new PermissionDefinition(
                                CUSTOMER_ASSIGNMENT_WRITE_PERMISSION,
                                "customer-access",
                                "update",
                                "Modify customer assignments of authorized subordinates",
                                true,
                                false);
                grantRepository.insertCatalogDefinitionIfAbsent(definition);
                PermissionDefinition persistedDefinition = grantRepository
                                .findCatalogDefinition(CUSTOMER_ASSIGNMENT_WRITE_PERMISSION)
                                .orElseThrow(() -> new IllegalStateException(
                                                "The provisional customer assignment permission could not be provisioned."));
                if (!definition.equals(persistedDefinition)) {
                        throw new IllegalStateException(
                                        "The provisional customer assignment permission conflicts with the persisted catalog definition.");
                }

                return provision(
                                expectedHost,
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                null,
                                snapshotPath,
                                CUSTOMER_ASSIGNMENT_WRITE_PERMISSIONS);
        }

        @Transactional(rollbackFor = Exception.class)
        public DevelopmentProvisioningSnapshot provisionUserRoleUpdate(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        Path snapshotPath) {
                requireDevelopmentExecution();
                requireSnapshotPath(snapshotPath);
                confirmTarget(expectedHost);
                PermissionDefinition definition = new PermissionDefinition(
                                USER_ROLE_UPDATE_PERMISSION,
                                "users",
                                "role:update",
                                "Modify roles of authorized subordinate users",
                                true,
                                false);
                grantRepository.insertCatalogDefinitionIfAbsent(definition);
                PermissionDefinition persistedDefinition = grantRepository
                                .findCatalogDefinition(USER_ROLE_UPDATE_PERMISSION)
                                .orElseThrow(() -> new IllegalStateException(
                                                "The provisional user role update permission could not be provisioned."));
                if (!definition.equals(persistedDefinition)) {
                        throw new IllegalStateException(
                                        "The provisional user role update permission conflicts with the persisted catalog definition.");
                }

                return provision(
                                expectedHost,
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                null,
                                snapshotPath,
                                USER_ROLE_UPDATE_PERMISSIONS);
        }

        @Transactional(rollbackFor = Exception.class)
        public DevelopmentProvisioningSnapshot provisionUserManagerUpdate(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        Path snapshotPath) {
                requireDevelopmentExecution();
                requireSnapshotPath(snapshotPath);
                confirmTarget(expectedHost);
                PermissionDefinition definition = new PermissionDefinition(
                                USER_MANAGER_UPDATE_PERMISSION,
                                "users",
                                "manager:update",
                                "Modify manager relationships within the authorized management hierarchy",
                                true,
                                false);
                grantRepository.insertCatalogDefinitionIfAbsent(definition);
                PermissionDefinition persistedDefinition = grantRepository
                                .findCatalogDefinition(USER_MANAGER_UPDATE_PERMISSION)
                                .orElseThrow(() -> new IllegalStateException(
                                                "The provisional user manager update permission could not be provisioned."));
                if (!definition.equals(persistedDefinition)) {
                        throw new IllegalStateException(
                                        "The provisional user manager update permission conflicts with the persisted catalog definition.");
                }
                return provision(
                                expectedHost,
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                null,
                                snapshotPath,
                                USER_MANAGER_UPDATE_PERMISSIONS);
        }

        private DevelopmentProvisioningSnapshot provision(
                        String expectedHost,
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        String customerId,
                        Path snapshotPath,
                        List<String> selectedPermissions) {
                requireDevelopmentExecution();
                requireSnapshotPath(snapshotPath);
                DatabaseTarget target = confirmTarget(expectedHost);
                boolean customerScopedProvisioning = selectedPermissions.stream()
                                .anyMatch(code -> !ORGANIZATION_SCOPED_PERMISSIONS.contains(code));
                if (customerScopedProvisioning
                                && (customerId == null || customerId.isBlank()
                                                || !identityService.hasCustomerAssignment(managerUserId, customerId))) {
                        throw new IllegalArgumentException("A current customer assignment is required.");
                }
                DbAppUser manager = identityService.requireUserById(managerUserId.toString());
                DbAppUser subordinate = identityService.requireUserById(subordinateUserId.toString());
                DbAppUser administrator = identityService.requireUserById(administratorUserId.toString());
                if (!manager.organizationId().equals(subordinate.organizationId())
                                || !manager.organizationId().equals(administrator.organizationId())) {
                        throw new IllegalArgumentException(
                                        "Provisioning identities must be active in one organization.");
                }
                if (!"admin".equalsIgnoreCase(roleFor(administratorUserId))
                                || "admin".equalsIgnoreCase(roleFor(managerUserId))
                                || "admin".equalsIgnoreCase(roleFor(subordinateUserId))
                                || hierarchyService.relationship(managerUserId,
                                                subordinateUserId) != ManagementRelationship.TRANSITIVE_DESCENDANT) {
                        throw new IllegalArgumentException(
                                        "Choose a non-admin manager, a transitive active subordinate, and an active admin in the same organization.");
                }
                String organizationScope = manager.organizationId().toString();
                if (permissionsResolver.hasPermission(
                                subordinateUserId, "users:read", "organization", organizationScope)
                                || permissionsResolver.hasPermission(
                                                administratorUserId, "users:read", "organization", organizationScope)) {
                        throw new IllegalArgumentException(
                                        "The selected no-permission subordinate and administrator must not already have effective users:read.");
                }

                Map<String, Boolean> originalFlags = readSelectedAssignmentFlags(selectedPermissions);
                List<DevelopmentProvisioningSnapshot.UserPermissionStateSnapshot> initialStates = List.of(
                                captureUserState(managerUserId), captureUserState(subordinateUserId),
                                captureUserState(administratorUserId));
                long initialAuditEventCount = auditEventCount(selectedPermissions);
                List<DevelopmentPermissionAuditSnapshot> initialAuditEvents = captureAuditEvents(managerUserId,
                                subordinateUserId, administratorUserId, selectedPermissions);
                assertNoConflictingGrants(
                                List.of(managerUserId, subordinateUserId, administratorUserId),
                                selectedPermissions);

                setSelectedAssignmentFlags(selectedPermissions, true);
                Map<String, String> provisionedCatalogRowVersions = selectedCatalogRowVersions(selectedPermissions);
                List<DevelopmentProvisionedGrant> grants = new ArrayList<>();
                for (String permissionCode : selectedPermissions) {
                        boolean organizationScoped = ORGANIZATION_SCOPED_PERMISSIONS.contains(permissionCode);
                        grants.add(grant(
                                        managerUserId,
                                        permissionCode,
                                        organizationScoped ? "organization" : "customer",
                                        organizationScoped ? organizationScope : customerId.trim(),
                                        administratorUserId));
                }

                boolean missingProvisionedGrant = selectedPermissions.stream().anyMatch(permissionCode -> {
                        boolean organizationScoped = ORGANIZATION_SCOPED_PERMISSIONS.contains(permissionCode);
                        String scopeType = organizationScoped ? "organization" : "customer";
                        String scopeId = organizationScoped ? organizationScope : customerId.trim();
                        return !permissionsResolver.hasPermission(managerUserId, permissionCode, scopeType, scopeId);
                });
                if (missingProvisionedGrant
                                || permissionsResolver.hasPermission(
                                                subordinateUserId, "users:read", "organization", organizationScope)
                                || permissionsResolver.hasPermission(
                                                administratorUserId, "users:read", "organization", organizationScope)) {
                        throw new IllegalStateException(
                                        "Provisioned development scenarios did not verify as expected.");
                }

                DevelopmentProvisioningSnapshot snapshot = new DevelopmentProvisioningSnapshot(
                                1,
                                target.host(),
                                target.database(),
                                target.schema(),
                                Instant.now().toString(),
                                manager.organizationId(),
                                managerUserId,
                                subordinateUserId,
                                administratorUserId,
                                customerId == null ? null : customerId.trim(),
                                originalFlags,
                                provisionedCatalogRowVersions,
                                initialStates,
                                initialAuditEventCount,
                                initialAuditEvents,
                                grants);
                persistSnapshot(snapshotPath, snapshot);
                return snapshot;
        }

        @Transactional(rollbackFor = Exception.class)
        public CleanupResult cleanup(String expectedHost, DevelopmentProvisioningSnapshot snapshot) {
                requireDevelopmentExecution();
                DatabaseTarget target = confirmTarget(expectedHost);
                if (snapshot == null
                                || !target.host().equalsIgnoreCase(snapshot.databaseHost())
                                || !target.database().equals(snapshot.database())
                                || !target.schema().equals(snapshot.schema())
                                || snapshot.formatVersion() != 1
                                || !hasExpectedSnapshotContents(snapshot)) {
                        throw new IllegalArgumentException(
                                        "Provisioning snapshot does not match the confirmed database target.");
                }

                int revoked = 0;
                Set<String> selectedPermissions = snapshot.originalAssignmentFlags().keySet();
                for (DevelopmentProvisionedGrant provisionedGrant : snapshot.provisionedGrants()) {
                        List<DirectPermissionGrant> matchingGrants = grantRepository
                                        .findDirectGrants(provisionedGrant.userId())
                                        .stream()
                                        .filter(grant -> grant.grantId() == provisionedGrant.grantId())
                                        .toList();
                        if (matchingGrants.isEmpty()) {
                                if (hasProvisioningAudit(provisionedGrant, snapshot.administratorUserId())) {
                                        throw new IllegalStateException(
                                                        "An audited provisioned grant is missing from the database.");
                                }
                                continue;
                        }
                        DirectPermissionGrant current = matchingGrants.get(0);
                        if (!selectedPermissions.contains(provisionedGrant.permissionCode())
                                        || !current.permissionCode().equals(provisionedGrant.permissionCode())
                                        || !current.scopeType().equals(provisionedGrant.scopeType())
                                        || !java.util.Objects.equals(current.scopeId(), provisionedGrant.scopeId())
                                        || !snapshot.administratorUserId().equals(current.grantedByUserId())
                                        || !hasProvisioningAudit(provisionedGrant, snapshot.administratorUserId())) {
                                throw new IllegalStateException(
                                                "Provisioning snapshot does not match the append-only grant audit record.");
                        }
                        if (current.revokedAt() == null) {
                                long version = grantRepository.findStateVersion(provisionedGrant.userId());
                                grantRepository.revoke(
                                                provisionedGrant.userId(),
                                                provisionedGrant.grantId(),
                                                snapshot.administratorUserId(),
                                                version,
                                                "Revoke controlled CVPDS-1620 Phase 2B development grant");
                                revoked++;
                        }
                }
                int restoredFlags = 0;
                Set<Long> ownedGrantIds = snapshot.provisionedGrants().stream()
                                .map(DevelopmentProvisionedGrant::grantId)
                                .collect(java.util.stream.Collectors.toUnmodifiableSet());
                for (Map.Entry<String, Boolean> originalFlag : snapshot.originalAssignmentFlags().entrySet()) {
                        CatalogFlag catalogFlag = lockAndReadCatalogFlag(originalFlag.getKey());
                        boolean currentFlag = catalogFlag.assignmentAllowed();
                        if (currentFlag == originalFlag.getValue()) {
                                continue;
                        }
                        if (!currentFlag
                                        || !catalogFlag.rowVersion()
                                                        .equals(snapshot.provisionedCatalogRowVersions()
                                                                        .get(originalFlag.getKey()))) {
                                throw new IllegalStateException(
                                                "A catalog assignment flag changed unexpectedly; refusing cleanup restoration.");
                        }
                        if (!originalFlag.getValue()
                                        && hasUnrelatedActiveGrants(originalFlag.getKey(), ownedGrantIds)) {
                                throw new IllegalStateException(
                                                "Unrelated active grants now depend on the development catalog flag; refusing to restore it.");
                        }
                        setAssignmentFlag(originalFlag.getKey(), originalFlag.getValue());
                        restoredFlags++;
                }
                return new CleanupResult(revoked, restoredFlags);
        }

        private DevelopmentProvisionedGrant grant(
                        UUID userId,
                        String permissionCode,
                        String scopeType,
                        String scopeId,
                        UUID actorUserId) {
                long version = grantRepository.findStateVersion(userId);
                long grantId = grantRepository.grant(
                                userId,
                                permissionCode,
                                scopeType,
                                scopeId,
                                actorUserId,
                                null,
                                version,
                                REASON);
                long resultingStateVersion = grantRepository.findStateVersion(userId);
                Long auditEventId = jdbcTemplate.queryForObject("""
                                select event_id
                                from permission_audit_event
                                where grant_id = ?
                                  and actor_user_id = ?
                                  and target_user_id = ?
                                  and permission_code = ?
                                  and operation = 'GRANT'
                                  and scope_type = ?
                                  and scope_id is not distinct from ?
                                  and state_version = ?
                                  and reason = ?
                                order by event_id desc
                                limit 1
                                """,
                                Long.class,
                                grantId,
                                actorUserId,
                                userId,
                                permissionCode,
                                scopeType,
                                scopeId,
                                resultingStateVersion,
                                REASON);
                if (auditEventId == null) {
                        throw new IllegalStateException("The permission grant audit event could not be verified.");
                }
                return new DevelopmentProvisionedGrant(
                                userId, grantId, permissionCode, scopeType, scopeId, resultingStateVersion,
                                auditEventId);
        }

        private void assertNoConflictingGrants(List<UUID> userIds, List<String> selectedPermissions) {
                Set<UUID> selectedUsers = Set.copyOf(userIds);
                for (UUID userId : selectedUsers) {
                        boolean conflict = grantRepository.findDirectGrants(userId).stream()
                                        .anyMatch(grant -> selectedPermissions.contains(grant.permissionCode())
                                                        && grant.revokedAt() == null);
                        if (conflict) {
                                throw new IllegalArgumentException(
                                                "A selected identity already has an active development permission grant; use an unused scenario identity.");
                        }
                }
        }

        private Map<String, Boolean> readSelectedAssignmentFlags(List<String> selectedPermissions) {
                String placeholders = placeholders(selectedPermissions.size());
                Map<String, PermissionDefinition> definitions = jdbcTemplate.query(
                                """
                                                select permission_code, resource_type, action, description, is_active, direct_assignment_allowed
                                                from permission_definition
                                                where permission_code in (%s)
                                                order by permission_code
                                                for update
                                                """
                                                .formatted(placeholders),
                                (rs, rowNum) -> new PermissionDefinition(
                                                rs.getString("permission_code"),
                                                rs.getString("resource_type"),
                                                rs.getString("action"),
                                                rs.getString("description"),
                                                rs.getBoolean("is_active"),
                                                rs.getBoolean("direct_assignment_allowed")),
                                selectedPermissions.toArray()).stream().collect(java.util.stream.Collectors.toMap(
                                                PermissionDefinition::permissionCode,
                                                definition -> definition));
                if (!definitions.keySet().equals(Set.copyOf(selectedPermissions))) {
                        throw new IllegalStateException(
                                        "A required development permission is missing from the catalog.");
                }
                Map<String, Boolean> result = new LinkedHashMap<>();
                for (String code : selectedPermissions) {
                        PermissionDefinition definition = definitions.get(code);
                        if (!definition.active()) {
                                throw new IllegalStateException("A required development permission is inactive.");
                        }
                        result.put(code, definition.directAssignmentAllowed());
                }
                return Map.copyOf(result);
        }

        private void setSelectedAssignmentFlags(List<String> selectedPermissions, boolean allowed) {
                selectedPermissions.forEach(code -> setAssignmentFlag(code, allowed));
        }

        private void setAssignmentFlag(String permissionCode, boolean allowed) {
                int changed = jdbcTemplate.update("""
                                update permission_definition
                                set direct_assignment_allowed = ?
                                where permission_code = ?
                                  and direct_assignment_allowed is distinct from ?
                                """, allowed, permissionCode, allowed);
                if (changed != 1) {
                        CatalogFlag current = lockAndReadCatalogFlag(permissionCode);
                        if (current.assignmentAllowed() != allowed) {
                                throw new IllegalStateException(
                                                "A development permission catalog flag could not be updated.");
                        }
                }
        }

        private CatalogFlag lockAndReadCatalogFlag(String permissionCode) {
                List<CatalogFlag> flags = jdbcTemplate.query("""
                                select direct_assignment_allowed, xmin::text as row_version
                                from permission_definition
                                where permission_code = ?
                                for update
                                """,
                                (rs, rowNum) -> new CatalogFlag(
                                                rs.getBoolean("direct_assignment_allowed"),
                                                rs.getString("row_version")),
                                permissionCode);
                if (flags.isEmpty()) {
                        throw new IllegalStateException("A provisioned permission definition is missing.");
                }
                return flags.get(0);
        }

        private Map<String, String> selectedCatalogRowVersions(List<String> selectedPermissions) {
                Map<String, String> versions = new LinkedHashMap<>();
                for (String code : selectedPermissions) {
                        versions.put(code, lockAndReadCatalogFlag(code).rowVersion());
                }
                return Map.copyOf(versions);
        }

        private boolean hasUnrelatedActiveGrants(String permissionCode, Set<Long> ownedGrantIds) {
                List<Long> activeGrantIds = jdbcTemplate.queryForList("""
                                select grant_id
                                from user_permission_grant
                                where permission_code = ?
                                  and revoked_at is null
                                for update
                                """,
                                Long.class,
                                permissionCode);
                return activeGrantIds.stream().anyMatch(grantId -> !ownedGrantIds.contains(grantId));
        }

        private DevelopmentProvisioningSnapshot.UserPermissionStateSnapshot captureUserState(UUID userId) {
                return new DevelopmentProvisioningSnapshot.UserPermissionStateSnapshot(
                                userId,
                                grantRepository.findStateVersion(userId),
                                grantRepository.findDirectGrants(userId));
        }

        private long auditEventCount(List<String> selectedPermissions) {
                return jdbcTemplate.queryForObject("""
                                select count(*)
                                from permission_audit_event
                                where permission_code in (%s)
                                """.formatted(placeholders(selectedPermissions.size())),
                                Long.class,
                                selectedPermissions.toArray());
        }

        private List<DevelopmentPermissionAuditSnapshot> captureAuditEvents(
                        UUID managerUserId,
                        UUID subordinateUserId,
                        UUID administratorUserId,
                        List<String> selectedPermissions) {
                Object[] arguments = new Object[3 + selectedPermissions.size()];
                arguments[0] = managerUserId;
                arguments[1] = subordinateUserId;
                arguments[2] = administratorUserId;
                for (int index = 0; index < selectedPermissions.size(); index++) {
                        arguments[index + 3] = selectedPermissions.get(index);
                }
                return jdbcTemplate.query(
                                """
                                                select event_id, organization_id, grant_id, actor_user_id, target_user_id,
                                                     permission_code, operation, scope_type, scope_id, state_version, reason, occurred_at
                                                from permission_audit_event
                                                where target_user_id in (?, ?, ?)
                                                and permission_code in (%s)
                                                order by event_id
                                                """
                                                .formatted(placeholders(selectedPermissions.size())),
                                (rs, rowNum) -> new DevelopmentPermissionAuditSnapshot(
                                                rs.getLong("event_id"),
                                                rs.getObject("organization_id", UUID.class),
                                                rs.getLong("grant_id"),
                                                rs.getObject("actor_user_id", UUID.class),
                                                rs.getObject("target_user_id", UUID.class),
                                                rs.getString("permission_code"),
                                                rs.getString("operation"),
                                                rs.getString("scope_type"),
                                                rs.getString("scope_id"),
                                                rs.getLong("state_version"),
                                                rs.getString("reason"),
                                                rs.getTimestamp("occurred_at").toInstant()),
                                arguments);
        }

        private boolean hasProvisioningAudit(DevelopmentProvisionedGrant grant, UUID actorUserId) {
                Boolean exists = jdbcTemplate.queryForObject("""
                                select exists (
                                    select 1
                                    from permission_audit_event
                                    where (? = 0 or event_id = ?)
                                      and grant_id = ?
                                      and actor_user_id = ?
                                      and target_user_id = ?
                                      and permission_code = ?
                                      and operation = 'GRANT'
                                      and scope_type = ?
                                      and scope_id is not distinct from ?
                                      and state_version = ?
                                      and reason = ?
                                )
                                """,
                                Boolean.class,
                                grant.auditEventId(),
                                grant.auditEventId(),
                                grant.grantId(),
                                actorUserId,
                                grant.userId(),
                                grant.permissionCode(),
                                grant.scopeType(),
                                grant.scopeId(),
                                grant.resultingStateVersion(),
                                REASON);
                return Boolean.TRUE.equals(exists);
        }

        private boolean hasExpectedSnapshotContents(DevelopmentProvisioningSnapshot snapshot) {
                if (snapshot.originalAssignmentFlags() == null
                                || snapshot.originalAssignmentFlags().isEmpty()
                                || !ALLOWED_PROVISIONED_PERMISSIONS
                                                .containsAll(snapshot.originalAssignmentFlags().keySet())
                                || snapshot.originalAssignmentFlags().values().stream()
                                                .anyMatch(java.util.Objects::isNull)
                                || snapshot.provisionedCatalogRowVersions() == null
                                || !snapshot.provisionedCatalogRowVersions().keySet()
                                                .equals(snapshot.originalAssignmentFlags().keySet())
                                || snapshot.provisionedCatalogRowVersions().values().stream()
                                                .anyMatch(value -> value == null || value.isBlank())
                                || snapshot.provisionedGrants() == null
                                || snapshot.provisionedGrants().size() != snapshot.originalAssignmentFlags().size()
                                || snapshot.managerUserId() == null
                                || snapshot.organizationId() == null) {
                        return false;
                }
                long provisionedAuditIdCount = snapshot.provisionedGrants().stream()
                                .filter(grant -> grant != null && grant.auditEventId() > 0)
                                .count();
                if (provisionedAuditIdCount != 0 && provisionedAuditIdCount != snapshot.provisionedGrants().size()) {
                        return false;
                }
                Map<String, String> expectedScopes = new LinkedHashMap<>();
                for (String permissionCode : snapshot.originalAssignmentFlags().keySet()) {
                        if (ORGANIZATION_SCOPED_PERMISSIONS.contains(permissionCode)) {
                                expectedScopes.put(permissionCode, "organization:" + snapshot.organizationId());
                        } else if (snapshot.customerId() != null && !snapshot.customerId().isBlank()) {
                                expectedScopes.put(permissionCode, "customer:" + snapshot.customerId());
                        } else {
                                return false;
                        }
                }
                Set<String> seen = new java.util.HashSet<>();
                for (DevelopmentProvisionedGrant grant : snapshot.provisionedGrants()) {
                        if (grant == null || grant.grantId() <= 0 || grant.permissionCode() == null
                                        || grant.auditEventId() < 0 || grant.scopeType() == null
                                        || !snapshot.managerUserId().equals(grant.userId())
                                        || !seen.add(grant.permissionCode())
                                        || !expectedScopes.getOrDefault(grant.permissionCode(), "")
                                                        .equals(grant.scopeType() + ":" + grant.scopeId())) {
                                return false;
                        }
                }
                return seen.equals(snapshot.originalAssignmentFlags().keySet());
        }

        private String placeholders(int count) {
                if (count < 1) {
                        throw new IllegalArgumentException("At least one permission code must be selected.");
                }
                return String.join(", ", java.util.Collections.nCopies(count, "?"));
        }

        private String roleFor(UUID userId) {
                return jdbcTemplate.query("""
                                select lower(coalesce(role, 'user'))
                                from user_roles
                                where userid = ?
                                """,
                                rs -> rs.next() ? rs.getString(1) : "user",
                                userId);
        }

        private void persistSnapshot(Path snapshotPath, DevelopmentProvisioningSnapshot snapshot) {
                if (snapshotPath == null || Files.exists(snapshotPath)) {
                        throw new IllegalArgumentException("A new provisioning snapshot path is required.");
                }
                Path temporaryPath = snapshotPath.resolveSibling(snapshotPath.getFileName() + ".tmp");
                try {
                        Files.createDirectories(snapshotPath.getParent());
                        byte[] snapshotBytes = objectMapper.writeValueAsBytes(snapshot);
                        try (FileChannel channel = FileChannel.open(
                                        temporaryPath,
                                        StandardOpenOption.CREATE_NEW,
                                        StandardOpenOption.WRITE)) {
                                ByteBuffer buffer = ByteBuffer.wrap(snapshotBytes);
                                while (buffer.hasRemaining()) {
                                        channel.write(buffer);
                                }
                                channel.force(true);
                        }
                        Files.move(temporaryPath, snapshotPath, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException exception) {
                        try {
                                Files.deleteIfExists(temporaryPath);
                        } catch (IOException cleanupException) {
                                exception.addSuppressed(cleanupException);
                        }
                        throw new IllegalStateException(
                                        "Provisioning snapshot could not be persisted; transaction will roll back.",
                                        exception);
                }
        }

        private void requireSnapshotPath(Path snapshotPath) {
                String configuredDirectory = environment.getProperty(
                                "authorization.development-provisioning.snapshot-directory",
                                Path.of(".development-provisioning").toAbsolutePath().normalize().toString());
                Path directory = Path.of(configuredDirectory).toAbsolutePath().normalize();
                Path path = snapshotPath == null ? null : snapshotPath.toAbsolutePath().normalize();
                boolean insideTarget = false;
                if (path != null && path.getParent() != null) {
                        for (Path component : path.getParent()) {
                                if ("target".equals(component.toString())) {
                                        insideTarget = true;
                                        break;
                                }
                        }
                }
                if (path == null
                                || !directory.equals(path.getParent())
                                || path.getFileName() == null
                                || path.getFileName().toString().contains(".tmp")
                                || insideTarget
                                || Files.isSymbolicLink(path.getParent())
                                || Files.isSymbolicLink(path)) {
                        throw new IllegalArgumentException(
                                        "Provisioning snapshot must be a new file in the configured development snapshot directory outside target.");
                }
        }

        private void requireDevelopmentExecution() {
                boolean enabled = environment.getProperty(
                                "authorization.development-provisioning.enabled",
                                Boolean.class,
                                false);
                if (!enabled
                                || !environment.acceptsProfiles(DEVELOPMENT_PROVISIONING)
                                || applicationContext instanceof WebApplicationContext
                                || !"none".equalsIgnoreCase(
                                                environment.getProperty("spring.main.web-application-type"))) {
                        throw new IllegalStateException(
                                        "Provisioning requires the explicit postgres and development-auth profiles, excludes production, is opt-in, and must run non-web.");
                }
        }

        public record DatabaseTarget(String host, String database, String schema, boolean ssl, boolean channelBinding) {

        }

        public record DevelopmentIdentityCandidate(
                        UUID userId,
                        UUID organizationId,
                        String role,
                        List<String> customerIds) {

        }

        public record CleanupResult(int grantsRevoked, int catalogFlagsRestored) {

        }

        record CatalogFlag(boolean assignmentAllowed, String rowVersion) {

        }
}
