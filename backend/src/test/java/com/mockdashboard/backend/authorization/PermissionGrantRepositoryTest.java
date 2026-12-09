package com.mockdashboard.backend.authorization;

import com.mockdashboard.backend.authorization.catalog.PermissionDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionGrantRepositoryTest {

    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ACTOR_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private JdbcTemplate jdbcTemplate;
    private PermissionGrantRepository repository;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        repository = new PermissionGrantRepository(jdbcTemplate);
        doReturn(List.of(ORGANIZATION_ID)).when(jdbcTemplate).query(
            contains("select target.organization_id"),
            any(RowMapper.class),
            any(Object[].class)
        );
        when(jdbcTemplate.queryForObject(
            contains("select exists"),
            eq(Boolean.class),
            any(Object[].class)
        )).thenReturn(true);
    }

    @Test
    void grantAdvancesVersionAndStoresAuditEventInSameTransactionalMethod() {
        when(jdbcTemplate.update(contains("insert into user_permission_state"), eq(USER_ID))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("for update"), eq(Long.class), eq(USER_ID))).thenReturn(2L);
        when(jdbcTemplate.queryForObject(contains("returning version"), eq(Long.class), eq(ACTOR_ID), eq(USER_ID)))
            .thenReturn(3L);
        doReturn(List.of()).when(jdbcTemplate).query(
            contains("and expires_at <= now()"),
            any(RowMapper.class),
            any(Object[].class)
        );
        doReturn(List.of(81L)).when(jdbcTemplate).query(
            contains("insert into user_permission_grant"),
            any(RowMapper.class),
            any(Object[].class)
        );
        when(jdbcTemplate.update(contains("insert into permission_audit_event"), any(Object[].class))).thenReturn(1);

        long grantId = repository.grant(
            USER_ID,
            "customers:read",
            "customer",
            "CUST-1",
            ACTOR_ID,
            null,
            2L,
            "approved test fixture"
        );

        assertThat(grantId).isEqualTo(81L);
        verify(jdbcTemplate).queryForObject(contains("returning version"), eq(Long.class), eq(ACTOR_ID), eq(USER_ID));
        verify(jdbcTemplate).update(contains("insert into permission_audit_event"), any(Object[].class));
    }

    @Test
    void revokeAdvancesVersionAndAuditsTheExactGrant() throws Exception {
        when(jdbcTemplate.update(contains("insert into user_permission_state"), eq(USER_ID))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("for update"), eq(Long.class), eq(USER_ID))).thenReturn(2L);
        when(jdbcTemplate.queryForObject(contains("returning version"), eq(Long.class), eq(ACTOR_ID), eq(USER_ID)))
            .thenReturn(3L);
        doAnswer(invocation -> {
            RowMapper<?> rowMapper = invocation.getArgument(1);
            ResultSet resultSet = mock(ResultSet.class);
            when(resultSet.getLong("grant_id")).thenReturn(81L);
            when(resultSet.getString("permission_code")).thenReturn("customers:read");
            when(resultSet.getString("scope_type")).thenReturn("customer");
            when(resultSet.getString("scope_id")).thenReturn("CUST-1");
            return List.of(rowMapper.mapRow(resultSet, 0));
        }).when(jdbcTemplate).query(
            contains("update user_permission_grant"),
            any(RowMapper.class),
            any(Object[].class)
        );
        when(jdbcTemplate.update(contains("insert into permission_audit_event"), any(Object[].class))).thenReturn(1);

        repository.revoke(USER_ID, 81L, ACTOR_ID, 2L, "revoke test fixture");

        verify(jdbcTemplate).query(contains("update user_permission_grant"), any(RowMapper.class), any(Object[].class));
        verify(jdbcTemplate).queryForObject(contains("returning version"), eq(Long.class), eq(ACTOR_ID), eq(USER_ID));
        verify(jdbcTemplate).update(contains("insert into permission_audit_event"), any(Object[].class));
    }

    @Test
    void staleExpectedVersionPreventsGrantAndRevokeWrites() {
        when(jdbcTemplate.update(contains("insert into user_permission_state"), eq(USER_ID))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("for update"), eq(Long.class), eq(USER_ID))).thenReturn(4L);

        assertThatThrownBy(() -> repository.grant(
            USER_ID, "customers:read", "customer", "CUST-1", ACTOR_ID, null, 3L, null
        )).isInstanceOf(OptimisticLockingFailureException.class);
        assertThatThrownBy(() -> repository.revoke(USER_ID, 81L, ACTOR_ID, 3L, null))
            .isInstanceOf(OptimisticLockingFailureException.class);

        verify(jdbcTemplate, never()).query(contains("insert into user_permission_grant"), any(RowMapper.class), any(Object[].class));
        verify(jdbcTemplate, never()).query(contains("update user_permission_grant"), any(RowMapper.class), any(Object[].class));
        verify(jdbcTemplate, never()).update(contains("insert into permission_audit_event"), any(Object[].class));
    }

    @Test
    void unsupportedOrMalformedScopeIsRejectedBeforeStateChanges() {
        assertThatThrownBy(() -> repository.grant(
            USER_ID, "dashboard:view", "global", "*", ACTOR_ID, null, 0L, null
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.grant(
            USER_ID, "users:read", "organization", UUID.randomUUID().toString(), ACTOR_ID, null, 0L, null
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("target user's organization");
        assertThatThrownBy(() -> repository.grant(
            USER_ID, "profile:read", "self", USER_ID.toString(), ACTOR_ID, null, 0L, null
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("must not have a scopeId");

        verify(jdbcTemplate, never()).update(contains("insert into user_permission_state"), any(Object[].class));
    }

    @Test
    void crossOrganizationGrantorIsRejectedBeforeStateChanges() {
        doReturn(List.of()).when(jdbcTemplate).query(
            contains("select target.organization_id"),
            any(RowMapper.class),
            any(Object[].class)
        );

        assertThatThrownBy(() -> repository.grant(
            USER_ID, "customers:read", "customer", "CUST-1", ACTOR_ID, null, 0L, null
        )).hasMessageContaining("same organization");

        verify(jdbcTemplate, never()).update(contains("insert into user_permission_state"), any(Object[].class));
    }

    @Test
    void catalogSeedInsertNeverOverwritesAnExistingDefinition() {
        var definition = new PermissionDefinition(
            "customers:read", "customers", "read", "Read customers", true, true
        );

        repository.insertCatalogDefinitionIfAbsent(definition);

        verify(jdbcTemplate).update(
            contains("on conflict (permission_code) do nothing"),
            eq(definition.permissionCode()),
            eq(definition.resourceType()),
            eq(definition.action()),
            eq(definition.description()),
            eq(definition.active()),
            eq(definition.directAssignmentAllowed())
        );
    }

    @Test
    void catalogSeedReportsResourceActionConflict() {
        var definition = new PermissionDefinition(
            "customers:read", "customers", "read", "Read customers", true, true
        );
        when(jdbcTemplate.update(anyString(), any(Object[].class)))
            .thenThrow(new DuplicateKeyException("resource/action already exists"));

        assertThatThrownBy(() -> repository.insertCatalogDefinitionIfAbsent(definition))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("resource/action");
    }
}
