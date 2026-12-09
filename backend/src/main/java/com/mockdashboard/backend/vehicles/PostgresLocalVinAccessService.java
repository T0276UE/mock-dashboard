package com.mockdashboard.backend.vehicles;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.IdentityRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@Profile("postgres")
public class PostgresLocalVinAccessService {

    private static final Profiles DEVELOPMENT_AUTH =
        Profiles.of("postgres & development-auth & !production");
    private static final String READ_PERMISSION = "vehicles:read";
    private static final String UPLOAD_PERMISSION = "vehicles:upload";

    private final AuthenticatedMarketplaceUserService authenticatedUserService;
    private final PermissionAuthorizationService permissionAuthorizationService;
    private final PermissionGrantRepository permissionGrantRepository;
    private final IdentityRepository identityRepository;
    private final PostgresAccessDataRepository repository;
    private final Environment environment;

    public PostgresLocalVinAccessService(
        AuthenticatedMarketplaceUserService authenticatedUserService,
        PermissionAuthorizationService permissionAuthorizationService,
        PermissionGrantRepository permissionGrantRepository,
        IdentityRepository identityRepository,
        PostgresAccessDataRepository repository,
        Environment environment
    ) {
        this.authenticatedUserService = authenticatedUserService;
        this.permissionAuthorizationService = permissionAuthorizationService;
        this.permissionGrantRepository = permissionGrantRepository;
        this.identityRepository = identityRepository;
        this.repository = repository;
        this.environment = environment;
    }

    @Transactional(readOnly = true)
    public List<LocalVinAccessRecord> findLocalVinAccess(
        String vin,
        String requestedCustomerId,
        int limit,
        Authentication authentication
    ) {
        requireDevelopmentAuth();
        authenticatedUserService.requireCurrentUser(authentication);

        Set<String> authorizedCustomerIds =
            permissionAuthorizationService.authorizedCustomerIds(authentication, READ_PERMISSION);
        if (authorizedCustomerIds.isEmpty()) {
            throw forbidden();
        }

        List<String> queryCustomerIds;
        if (requestedCustomerId == null || requestedCustomerId.isBlank()) {
            queryCustomerIds = authorizedCustomerIds.stream().sorted().toList();
        } else {
            String customerId = requestedCustomerId.trim().toUpperCase(Locale.ROOT);
            if (!CustomerCatalog.containsCustomerId(customerId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid customer filter.");
            }
            permissionAuthorizationService.requireCustomerPermission(
                authentication,
                READ_PERMISSION,
                customerId
            );
            queryCustomerIds = List.of(customerId);
        }
        return repository.findLocalVinAccess(vin, queryCustomerIds, limit);
    }

    @Transactional
    public UploadLocalVinAccessResponse uploadLocalVinAccess(
        UploadLocalVinAccessRequest request,
        Authentication authentication
    ) {
        requireDevelopmentAuth();
        var actor = authenticatedUserService.requireCurrentUser(authentication);
        UploadLocalVinAccessRequest normalized =
            LocalVinUploadSupport.forAuthenticatedUser(request, actor.userId());
        List<String> requestedCustomerIds = normalized.records().stream()
            .map(LocalVinAccessRecord::customerId)
            .distinct()
            .sorted()
            .toList();

        identityRepository.lockCustomerAssignmentUsers(actor.userId(), actor.userId());
        permissionGrantRepository.lockStateForAuthorization(actor.userId());
        requestedCustomerIds.forEach(customerId ->
            permissionAuthorizationService.requireCustomerPermission(
                authentication,
                UPLOAD_PERMISSION,
                customerId
            )
        );

        List<String> vehicleIds = normalized.records().stream()
            .map(LocalVinAccessRecord::vehicleId)
            .toList();
        repository.lockVehicleIdsForUpload(vehicleIds);
        Map<String, String> existingCustomerByVehicleId =
            repository.findExistingCustomerIdsForUpdate(vehicleIds);

        List<String> existingCustomerIds = existingCustomerByVehicleId.values().stream()
            .map(customerId -> customerId == null ? null : customerId.trim().toUpperCase(Locale.ROOT))
            .distinct()
            .toList();
        for (String existingCustomerId : existingCustomerIds) {
            if (existingCustomerId == null || !CustomerCatalog.containsCustomerId(existingCustomerId)) {
                throw forbidden();
            }
            permissionAuthorizationService.requireCustomerPermission(
                authentication,
                UPLOAD_PERMISSION,
                existingCustomerId
            );
        }

        return new UploadLocalVinAccessResponse(repository.insertLocalVinAccess(normalized.records()));
    }

    private void requireDevelopmentAuth() {
        if (!environment.acceptsProfiles(DEVELOPMENT_AUTH)) {
            throw forbidden();
        }
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(
            HttpStatus.FORBIDDEN,
            "The required permission or customer scope is not granted."
        );
    }
}
