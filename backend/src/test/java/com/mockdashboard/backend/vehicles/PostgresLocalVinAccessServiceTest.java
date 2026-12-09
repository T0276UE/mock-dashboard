package com.mockdashboard.backend.vehicles;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostgresLocalVinAccessServiceTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String CUSTOMER_A = "CUST-000124";
    private static final String CUSTOMER_B = "CUST-000208";

    private AuthenticatedMarketplaceUserService authenticatedUserService;
    private PermissionAuthorizationService authorizationService;
    private PermissionGrantRepository permissionGrantRepository;
    private IdentityRepository identityRepository;
    private PostgresAccessDataRepository repository;
    private PostgresLocalVinAccessService service;
    private UsernamePasswordAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        authenticatedUserService = mock(AuthenticatedMarketplaceUserService.class);
        authorizationService = mock(PermissionAuthorizationService.class);
        permissionGrantRepository = mock(PermissionGrantRepository.class);
        identityRepository = mock(IdentityRepository.class);
        repository = mock(PostgresAccessDataRepository.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        service = new PostgresLocalVinAccessService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            repository,
            environment
        );
        authentication = UsernamePasswordAuthenticationToken.authenticated(
            MarketplaceUserPrincipal.development(ACTOR_ID), null, List.of()
        );
        when(authenticatedUserService.requireCurrentUser(authentication)).thenReturn(
            new AuthenticatedMarketplaceUser(new DbAppUser(
                ACTOR_ID, ORGANIZATION_ID, "Actor", null, "ACTIVE"
            ))
        );
    }

    @Test
    void readWithoutCustomerFilterQueriesOnlyEffectiveAssignedCustomerScopes() {
        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of(CUSTOMER_A, CUSTOMER_B));
        when(repository.findLocalVinAccess(null, List.of(CUSTOMER_A, CUSTOMER_B), 100))
            .thenReturn(List.of(record("LV-1", CUSTOMER_A, "VIN1", "spoofed")));

        List<LocalVinAccessRecord> result =
            service.findLocalVinAccess(null, null, 100, authentication);

        assertEquals(1, result.size());
        verify(repository).findLocalVinAccess(null, List.of(CUSTOMER_A, CUSTOMER_B), 100);
    }

    @Test
    void explicitCustomerFilterIsCheckedBeforeRepositoryQuery() {
        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of(CUSTOMER_A));
        when(repository.findLocalVinAccess("VIN1", List.of(CUSTOMER_A), 10))
            .thenReturn(List.of(record("LV-1", CUSTOMER_A, "VIN1", null)));

        service.findLocalVinAccess("VIN1", " cust-000124 ", 10, authentication);

        verify(authorizationService).requireCustomerPermission(
            authentication, "vehicles:read", CUSTOMER_A
        );
        verify(repository).findLocalVinAccess("VIN1", List.of(CUSTOMER_A), 10);
    }

    @Test
    void missingReadPermissionOrUnauthorizedFilterReturnsForbiddenWithoutQuery() {
        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of());
        assertForbidden(() -> service.findLocalVinAccess(null, null, 100, authentication));
        verify(repository, never()).findLocalVinAccess(
            org.mockito.ArgumentMatchers.any(), anyList(), org.mockito.ArgumentMatchers.anyInt()
        );

        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of(CUSTOMER_A));
        when(authorizationService.requireCustomerPermission(
            authentication, "vehicles:read", CUSTOMER_B
        )).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        assertForbidden(() -> service.findLocalVinAccess(null, CUSTOMER_B, 100, authentication));
        verify(repository, never()).findLocalVinAccess(
            org.mockito.ArgumentMatchers.any(), anyList(), org.mockito.ArgumentMatchers.anyInt()
        );
    }

    @Test
    void invalidCustomerFilterIsBadRequestAndAssignmentRemovalRemovesReadScope() {
        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of(CUSTOMER_A));
        assertEquals(
            HttpStatus.BAD_REQUEST,
            assertThrows(ResponseStatusException.class, () ->
                service.findLocalVinAccess(null, "CUST-999999", 100, authentication)
            ).getStatusCode()
        );
        verify(repository, never()).findLocalVinAccess(
            org.mockito.ArgumentMatchers.any(), anyList(), org.mockito.ArgumentMatchers.anyInt()
        );

        when(authorizationService.authorizedCustomerIds(authentication, "vehicles:read"))
            .thenReturn(Set.of());
        assertForbidden(() -> service.findLocalVinAccess(null, null, 100, authentication));
    }

    @Test
    void authorizedBatchUsesPrincipalIdentityAndWritesOnlyAfterFullAuthorization() {
        UploadLocalVinAccessRequest request = new UploadLocalVinAccessRequest(List.of(
            record(" LV-1 ", CUSTOMER_A, " 1HGCM82633A764219 ", "forged-uploader"),
            record("LV-2", CUSTOMER_B, "1FTFW1E50NFA55217", "forged-uploader")
        ));
        when(repository.findExistingCustomerIdsForUpdate(List.of("LV-1", "LV-2"))).thenReturn(Map.of());
        when(repository.insertLocalVinAccess(org.mockito.ArgumentMatchers.anyList())).thenReturn(2);

        UploadLocalVinAccessResponse response = service.uploadLocalVinAccess(request, authentication);

        assertEquals(2, response.insertedCount());
        verify(identityRepository).lockCustomerAssignmentUsers(ACTOR_ID, ACTOR_ID);
        verify(permissionGrantRepository).lockStateForAuthorization(ACTOR_ID);
        verify(repository).lockVehicleIdsForUpload(List.of("LV-1", "LV-2"));
        var records = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(repository).insertLocalVinAccess(records.capture());
        @SuppressWarnings("unchecked")
        List<LocalVinAccessRecord> persisted = records.getValue();
        assertEquals(ACTOR_ID.toString(), persisted.get(0).uploaderUserId());
        assertEquals(ACTOR_ID.toString(), persisted.get(1).uploaderUserId());
    }

    @Test
    void mixedAuthorizedAndUnauthorizedBatchIsRejectedBeforeAnyUpsert() {
        UploadLocalVinAccessRequest request = new UploadLocalVinAccessRequest(List.of(
            record("LV-1", CUSTOMER_A, "1HGCM82633A764219", null),
            record("LV-2", CUSTOMER_B, "1FTFW1E50NFA55217", null)
        ));
        when(authorizationService.requireCustomerPermission(
            authentication, "vehicles:upload", CUSTOMER_B
        )).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

        assertForbidden(() -> service.uploadLocalVinAccess(request, authentication));

        verify(repository, never()).insertLocalVinAccess(org.mockito.ArgumentMatchers.anyList());
        verify(repository, never()).findExistingCustomerIdsForUpdate(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void existingVinOverwriteRequiresUploadPermissionForBothOldAndNewCustomers() {
        UploadLocalVinAccessRequest request = new UploadLocalVinAccessRequest(List.of(
            record("LV-1", CUSTOMER_A, "1HGCM82633A764219", null)
        ));
        when(repository.findExistingCustomerIdsForUpdate(List.of("LV-1")))
            .thenReturn(Map.of("LV-1", CUSTOMER_B));
        when(authorizationService.requireCustomerPermission(
            authentication, "vehicles:upload", CUSTOMER_B
        )).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));

        assertForbidden(() -> service.uploadLocalVinAccess(request, authentication));

        verify(authorizationService).requireCustomerPermission(
            authentication, "vehicles:upload", CUSTOMER_A
        );
        verify(authorizationService).requireCustomerPermission(
            authentication, "vehicles:upload", CUSTOMER_B
        );
        verify(repository, never()).insertLocalVinAccess(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void transactionalPersistenceFailuresAreNotConvertedToSuccess() {
        UploadLocalVinAccessRequest request = new UploadLocalVinAccessRequest(List.of(
            record("LV-1", CUSTOMER_A, "1HGCM82633A764219", null)
        ));
        when(repository.findExistingCustomerIdsForUpdate(List.of("LV-1"))).thenReturn(Map.of());
        DataAccessResourceFailureException failure =
            new DataAccessResourceFailureException("database failure");
        when(repository.insertLocalVinAccess(org.mockito.ArgumentMatchers.anyList())).thenThrow(failure);

        assertEquals(failure, assertThrows(DataAccessResourceFailureException.class, () ->
            service.uploadLocalVinAccess(request, authentication)
        ));
    }

    @Test
    void inactiveActorAndProductionProfileAreDenied() {
        when(authenticatedUserService.requireCurrentUser(authentication))
            .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        assertForbidden(() -> service.findLocalVinAccess(null, null, 100, authentication));

        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("postgres", "development-auth", "production");
        PostgresLocalVinAccessService productionService = new PostgresLocalVinAccessService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            repository,
            production
        );
        assertForbidden(() -> productionService.findLocalVinAccess(null, null, 100, authentication));
    }

    private LocalVinAccessRecord record(String vehicleId, String customerId, String vin, String uploaderId) {
        return new LocalVinAccessRecord(
            vehicleId, customerId, null, false, vin, null, null, null, null, null, uploaderId
        );
    }

    private void assertForbidden(Runnable operation) {
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(ResponseStatusException.class, operation::run).getStatusCode()
        );
    }
}
