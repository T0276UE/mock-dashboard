package com.mockdashboard.backend.access;

import com.mockdashboard.backend.identity.IdentityRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "spring.flyway.enabled=false")
@ActiveProfiles("postgres")
@EnabledIfSystemProperty(named = "aida.permission.database.target", matches = "designated-development")
class CustomerAssignmentPersistencePostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private DataSource dataSource;

    @Value("${EXPECTED_NEON_TEST_HOST:}")
    private String expectedTestHost;

    @Test
    void failedMixedReplacementRollsBackEarlierDeletes() throws SQLException {
        verifyTestBranchBeforeWrites();
        UUID organizationId = UUID.randomUUID();
        UUID actorUserId = UUID.randomUUID();
        UUID targetUserId = UUID.randomUUID();
        String existingCustomerId = "IT-ROLLBACK-EXISTING-" + UUID.randomUUID();
        String newCustomerId = "IT-ROLLBACK-NEW-" + UUID.randomUUID();
        UUID invalidGrantorId = UUID.randomUUID();

        try {
            jdbcTemplate.update(
                "insert into organization (id, name) values (?, ?)",
                organizationId,
                "Customer assignment rollback integration test"
            );
            jdbcTemplate.update(
                "insert into app_user (id, organization_id, display_name, status) values (?, ?, ?, 'ACTIVE')",
                actorUserId,
                organizationId,
                "Assignment rollback actor"
            );
            jdbcTemplate.update(
                "insert into app_user (id, organization_id, display_name, status) values (?, ?, ?, 'ACTIVE')",
                targetUserId,
                organizationId,
                "Assignment rollback target"
            );
            jdbcTemplate.update(
                "insert into customer_access (user_id, customer_id, granted_by) values (?, ?, ?)",
                targetUserId,
                existingCustomerId,
                actorUserId
            );

            assertThatThrownBy(() -> identityRepository.replaceCustomerAccessForUser(
                targetUserId,
                List.of(newCustomerId),
                invalidGrantorId
            )).isInstanceOf(org.springframework.dao.DataAccessException.class);

            assertThat(identityRepository.findCustomerIdsForUser(targetUserId))
                .containsExactly(existingCustomerId);
        } finally {
            jdbcTemplate.update("delete from customer_access where user_id = ?", targetUserId);
            jdbcTemplate.update("delete from app_user where id in (?, ?)", actorUserId, targetUserId);
            jdbcTemplate.update("delete from organization where id = ?", organizationId);
        }
    }

    private void verifyTestBranchBeforeWrites() throws SQLException {
        if (expectedTestHost == null || expectedTestHost.isBlank()) {
            throw new IllegalStateException("EXPECTED_NEON_TEST_HOST must be set for PostgreSQL integration tests.");
        }
        try (Connection connection = dataSource.getConnection()) {
            String jdbcUrl = connection.getMetaData().getURL();
            String authority = jdbcUrl.replaceFirst("^jdbc:postgresql://", "");
            String actualHost = authority.substring(0, authority.indexOf('/')).split(":", 2)[0];
            Boolean ssl = jdbcTemplate.queryForObject(
                "select ssl from pg_stat_ssl where pid = pg_backend_pid()",
                Boolean.class
            );
            if (!expectedTestHost.equalsIgnoreCase(actualHost)
                || actualHost.toLowerCase(java.util.Locale.ROOT).contains("-pooler")
                || !"neondb".equals(jdbcTemplate.queryForObject("select current_database()", String.class))
                || !"public".equals(jdbcTemplate.queryForObject("select current_schema()", String.class))
                || !Boolean.TRUE.equals(ssl)
                || !jdbcUrl.toLowerCase(java.util.Locale.ROOT).contains("channelbinding=require")) {
                throw new IllegalStateException("PostgreSQL integration test target verification failed.");
            }
        }
    }
}
