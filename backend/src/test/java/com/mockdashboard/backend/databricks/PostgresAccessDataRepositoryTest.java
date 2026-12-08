package com.mockdashboard.backend.databricks;

import com.mockdashboard.backend.identity.IdentityRepository;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostgresAccessDataRepositoryTest {

    @Test
    void readQueryAlwaysFiltersAtTheRepositoryBoundaryByAuthorizedCustomers() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        PostgresAccessDataRepository repository =
            new PostgresAccessDataRepository(jdbcTemplate, new ObjectMapper());
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
            .thenReturn(List.of());

        repository.findLocalVinAccess(
            "1HGCM82633A764219",
            List.of("CUST-000208", "CUST-000124"),
            25
        );

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        var args = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), args.capture());
        String normalizedSql = sql.getValue().replaceAll("\\s+", " ");
        assertThat(normalizedSql).contains("where customer_id in ( ?, ?) and vin = ?");
        assertThat(args.getValue()).containsExactly(
            "CUST-000124", "CUST-000208", "1HGCM82633A764219", 25
        );
    }

    @Test
    void noAuthorizedCustomersCannotProduceAnUnfilteredRepositoryQuery() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        PostgresAccessDataRepository repository =
            new PostgresAccessDataRepository(jdbcTemplate, new ObjectMapper());

        assertThat(repository.findLocalVinAccess(null, List.of(), 100)).isEmpty();
        verify(jdbcTemplate, org.mockito.Mockito.never())
            .query(anyString(), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void hierarchyWriterUsesAnExclusiveHeadRowLock() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        IdentityRepository repository = new IdentityRepository(jdbcTemplate);
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
            .thenReturn(List.of());

        repository.lockManagementTreeHeadForUpdate(organizationId);

        var sql = org.mockito.ArgumentCaptor.forClass(String.class);
        var args = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).contains("from management_tree_head").contains("for update");
        assertThat(args.getValue()).containsExactly(organizationId);
    }
}
