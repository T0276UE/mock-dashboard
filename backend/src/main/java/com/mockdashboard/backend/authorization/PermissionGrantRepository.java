package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.model.DirectPermissionGrant;
import com.mockdashboard.backend.authorization.model.PermissionDefinition;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@Profile("postgres")
public class PermissionGrantRepository {

    private static final String GLOBAL_SCOPE = "global";
    private static final String SELF_SCOPE = "self";
    private static final String ORGANIZATION_SCOPE = "organization";
    private static final String CUSTOMER_SCOPE = "customer";

    private final JdbcTemplate jdbcTemplate;

    public PermissionGrantRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<PermissionDefinition> findCatalogDefinitions() {
        return jdbcTemplate.query("""
            select permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            from permission_definition
            order by permission_code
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
    }

    Optional<PermissionDefinition> findCatalogDefinition(String permissionCode) {
        return jdbcTemplate.query("""
            select permission_code, resource_type, action, description, is_active, direct_assignment_allowed
            from permission_definition
            where permission_code = ?
            """,
            (resultSet, rowNum) -> new PermissionDefinition(
                resultSet.getString("permission_code"),
                resultSet.getString("resource_type"),
                resultSet.getString("action"),
                resultSet.getString("description"),
                resultSet.getBoolean("is_active"),
                resultSet.getBoolean("direct_assignment_allowed")
            ),
            permissionCode
        ).stream().findFirst();
    }

    void insertCatalogDefinitionIfAbsent(PermissionDefinition definition) {
        try {
            jdbcTemplate.update("""
                insert into permission_definition (
                    permission_code, resource_type, action, description, is_active, direct_assignment_allowed
                ) values (?, ?, ?, ?, ?, ?)
                on conflict (permission_code) do nothing
                """,
                definition.permissionCode(),
                definition.resourceType(),
                definition.action(),
                definition.description(),
                definition.active(),
                definition.directAssignmentAllowed()
            );
        } catch (DuplicateKeyException exception) {
            throw new IllegalStateException(
                "Catalog definition conflicts with an existing resource/action mapping.",
                exception
            );
        }
    }

    public List<DirectPermissionGrant> findDirectGrants(UUID userId) {
        return jdbcTemplate.query("""
            select
                g.grant_id,
                g.user_id,
                g.organization_id,
                g.permission_code,
                g.scope_type,
                g.scope_id,
                g.granted_by_user_id,
                g.granted_at,
                g.expires_at,
                g.revoked_at,
                g.revoked_by_user_id,
                definition.permission_code is not null as permission_defined,
                coalesce(definition.is_active, false) as permission_active
            from user_permission_grant g
            left join permission_definition definition
                on definition.permission_code = g.permission_code
            where g.user_id = ?
              and g.organization_id = (select organization_id from app_user where id = g.user_id)
            order by g.permission_code, g.scope_type, g.scope_id, g.grant_id
            """,
            this::mapGrant,
            userId
        );
    }

    public long findStateVersion(UUID userId) {
        List<Long> versions = jdbcTemplate.query("""
            select version
            from user_permission_state
            where user_id = ?
            """,
            (resultSet, rowNum) -> resultSet.getLong("version"),
            userId
        );
        return versions.isEmpty() ? 0L : versions.get(0);
    }

    public void lockStateForAuthorization(UUID userId) {
        jdbcTemplate.query("""
            select user_id
            from user_permission_state
            where user_id = ?
            for share
            """,
            (resultSet, rowNum) -> resultSet.getObject("user_id", UUID.class),
            userId
        );
    }

    @Transactional
    long grant(
        UUID userId,
        String permissionCode,
        String scopeType,
        String scopeId,
        UUID actorUserId,
        Instant expiresAt,
        long expectedVersion,
        String reason
    ) {
        UUID organizationId = requireSameOrganization(userId, actorUserId);
        Scope scope = validateScope(userId, organizationId, scopeType, scopeId);
        lockAndCheckVersion(userId, expectedVersion);

        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException("expiresAt must be in the future.");
        }
        Timestamp expiration = expiresAt == null ? null : Timestamp.from(expiresAt);
        List<RevokedGrant> expiredGrants = jdbcTemplate.query("""
            update user_permission_grant
            set revoked_at = now(),
                revoked_by_user_id = ?
            where user_id = ?
              and permission_code = ?
              and scope_type = ?
              and scope_id is not distinct from ?
              and revoked_at is null
              and expires_at <= now()
            returning grant_id, permission_code, scope_type, scope_id
            """,
            this::mapRevokedGrant,
            actorUserId,
            userId,
            permissionCode,
            scope.type(),
            scope.id()
        );
        for (RevokedGrant expiredGrant : expiredGrants) {
            long expirationVersion = incrementVersion(userId, actorUserId);
            insertAuditEvent(
                userId,
                actorUserId,
                expiredGrant.grantId(),
                expiredGrant.permissionCode(),
                "REVOKE",
                expiredGrant.scopeType(),
                expiredGrant.scopeId(),
                expirationVersion,
                reason == null ? "Expired grant superseded by a new grant" : reason
            );
        }

        List<Long> grantIds = jdbcTemplate.query("""
            insert into user_permission_grant (
                user_id, organization_id, permission_code, scope_type, scope_id, granted_by_user_id, expires_at
            )
            select target.id, target.organization_id, definition.permission_code, ?, ?, ?, ?
            from app_user target
            cross join permission_definition definition
            where target.id = ?
              and definition.permission_code = ?
              and definition.is_active
              and definition.direct_assignment_allowed
            returning grant_id
            """,
            (resultSet, rowNum) -> resultSet.getLong("grant_id"),
            scope.type(),
            scope.id(),
            actorUserId,
            expiration,
            userId,
            permissionCode
        );
        if (grantIds.isEmpty()) {
            throw new IllegalArgumentException("Permission is missing, inactive, or not directly assignable.");
        }

        long nextVersion = incrementVersion(userId, actorUserId);
        insertAuditEvent(
            userId,
            actorUserId,
            grantIds.get(0),
            permissionCode,
            "GRANT",
            scope.type(),
            scope.id(),
            nextVersion,
            reason
        );
        return grantIds.get(0);
    }

    @Transactional
    void revoke(
        UUID userId,
        long grantId,
        UUID actorUserId,
        long expectedVersion,
        String reason
    ) {
        requireSameOrganization(userId, actorUserId);
        lockAndCheckVersion(userId, expectedVersion);

        List<RevokedGrant> revokedGrants = jdbcTemplate.query("""
            update user_permission_grant
            set revoked_at = now(),
                revoked_by_user_id = ?
            where grant_id = ?
              and user_id = ?
              and revoked_at is null
            returning grant_id, permission_code, scope_type, scope_id
            """,
            this::mapRevokedGrant,
            actorUserId,
            grantId,
            userId
        );
        if (revokedGrants.isEmpty()) {
            throw new IllegalArgumentException("Active permission grant was not found.");
        }

        RevokedGrant grant = revokedGrants.get(0);
        long nextVersion = incrementVersion(userId, actorUserId);
        insertAuditEvent(
            userId,
            actorUserId,
            grant.grantId(),
            grant.permissionCode(),
            "REVOKE",
            grant.scopeType(),
            grant.scopeId(),
            nextVersion,
            reason
        );
    }

    private void lockAndCheckVersion(UUID userId, long expectedVersion) {
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("expectedVersion must not be negative.");
        }

        jdbcTemplate.update("""
            insert into user_permission_state (user_id, version)
            values (?, 0)
            on conflict (user_id) do nothing
            """,
            userId
        );
        Long currentVersion = jdbcTemplate.queryForObject("""
            select version
            from user_permission_state
            where user_id = ?
            for update
            """,
            Long.class,
            userId
        );
        if (currentVersion == null || currentVersion != expectedVersion) {
            throw new OptimisticLockingFailureException("Permission state version changed; reload before retrying.");
        }
    }

    private UUID requireSameOrganization(UUID userId, UUID actorUserId) {
        List<UUID> organizationIds = jdbcTemplate.query("""
            select target.organization_id
            from app_user target
            join app_user actor
              on actor.id = ?
             and actor.organization_id = target.organization_id
            where target.id = ?
            """,
            (resultSet, rowNum) -> resultSet.getObject("organization_id", UUID.class),
            actorUserId,
            userId
        );
        if (organizationIds.isEmpty()) {
            throw new IllegalArgumentException("Permission actor and target must belong to the same organization.");
        }
        return organizationIds.get(0);
    }

    private long incrementVersion(UUID userId, UUID actorUserId) {
        Long nextVersion = jdbcTemplate.queryForObject("""
            update user_permission_state
            set version = version + 1,
                updated_at = now(),
                updated_by = ?
            where user_id = ?
            returning version
            """,
            Long.class,
            actorUserId,
            userId
        );
        if (nextVersion == null) {
            throw new IllegalStateException("Permission state version could not be advanced.");
        }
        return nextVersion;
    }

    private void insertAuditEvent(
        UUID targetUserId,
        UUID actorUserId,
        long grantId,
        String permissionCode,
        String operation,
        String scopeType,
        String scopeId,
        long stateVersion,
        String reason
    ) {
        int affectedRows = jdbcTemplate.update("""
            insert into permission_audit_event (
                organization_id, grant_id, actor_user_id, target_user_id, permission_code,
                operation, scope_type, scope_id, state_version, reason
            )
            select target.organization_id, ?, ?, target.id, ?, ?, ?, ?, ?, ?
            from app_user target
            where target.id = ?
            """,
            grantId,
            actorUserId,
            permissionCode,
            operation,
            scopeType,
            scopeId,
            stateVersion,
            reason,
            targetUserId
        );
        if (affectedRows != 1) {
            throw new IllegalStateException("Permission audit event was not persisted.");
        }
    }

    private Scope validateScope(UUID userId, UUID organizationId, String scopeType, String scopeId) {
        if (GLOBAL_SCOPE.equals(scopeType) || SELF_SCOPE.equals(scopeType)) {
            if (scopeId != null) {
                throw new IllegalArgumentException(scopeType + " scope must not have a scopeId.");
            }
            return new Scope(scopeType, null);
        }
        if (ORGANIZATION_SCOPE.equals(scopeType)) {
            UUID requestedOrganizationId;
            try {
                requestedOrganizationId = UUID.fromString(scopeId);
            } catch (IllegalArgumentException | NullPointerException exception) {
                throw new IllegalArgumentException("Organization scope must provide a valid organization UUID.");
            }
            if (!organizationId.equals(requestedOrganizationId)) {
                throw new IllegalArgumentException("Organization scope must match the target user's organization.");
            }
            return new Scope(scopeType, organizationId.toString());
        }
        if (CUSTOMER_SCOPE.equals(scopeType) && scopeId != null && !scopeId.isBlank()) {
            String customerId = scopeId.trim();
            Boolean assigned = jdbcTemplate.queryForObject("""
                select exists (
                    select 1 from customer_access
                    where user_id = ? and customer_id = ?
                )
                """,
                Boolean.class,
                userId,
                customerId
            );
            if (!Boolean.TRUE.equals(assigned)) {
                throw new IllegalArgumentException(
                    "Customer scope must be present in the target user's customer assignments."
                );
            }
            return new Scope(scopeType, customerId);
        }
        throw new IllegalArgumentException("Unsupported or invalid permission scope.");
    }

    private RevokedGrant mapRevokedGrant(ResultSet resultSet, int rowNum) throws SQLException {
        return new RevokedGrant(
            resultSet.getLong("grant_id"),
            resultSet.getString("permission_code"),
            resultSet.getString("scope_type"),
            resultSet.getString("scope_id")
        );
    }

    private DirectPermissionGrant mapGrant(ResultSet resultSet, int rowNum) throws SQLException {
        return new DirectPermissionGrant(
            resultSet.getLong("grant_id"),
            resultSet.getObject("user_id", UUID.class),
            resultSet.getObject("organization_id", UUID.class),
            resultSet.getString("permission_code"),
            resultSet.getString("scope_type"),
            resultSet.getString("scope_id"),
            resultSet.getObject("granted_by_user_id", UUID.class),
            toInstant(resultSet, "granted_at"),
            toInstant(resultSet, "expires_at"),
            toInstant(resultSet, "revoked_at"),
            resultSet.getObject("revoked_by_user_id", UUID.class),
            resultSet.getBoolean("permission_defined"),
            resultSet.getBoolean("permission_active")
        );
    }

    private Instant toInstant(ResultSet resultSet, String column) throws SQLException {
        Timestamp value = resultSet.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private record RevokedGrant(long grantId, String permissionCode, String scopeType, String scopeId) {
    }

    private record Scope(String type, String id) {
    }
}
