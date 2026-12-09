package com.mockdashboard.backend.customers.access;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerAssignmentWriteServiceTest {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID TARGET_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String CUSTOMER_A = "CUST-000124";
    private static final String CUSTOMER_B = "CUST-000208";
    private static final String CUSTOMER_C = "CUST-000311";

    private AuthenticatedMarketplaceUserService authenticatedUserService;
    private PermissionAuthorizationService permissionAuthorizationService;
    private IdentityRepository identityRepository;
    private PermissionGrantRepository permissionGrantRepository;
    private CustomerAssignmentWriteService service;
    private UsernamePasswordAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        authenticatedUserService = mock(AuthenticatedMarketplaceUserService.class);
        permissionAuthorizationService = mock(PermissionAuthorizationService.class);
        identityRepository = mock(IdentityRepository.class);
        permissionGrantRepository = mock(PermissionGrantRepository.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        service = new CustomerAssignmentWriteService(
            authenticatedUserService,
            permissionAuthorizationService,
            identityRepository,
            permissionGrantRepository,
            environment
        );

        authentication = UsernamePasswordAuthenticationToken.authenticated(
            MarketplaceUserPrincipal.development(ACTOR_ID),
            null,
            List.of()
        );
        AuthenticatedMarketplaceUser actor = new AuthenticatedMarketplaceUser(new DbAppUser(
            ACTOR_ID, ORGANIZATION_ID, "Manager", null, "ACTIVE"
        ));
        when(authenticatedUserService.requireCurrentUser(authentication)).thenReturn(actor);
        when(permissionAuthorizationService.requireCustomerAssignmentWriteTarget(authentication, TARGET_ID))
            .thenReturn(new DbAppUser(TARGET_ID, ORGANIZATION_ID, "Report", null, "ACTIVE"));
    }

    @Test
    void authorizedCustomerAdditionPersistsReplacementAndReturnsVisibleAssignments() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A), List.of(CUSTOMER_A, CUSTOMER_B));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertEquals(
            List.of(CUSTOMER_A, CUSTOMER_B),
            service.replaceCustomerAssignments(
                TARGET_ID.toString(),
                List.of(CUSTOMER_A, CUSTOMER_B),
                authentication
            )
        );

        verify(identityRepository).replaceCustomerAccessForUser(
            TARGET_ID, List.of(CUSTOMER_A, CUSTOMER_B), ACTOR_ID
        );
    }

    @Test
    void authorizedCustomerRemovalPersistsReplacement() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertEquals(
            List.of(CUSTOMER_A),
            service.replaceCustomerAssignments(TARGET_ID.toString(), List.of(CUSTOMER_A), authentication)
        );

        verify(identityRepository).replaceCustomerAccessForUser(TARGET_ID, List.of(CUSTOMER_A), ACTOR_ID);
    }

    @Test
    void unauthorizedAdditionIsRejectedWithoutPersistence() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID)).thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertForbidden(() -> service.replaceCustomerAssignments(
            TARGET_ID.toString(), List.of(CUSTOMER_A, CUSTOMER_C), authentication
        ));

        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void unauthorizedRemovalIsRejectedWithoutPersistence() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_C), List.of(CUSTOMER_A, CUSTOMER_C));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertForbidden(() -> service.replaceCustomerAssignments(
            TARGET_ID.toString(), List.of(CUSTOMER_A), authentication
        ));

        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void mixedAuthorizedAndUnauthorizedReplacementFailsAtomically() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID)).thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertForbidden(() -> service.replaceCustomerAssignments(
            TARGET_ID.toString(), List.of(CUSTOMER_B, CUSTOMER_C), authentication
        ));

        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void existingOutOfScopeAssignmentCannotBeSilentlyRemoved() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_C), List.of(CUSTOMER_A, CUSTOMER_C));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertForbidden(() -> service.replaceCustomerAssignments(
            TARGET_ID.toString(), List.of(CUSTOMER_A, CUSTOMER_B), authentication
        ));

        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void unchangedOutOfScopeAssignmentIsPreservedAndNotReturned() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(
                List.of(CUSTOMER_A, CUSTOMER_C),
                List.of(CUSTOMER_A, CUSTOMER_C),
                List.of(CUSTOMER_A, CUSTOMER_C)
            );
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        assertEquals(
            List.of(CUSTOMER_A),
            service.replaceCustomerAssignments(
                TARGET_ID.toString(), List.of(CUSTOMER_A, CUSTOMER_C), authentication
            )
        );

        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void invalidCustomerIdIsRejectedWithoutEchoingTheId() {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
            service.replaceCustomerAssignments(
                TARGET_ID.toString(), List.of("PRIVATE-CUSTOMER-ID"), authentication
            )
        );

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        org.junit.jupiter.api.Assertions.assertFalse(exception.getReason().contains("PRIVATE-CUSTOMER-ID"));
        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void assignmentSnapshotsAreRecheckedAfterAuthorizationLocks() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(), List.of(), List.of(CUSTOMER_A));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A));

        service.replaceCustomerAssignments(TARGET_ID.toString(), List.of(CUSTOMER_A), authentication);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(
            identityRepository, permissionGrantRepository, permissionAuthorizationService
        );
        order.verify(permissionAuthorizationService)
            .requireCustomerAssignmentWriteTarget(authentication, TARGET_ID);
        order.verify(identityRepository).findCustomerIdsForUser(TARGET_ID);
        order.verify(identityRepository).findCustomerIdsForUser(ACTOR_ID);
        order.verify(identityRepository).lockCustomerAssignmentUsers(ACTOR_ID, TARGET_ID);
        order.verify(identityRepository).lockManagementTreeHead(ORGANIZATION_ID);
        order.verify(permissionGrantRepository).lockStateForAuthorization(ACTOR_ID);
        order.verify(permissionAuthorizationService)
            .requireCustomerAssignmentWriteTarget(authentication, TARGET_ID);
        order.verify(identityRepository).findCustomerIdsForUser(TARGET_ID);
        order.verify(identityRepository).findCustomerIdsForUser(ACTOR_ID);
        order.verify(identityRepository).replaceCustomerAccessForUser(
            TARGET_ID, List.of(CUSTOMER_A), ACTOR_ID
        );
    }

    @Test
    void concurrentAssignmentChangeReturnsConflictInsteadOfOverwriting() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A, CUSTOMER_B));
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A, CUSTOMER_B), List.of(CUSTOMER_A, CUSTOMER_B));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () ->
            service.replaceCustomerAssignments(
                TARGET_ID.toString(), List.of(CUSTOMER_A, CUSTOMER_C), authentication
            )
        );

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(identityRepository, never()).replaceCustomerAccessForUser(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void persistenceFailurePropagatesWithoutReturningSuccess() {
        when(identityRepository.findCustomerIdsForUser(TARGET_ID))
            .thenReturn(List.of(), List.of());
        when(identityRepository.findCustomerIdsForUser(ACTOR_ID))
            .thenReturn(List.of(CUSTOMER_A), List.of(CUSTOMER_A));
        DataAccessResourceFailureException failure =
            new DataAccessResourceFailureException("database unavailable");
        when(identityRepository.replaceCustomerAccessForUser(
            TARGET_ID, List.of(CUSTOMER_A), ACTOR_ID
        )).thenThrow(failure);

        org.junit.jupiter.api.Assertions.assertSame(failure, assertThrows(
            DataAccessResourceFailureException.class,
            () -> service.replaceCustomerAssignments(
                TARGET_ID.toString(), List.of(CUSTOMER_A), authentication
            )
        ));
    }

    @Test
    void writesAreDeniedOutsideDevelopmentAuth() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("postgres", "production", "development-auth");
        CustomerAssignmentWriteService productionService = new CustomerAssignmentWriteService(
            authenticatedUserService,
            permissionAuthorizationService,
            identityRepository,
            permissionGrantRepository,
            production
        );

        assertForbidden(() -> productionService.replaceCustomerAssignments(
            TARGET_ID.toString(), List.of(CUSTOMER_A), authentication
        ));
    }

    private void assertForbidden(Runnable operation) {
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(ResponseStatusException.class, operation::run).getStatusCode()
        );
    }
}
