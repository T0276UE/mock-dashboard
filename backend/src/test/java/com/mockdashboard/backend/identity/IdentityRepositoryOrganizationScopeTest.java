package com.mockdashboard.backend.identity;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdentityRepositoryOrganizationScopeTest {

    @Test
    void activeUserProfileQueryRestrictsRowsInSqlToRequestedOrganization() {
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(organizationId))).thenReturn(List.of());
        IdentityRepository repository = new IdentityRepository(jdbcTemplate);

        repository.findActiveUserProfiles(organizationId);

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), eq(organizationId));
        assertTrue(sql.getValue().contains("au.organization_id = ?"));
        assertTrue(sql.getValue().contains("au.status = 'ACTIVE'"));
    }

    @Test
    void visibleUserProfileQueryFiltersOrganizationAndVisibleIdsInSql() {
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID visibleUserId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        IdentityRepository repository = new IdentityRepository(jdbcTemplate);

        repository.findActiveUserProfiles(organizationId, java.util.Set.of(visibleUserId));

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        var parameters = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), parameters.capture());
        assertTrue(sql.getValue().contains("au.organization_id = ?"));
        assertTrue(sql.getValue().contains("au.id in (?)"));
        assertTrue(sql.getValue().contains("au.status = 'ACTIVE'"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(
            new Object[] { organizationId, visibleUserId },
            parameters.getValue()
        );
    }
}
