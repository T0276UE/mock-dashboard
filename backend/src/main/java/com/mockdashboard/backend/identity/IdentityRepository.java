package com.mockdashboard.backend.identity;

import com.mockdashboard.backend.hierarchy.model.ManagementTreeHead;
import com.mockdashboard.backend.hierarchy.model.ManagementTreeSnapshot;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.HashMap;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;

@Repository
@Profile("postgres")
public class IdentityRepository {

    private final JdbcTemplate jdbcTemplate;

    public IdentityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<DbAppUser> findActiveUsers() {
        String sql = """
            select id, organization_id, display_name, email, status
            from app_user
            where status = 'ACTIVE'
            order by display_name asc
            """;
        return jdbcTemplate.query(sql, this::mapAppUser);
    }

    public Optional<DbAppUser> findUserById(UUID userId) {
        String sql = """
            select id, organization_id, display_name, email, status
            from app_user
            where id = ?
            """;

        List<DbAppUser> results = jdbcTemplate.query(sql, this::mapAppUser, userId);
        return results.stream().findFirst();
    }

    public List<DbUserProfile> findActiveUserProfiles() {
        String sql = buildUserProfileSql() + " where au.status = 'ACTIVE' order by au.display_name asc, au.id asc";
        return jdbcTemplate.query(sql, this::mapUserProfile);
    }

    public List<DbUserProfile> findUserProfilesByOrganizationId(UUID organizationId) {
        String sql = buildUserProfileSql()
            + " where au.organization_id = ? order by au.display_name asc, au.id asc";
        return jdbcTemplate.query(sql, this::mapUserProfile, organizationId);
    }

    public List<DbUserProfile> findActiveUserProfiles(UUID organizationId) {
        String sql = buildUserProfileSql()
            + " where au.status = 'ACTIVE' and au.organization_id = ? order by au.display_name asc, au.id asc";
        return jdbcTemplate.query(sql, this::mapUserProfile, organizationId);
    }

    public List<DbUserProfile> findActiveUserProfiles(UUID organizationId, Set<UUID> visibleUserIds) {
        if (organizationId == null || visibleUserIds == null || visibleUserIds.isEmpty()) {
            return List.of();
        }
        List<UUID> orderedIds = visibleUserIds.stream().sorted(Comparator.naturalOrder()).toList();
        String placeholders = String.join(", ", java.util.Collections.nCopies(orderedIds.size(), "?"));
        String sql = buildUserProfileSql()
            + " where au.status = 'ACTIVE' and au.organization_id = ? and au.id in ("
            + placeholders
            + ") order by au.display_name asc, au.id asc";
        Object[] parameters = new Object[orderedIds.size() + 1];
        parameters[0] = organizationId;
        for (int index = 0; index < orderedIds.size(); index++) {
            parameters[index + 1] = orderedIds.get(index);
        }
        return jdbcTemplate.query(sql, this::mapUserProfile, parameters);
    }

    public Set<UUID> findActiveUserIds(UUID organizationId) {
        return Set.copyOf(jdbcTemplate.queryForList(
            "select id from app_user where status = 'ACTIVE' and organization_id = ?",
            UUID.class,
            organizationId
        ));
    }

    public Map<UUID, String> findUserStatuses(UUID organizationId) {
        Map<UUID, String> statuses = new HashMap<>();
        jdbcTemplate.query("""
            select id, status
            from app_user
            where organization_id = ?
            """,
            (RowCallbackHandler) rs ->
                statuses.put(rs.getObject("id", UUID.class), rs.getString("status")),
            organizationId
        );
        return Map.copyOf(statuses);
    }

    public Optional<DbUserProfile> findUserProfileById(UUID userId) {
        String sql = buildUserProfileSql() + " where au.id = ?";
        return jdbcTemplate.query(sql, this::mapUserProfile, userId).stream().findFirst();
    }

    public Optional<ManagementTreeHead> findTreeHeadByOrganizationId(UUID organizationId) {
        String sql = """
            select tree_id, organization_id, current_version
            from management_tree_head
            where organization_id = ?
            """;

        List<ManagementTreeHead> results = jdbcTemplate.query(sql, (rs, rowNum) -> new ManagementTreeHead(
            rs.getObject("tree_id", UUID.class),
            rs.getObject("organization_id", UUID.class),
            rs.getLong("current_version")
        ), organizationId);

        return results.stream().findFirst();
    }

    private String buildUserProfileSql() {
        return """
            select
                au.id,
                au.organization_id,
                au.display_name,
                au.email,
                au.status as app_status,
                coalesce(lower(ur.role), 'user') as role,
                case
                    when lower(ur.role) = 'admin'
                        then '["dashboard:view","customers:manage","vehicles:manage","products:view","users:manage"]'
                    else '["dashboard:view","customers:view","vehicles:view","products:view"]'
                end as permissions_json,
                null::text as manager_user_id,
                lower(au.status) as profile_status
            from app_user au
            left join user_roles ur on ur.userid = au.id
            """;
    }

    public List<String> findCustomerIdsForUser(UUID userId) {
        return jdbcTemplate.queryForList(
            "select customer_id from customer_access where user_id = ? order by customer_id",
            String.class,
            userId
        );
    }

    public void lockCustomerAssignmentUsers(UUID actorUserId, UUID targetUserId) {
        jdbcTemplate.query("""
            select id
            from app_user
            where id in (?, ?)
            order by id
            for update
            """,
            (resultSet, rowNum) -> resultSet.getObject("id", UUID.class),
            actorUserId,
            targetUserId
        );
    }

    public void lockHierarchyMutationUsers(List<UUID> userIds) {
        List<UUID> orderedIds = userIds.stream().distinct().sorted().toList();
        if (orderedIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(orderedIds.size(), "?"));
        jdbcTemplate.query(
            "select id from app_user where id in (" + placeholders + ") order by id for update",
            (resultSet, rowNum) -> resultSet.getObject("id", UUID.class),
            orderedIds.toArray()
        );
    }

    public void lockManagementTreeHead(UUID organizationId) {
        jdbcTemplate.query("""
            select tree_id
            from management_tree_head
            where organization_id = ?
            for share
            """,
            (resultSet, rowNum) -> resultSet.getObject("tree_id", UUID.class),
            organizationId
        );
    }

    public void lockManagementTreeHeadForUpdate(UUID organizationId) {
        jdbcTemplate.query("""
            select tree_id
            from management_tree_head
            where organization_id = ?
            for update
            """,
            (resultSet, rowNum) -> resultSet.getObject("tree_id", UUID.class),
            organizationId
        );
    }

    public void lockUserRoleMutationRows(UUID actorUserId, UUID targetUserId) {
        jdbcTemplate.query("""
            select id
            from app_user
            where id in (?, ?)
            order by id
            for update
            """,
            (resultSet, rowNum) -> resultSet.getObject("id", UUID.class),
            actorUserId,
            targetUserId
        );
        jdbcTemplate.query("""
            select userid
            from user_roles
            where userid = ?
            for update
            """,
            (resultSet, rowNum) -> resultSet.getObject("userid", UUID.class),
            targetUserId
        );
    }

    public boolean hasCustomerAssignment(UUID userId, String customerId) {
        Boolean assigned = jdbcTemplate.queryForObject("""
            select exists (
                select 1
                from customer_access
                where user_id = ? and customer_id = ?
            )
            """, Boolean.class, userId, customerId);
        return Boolean.TRUE.equals(assigned);
    }

    @Transactional
    public List<String> replaceCustomerAccessForUser(UUID userId, List<String> customerIds, UUID grantedBy) {
        jdbcTemplate.query(
            "select id from app_user where id = ? for update",
            (resultSet, rowNum) -> resultSet.getObject("id", UUID.class),
            userId
        );
        Set<String> requestedIds = customerIds.stream()
            .filter(customerId -> customerId != null && !customerId.isBlank())
            .map(String::trim)
            .collect(java.util.stream.Collectors.toSet());
        Set<String> currentIds = Set.copyOf(findCustomerIdsForUser(userId));

        List<Object[]> removals = currentIds.stream()
            .filter(customerId -> !requestedIds.contains(customerId))
            .map(customerId -> new Object[] { userId, customerId })
            .toList();
        if (!removals.isEmpty()) {
            jdbcTemplate.batchUpdate(
                "delete from customer_access where user_id = ? and customer_id = ?",
                removals
            );
        }

        List<Object[]> additions = requestedIds.stream()
            .filter(customerId -> !currentIds.contains(customerId))
            .map(customerId -> new Object[] { userId, customerId, grantedBy })
            .toList();
        if (!additions.isEmpty()) {
            jdbcTemplate.batchUpdate(
                "insert into customer_access (user_id, customer_id, granted_by) values (?, ?, ?)",
                additions
            );
        }

        return findCustomerIdsForUser(userId);
    }

    public void updateUserRole(UUID userId, String role) {
        jdbcTemplate.update(
            """
            insert into user_roles (userid, role) values (?, ?)
            on conflict (userid) do update set role = excluded.role
            """,
            userId,
            role
        );
    }

    public Optional<ManagementTreeSnapshot> findTreeSnapshot(UUID treeId, long version) {
        String sql = """
            select structure::text as structure_json, schema_version
            from management_tree_snapshot
            where tree_id = ? and version = ?
            """;

        List<ManagementTreeSnapshot> results = jdbcTemplate.query(sql, (rs, rowNum) -> new ManagementTreeSnapshot(
            rs.getString("structure_json"),
            rs.getInt("schema_version")
        ), treeId, version);

        return results.stream().findFirst();
    }

    public long publishManagementTreeSnapshot(
        UUID treeId,
        long expectedVersion,
        String structureJson,
        int schemaVersion,
        UUID actorUserId,
        String reason
    ) {
        Long version = jdbcTemplate.queryForObject(
            """
            select version
            from publish_management_tree_snapshot(?, ?, cast(? as jsonb), ?, ?, ?, null)
            """,
            Long.class,
            treeId,
            expectedVersion,
            structureJson,
            schemaVersion,
            actorUserId,
            reason
        );

        if (version == null) {
            throw new IllegalStateException("Management tree snapshot publication returned no version.");
        }
        return version;
    }

    private DbAppUser mapAppUser(ResultSet resultSet, int rowNum) throws SQLException {
        return new DbAppUser(
            resultSet.getObject("id", UUID.class),
            resultSet.getObject("organization_id", UUID.class),
            resultSet.getString("display_name"),
            resultSet.getString("email"),
            resultSet.getString("status")
        );
    }

    private DbUserProfile mapUserProfile(ResultSet resultSet, int rowNum) throws SQLException {
        return new DbUserProfile(
            resultSet.getObject("id", UUID.class),
            resultSet.getObject("organization_id", UUID.class),
            resultSet.getString("display_name"),
            resultSet.getString("email"),
            resultSet.getString("app_status"),
            resultSet.getString("role"),
            resultSet.getString("permissions_json"),
            resultSet.getString("manager_user_id"),
            resultSet.getString("profile_status")
        );
    }
}
