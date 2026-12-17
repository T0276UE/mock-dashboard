package com.mockdashboard.backend.authorization.development;

import com.mockdashboard.backend.authorization.DevelopmentPermissionProvisioningService;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Component
@Profile("postgres & development-auth & !production")
@ConditionalOnProperty(
    prefix = "authorization.development-provisioning",
    name = "enabled",
    havingValue = "true"
)
@ConditionalOnProperty(
    prefix = "spring.main",
    name = "web-application-type",
    havingValue = "none"
)
public class DevelopmentPermissionProvisioningRunner implements ApplicationRunner {

    private static final Profiles DEVELOPMENT_PROVISIONING =
        Profiles.of("postgres & development-auth & !production");

    private final Environment environment;
    private final DevelopmentPermissionProvisioningService provisioningService;
    private final ObjectMapper objectMapper;
    private final ConfigurableApplicationContext applicationContext;

    public DevelopmentPermissionProvisioningRunner(
        Environment environment,
        DevelopmentPermissionProvisioningService provisioningService,
        ObjectMapper objectMapper,
        ConfigurableApplicationContext applicationContext
    ) {
        this.environment = environment;
        this.provisioningService = provisioningService;
        this.objectMapper = objectMapper;
        this.applicationContext = applicationContext;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        requireNonWebDevelopmentExecution();
        String action = environment.getRequiredProperty("authorization.development-provisioning.action");
        String expectedHost = environment.getRequiredProperty("EXPECTED_NEON_TEST_HOST");
        DevelopmentPermissionProvisioningService.DatabaseTarget target =
            provisioningService.confirmTarget(expectedHost);
        System.out.printf(
            "Verified database target: host=expected-target database=%s schema=%s ssl=%s channelBinding=%s%n",
            target.database(), target.schema(), target.ssl(), target.channelBinding()
        );

        switch (action) {
            case "inspect" -> provisioningService.listCandidates().forEach(candidate ->
                System.out.printf(
                    "ACTIVE user=%s organization=%s role=%s customerAssignments=%s%n",
                    candidate.userId(), candidate.organizationId(), candidate.role(), candidate.customerIds()
                )
            );
            case "provision" -> provision(expectedHost);
            case "provision-user-visibility" -> provisionUserVisibility(expectedHost);
            case "provision-customer-assignment-write" -> provisionCustomerAssignmentWrite(expectedHost);
            case "provision-user-role-update" -> provisionUserRoleUpdate(expectedHost);
            case "provision-user-manager-update" -> provisionUserManagerUpdate(expectedHost);
            case "provision-demo-profiles" -> provisionDemoProfiles(expectedHost);
            case "cleanup-demo-profiles" -> cleanupDemoProfiles(expectedHost);
            case "cleanup" -> cleanup(expectedHost);
            default -> throw new IllegalArgumentException(
                "Provisioning action must be inspect, provision, provision-user-visibility, "
                    + "provision-customer-assignment-write, provision-user-role-update, "
                    + "provision-user-manager-update, provision-demo-profiles, "
                    + "cleanup-demo-profiles, or cleanup."
            );
        }
        SpringApplication.exit(applicationContext);
    }

    private void provision(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProvisioningSnapshot snapshot = provisioningService.provision(
            expectedHost,
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.manager-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.subordinate-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.administrator-user-id")),
            environment.getRequiredProperty("authorization.development-provisioning.customer-id"),
            snapshotPath
        );
        System.out.printf(
            "Provisioned %d scoped grants for manager=%s; snapshot-id=%s%n",
            snapshot.provisionedGrants().size(), snapshot.managerUserId(), snapshotId
        );
        logCreatedGrants(snapshot);
    }

    private void cleanup(String expectedHost) throws IOException {
        UUID snapshotId = UUID.fromString(
            environment.getRequiredProperty("authorization.development-provisioning.snapshot-id")
        );
        Path snapshotPath = snapshotPath(snapshotId);
        if (Files.isSymbolicLink(snapshotPath) || !Files.isRegularFile(snapshotPath)) {
            throw new IllegalArgumentException("The provisioning snapshot file does not exist.");
        }
        DevelopmentProvisioningSnapshot snapshot =
            objectMapper.readValue(snapshotPath.toFile(), DevelopmentProvisioningSnapshot.class);
        DevelopmentPermissionProvisioningService.CleanupResult result =
            provisioningService.cleanup(expectedHost, snapshot);
        System.out.printf(
            "Cleanup complete: grantsRevoked=%d catalogFlagsRestored=%d; snapshot-id=%s retained%n",
            result.grantsRevoked(), result.catalogFlagsRestored(), snapshotId
        );
    }

    private void provisionUserVisibility(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProvisioningSnapshot snapshot = provisioningService.provisionUserVisibility(
            expectedHost,
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.manager-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.subordinate-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.administrator-user-id")),
            snapshotPath
        );
        System.out.printf(
            "Provisioned only users:read and customer-access:read for manager=%s at organization scope; snapshot-id=%s%n",
            snapshot.managerUserId(), snapshotId
        );
        logCreatedGrants(snapshot);
    }

    private void provisionCustomerAssignmentWrite(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProvisioningSnapshot snapshot = provisioningService.provisionCustomerAssignmentWrite(
            expectedHost,
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.manager-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.subordinate-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.administrator-user-id")),
            snapshotPath
        );
        System.out.printf(
            "Provisioned customer-access:update at organization scope for manager=%s; snapshot-id=%s%n",
            snapshot.managerUserId(), snapshotId
        );
        logCreatedGrants(snapshot);
    }

    private void provisionUserRoleUpdate(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProvisioningSnapshot snapshot = provisioningService.provisionUserRoleUpdate(
            expectedHost,
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.manager-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.subordinate-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.administrator-user-id")),
            snapshotPath
        );
        System.out.printf(
            "Provisioned users:role:update at organization scope for manager=%s; snapshot-id=%s%n",
            snapshot.managerUserId(), snapshotId
        );
        logCreatedGrants(snapshot);
    }

    private void provisionUserManagerUpdate(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProvisioningSnapshot snapshot = provisioningService.provisionUserManagerUpdate(
            expectedHost,
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.manager-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.subordinate-user-id")),
            UUID.fromString(environment.getRequiredProperty("authorization.development-provisioning.administrator-user-id")),
            snapshotPath
        );
        System.out.printf(
            "Provisioned users:manager:update at organization scope for manager=%s; snapshot-id=%s%n",
            snapshot.managerUserId(), snapshotId
        );
        logCreatedGrants(snapshot);
    }

    private void provisionDemoProfiles(String expectedHost) throws IOException {
        UUID snapshotId = UUID.randomUUID();
        Path snapshotPath = snapshotPath(snapshotId);
        System.out.printf("Preparing multi-profile recovery snapshot-id=%s%n", snapshotId);
        DevelopmentProfileProvisioningSnapshot snapshot = provisioningService.provisionDemoProfiles(
            expectedHost,
            requiredUserId("alice"),
            requiredUserId("bob"),
            requiredUserId("eva"),
            requiredUserId("jade"),
            snapshotPath
        );
        System.out.printf(
            "Provisioned %d scoped grants across %d development profiles; snapshot-id=%s%n",
            snapshot.provisionedGrants().size(),
            snapshot.provisionedRoles().size(),
            snapshotId
        );
        snapshot.provisionedGrants().forEach(this::logCreatedGrant);
    }

    private void cleanupDemoProfiles(String expectedHost) throws IOException {
        UUID snapshotId = UUID.fromString(
            environment.getRequiredProperty("authorization.development-provisioning.snapshot-id")
        );
        Path snapshotPath = snapshotPath(snapshotId);
        if (Files.isSymbolicLink(snapshotPath) || !Files.isRegularFile(snapshotPath)) {
            throw new IllegalArgumentException("The multi-profile provisioning snapshot file does not exist.");
        }
        DevelopmentProfileProvisioningSnapshot snapshot =
            objectMapper.readValue(snapshotPath.toFile(), DevelopmentProfileProvisioningSnapshot.class);
        DevelopmentPermissionProvisioningService.ProfileCleanupResult result =
            provisioningService.cleanupDemoProfiles(expectedHost, snapshot);
        System.out.printf(
            "Multi-profile cleanup complete: grantsRevoked=%d catalogFlagsRestored=%d "
                + "rolesRestored=%d; snapshot-id=%s retained%n",
            result.grantsRevoked(),
            result.catalogFlagsRestored(),
            result.rolesRestored(),
            snapshotId
        );
    }

    private UUID requiredUserId(String profileName) {
        return UUID.fromString(environment.getRequiredProperty(
            "authorization.development-provisioning." + profileName + "-user-id"
        ));
    }

    private void logCreatedGrants(DevelopmentProvisioningSnapshot snapshot) {
        snapshot.provisionedGrants().forEach(this::logCreatedGrant);
    }

    private void logCreatedGrant(DevelopmentProvisionedGrant grant) {
        System.out.printf(
            "Provisioned grant-id=%d permission=%s scope=%s:%s state-version=%d audit-event-id=%d%n",
            grant.grantId(),
            grant.permissionCode(),
            grant.scopeType(),
            grant.scopeId(),
            grant.resultingStateVersion(),
            grant.auditEventId()
        );
    }

    private Path snapshotPath(UUID snapshotId) throws IOException {
        String configuredDirectory = environment.getProperty(
            "authorization.development-provisioning.snapshot-directory",
            Path.of(".development-provisioning").toAbsolutePath().normalize().toString()
        );
        Path directory = Path.of(configuredDirectory).toAbsolutePath().normalize();
        boolean insideTarget = false;
        for (Path component : directory) {
            if ("target".equals(component.toString())) {
                insideTarget = true;
                break;
            }
        }
        if (insideTarget) {
            throw new IllegalArgumentException("Provisioning snapshots must be stored outside Maven target directories.");
        }
        Files.createDirectories(directory);
        if (Files.isSymbolicLink(directory)) {
            throw new IllegalArgumentException("Provisioning snapshot directory must not be a symbolic link.");
        }
        return directory.resolve(snapshotId + ".json");
    }

    private void requireNonWebDevelopmentExecution() {
        if (!environment.acceptsProfiles(DEVELOPMENT_PROVISIONING)
            || applicationContext instanceof WebApplicationContext
            || !"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type"))) {
            throw new IllegalStateException(
                "Development permission provisioning requires postgres + development-auth, excludes production, and must run as a non-web application."
            );
        }
    }
}
