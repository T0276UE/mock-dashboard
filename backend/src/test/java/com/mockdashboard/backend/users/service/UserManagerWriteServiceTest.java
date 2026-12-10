package com.mockdashboard.backend.users.service;

import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.PermissionGrantRepository;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUser;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.identity.IdentityRepository;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserManagerWriteServiceTest {

    private static final UUID ACTOR_ID = id("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID TARGET_ID = id("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    private static final UUID CANDIDATE_ID = id("cccccccc-cccc-cccc-cccc-ccccccccccc3");
    private static final UUID LEAF_ID = id("dddddddd-dddd-dddd-dddd-ddddddddddd4");
    private static final UUID UNRELATED_ID = id("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee5");
    private static final UUID ORGANIZATION_ID = id("11111111-1111-1111-1111-111111111111");

    private AuthenticatedMarketplaceUserService authenticatedUserService;
    private PermissionAuthorizationService authorizationService;
    private PermissionGrantRepository permissionGrantRepository;
    private IdentityRepository identityRepository;
    private IdentityService identityService;
    private UserHierarchyService hierarchyService;
    private UserManagerWriteService service;
    private UsernamePasswordAuthenticationToken authentication;
    private Map<UUID, UUID> currentTree;

    @BeforeEach
    void setUp() {
        authenticatedUserService = mock(AuthenticatedMarketplaceUserService.class);
        authorizationService = mock(PermissionAuthorizationService.class);
        permissionGrantRepository = mock(PermissionGrantRepository.class);
        identityRepository = mock(IdentityRepository.class);
        identityService = mock(IdentityService.class);
        hierarchyService = mock(UserHierarchyService.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("postgres", "development-auth");
        service = new UserManagerWriteService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            identityService,
            hierarchyService,
            environment
        );
        authentication = UsernamePasswordAuthenticationToken.authenticated(
            MarketplaceUserPrincipal.development(ACTOR_ID),
            null,
            List.of()
        );
        when(authenticatedUserService.requireCurrentUser(authentication)).thenReturn(
            new AuthenticatedMarketplaceUser(user(ACTOR_ID, ORGANIZATION_ID))
        );
        doReturn(user(TARGET_ID, ORGANIZATION_ID))
            .when(authorizationService).requireUserManagerUpdateTarget(authentication, TARGET_ID);
        currentTree = new HashMap<>();
        currentTree.put(ACTOR_ID, null);
        currentTree.put(TARGET_ID, ACTOR_ID);
        currentTree.put(CANDIDATE_ID, ACTOR_ID);
        currentTree.put(LEAF_ID, TARGET_ID);
        currentTree.put(UNRELATED_ID, null);
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID))
            .thenReturn(Optional.of(currentTree));
        when(identityService.findUserStatuses(ORGANIZATION_ID)).thenReturn(Map.of(
            ACTOR_ID, "ACTIVE",
            TARGET_ID, "ACTIVE",
            CANDIDATE_ID, "ACTIVE",
            LEAF_ID, "ACTIVE",
            UNRELATED_ID, "ACTIVE"
        ));
        when(identityService.requireUserById(CANDIDATE_ID.toString()))
            .thenReturn(user(CANDIDATE_ID, ORGANIZATION_ID));
        when(identityService.requireUserById(ACTOR_ID.toString()))
            .thenReturn(user(ACTOR_ID, ORGANIZATION_ID));
        when(identityService.requireUserById(UNRELATED_ID.toString()))
            .thenReturn(user(UNRELATED_ID, ORGANIZATION_ID));
        when(hierarchyService.relationship(ACTOR_ID, TARGET_ID))
            .thenReturn(ManagementRelationship.TRANSITIVE_DESCENDANT);
        when(identityService.publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        )).thenReturn(summary(CANDIDATE_ID));
    }

    @Test
    void authorizedDescendantCanReparentWithinTheActorsExistingManagementBoundary() {
        DevUserSummaryResponse result = service.updateManager(
            TARGET_ID.toString(), CANDIDATE_ID, authentication
        );

        assertEquals(CANDIDATE_ID.toString(), result.managerUserId());
        var order = inOrder(identityRepository, permissionGrantRepository, authorizationService);
        order.verify(identityRepository).lockHierarchyMutationUsers(
            List.of(ACTOR_ID, TARGET_ID, CANDIDATE_ID)
        );
        order.verify(identityRepository).lockManagementTreeHeadForUpdate(ORGANIZATION_ID);
        order.verify(permissionGrantRepository).lockStateForAuthorization(ACTOR_ID);
        order.verify(authorizationService).requireUserManagerUpdateTarget(authentication, TARGET_ID);
        verify(identityService).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );
    }

    @Test
    void managerCanRemainTheActorButCannotRemoveTheRelationship() {
        when(identityService.buildRoleUpdateSummary(TARGET_ID)).thenReturn(summary(ACTOR_ID));
        DevUserSummaryResponse result = service.updateManager(TARGET_ID.toString(), ACTOR_ID, authentication);
        assertEquals(ACTOR_ID.toString(), result.managerUserId());
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, ACTOR_ID, ACTOR_ID
        );
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), null, authentication));
    }

    @Test
    void missingPermissionOrUnrelatedTargetCannotPublish() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
            .when(authorizationService).requireUserManagerUpdateTarget(authentication, TARGET_ID);
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );

        doReturn(user(TARGET_ID, ORGANIZATION_ID))
            .when(authorizationService).requireUserManagerUpdateTarget(authentication, TARGET_ID);
        when(hierarchyService.relationship(ACTOR_ID, TARGET_ID)).thenReturn(ManagementRelationship.UNRELATED);
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );
    }

    @Test
    void unrelatedCrossOrganizationAndCycleCreatingManagersAreDenied() {
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), UNRELATED_ID, authentication));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, UNRELATED_ID, ACTOR_ID
        );

        UUID foreignManager = id("ffffffff-ffff-ffff-ffff-ffffffffffff");
        when(identityService.requireUserById(foreignManager.toString()))
            .thenReturn(user(foreignManager, id("22222222-2222-2222-2222-222222222222")));
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), foreignManager, authentication));

        when(identityService.requireUserById(LEAF_ID.toString())).thenReturn(user(LEAF_ID, ORGANIZATION_ID));
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), LEAF_ID, authentication));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, LEAF_ID, ACTOR_ID
        );
    }

    @Test
    void invalidOrAuthorityExpandingHierarchyIsDenied() {
        Map<UUID, UUID> missingActiveUser = new HashMap<>(currentTree);
        missingActiveUser.remove(UNRELATED_ID);
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID))
            .thenReturn(Optional.of(missingActiveUser));
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication));

        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID))
            .thenReturn(Optional.of(currentTree));
        Map<UUID, String> statuses = new HashMap<>(Map.of(
            ACTOR_ID, "ACTIVE",
            TARGET_ID, "ACTIVE",
            CANDIDATE_ID, "ACTIVE",
            LEAF_ID, "ACTIVE",
            UNRELATED_ID, "ACTIVE"
        ));
        statuses.remove(UNRELATED_ID);
        when(identityService.findUserStatuses(ORGANIZATION_ID)).thenReturn(statuses);
        assertForbidden(() -> service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );
    }

    @Test
    void actorCannotModifySelfAndProductionCannotUseTheProvisionalOperation() {
        assertForbidden(() -> service.updateManager(ACTOR_ID.toString(), CANDIDATE_ID, authentication));
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("postgres", "development-auth", "production");
        UserManagerWriteService productionService = new UserManagerWriteService(
            authenticatedUserService,
            authorizationService,
            permissionGrantRepository,
            identityRepository,
            identityService,
            hierarchyService,
            production
        );
        assertForbidden(() -> productionService.updateManager(
            TARGET_ID.toString(), CANDIDATE_ID, authentication
        ));
        verify(identityService, never()).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );
    }

    @Test
    void competingHierarchyChangesWaitAtTheExclusiveHeadLockBeforeReadingTheSnapshot() throws Exception {
        ReentrantLock simulatedHeadLock = new ReentrantLock(true);
        CountDownLatch firstSnapshotRead = new CountDownLatch(1);
        CountDownLatch releaseFirstRead = new CountDownLatch(1);
        CountDownLatch secondLockAttempt = new CountDownLatch(1);
        AtomicInteger snapshotReads = new AtomicInteger();
        doAnswer(invocation -> {
            if (Thread.currentThread().getName().equals("manager-writer-2")) {
                secondLockAttempt.countDown();
            }
            simulatedHeadLock.lock();
            return null;
        }).when(identityRepository).lockManagementTreeHeadForUpdate(ORGANIZATION_ID);
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenAnswer(invocation -> {
            if (snapshotReads.incrementAndGet() == 1) {
                firstSnapshotRead.countDown();
                if (!releaseFirstRead.await(2, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to release the first manager writer.");
                }
            }
            return Optional.of(currentTree);
        });
        doAnswer(invocation -> {
            try {
                return summary(CANDIDATE_ID);
            } finally {
                simulatedHeadLock.unlock();
            }
        }).when(identityService).publishManagerChange(
            ORGANIZATION_ID, TARGET_ID, CANDIDATE_ID, ACTOR_ID
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var firstWriter = executor.submit(() -> {
                Thread.currentThread().setName("manager-writer-1");
                return service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication);
            });
            assertTrue(firstSnapshotRead.await(2, TimeUnit.SECONDS));
            var secondWriter = executor.submit(() -> {
                Thread.currentThread().setName("manager-writer-2");
                return service.updateManager(TARGET_ID.toString(), CANDIDATE_ID, authentication);
            });
            assertTrue(secondLockAttempt.await(2, TimeUnit.SECONDS));
            assertEquals(1, snapshotReads.get());

            releaseFirstRead.countDown();
            firstWriter.get(2, TimeUnit.SECONDS);
            secondWriter.get(2, TimeUnit.SECONDS);
            assertEquals(2, snapshotReads.get());
        } finally {
            releaseFirstRead.countDown();
            executor.shutdownNow();
        }
    }

    private static UUID id(String value) {
        return UUID.fromString(value);
    }

    private DbAppUser user(UUID userId, UUID organizationId) {
        return new DbAppUser(userId, organizationId, "User", null, "ACTIVE");
    }

    private DevUserSummaryResponse summary(UUID managerId) {
        return new DevUserSummaryResponse(
            TARGET_ID, ORGANIZATION_ID, "Target", null, "active", "user",
            List.of(), managerId.toString(), List.of()
        );
    }

    private void assertForbidden(Runnable operation) {
        assertEquals(
            HttpStatus.FORBIDDEN,
            assertThrows(ResponseStatusException.class, operation::run).getStatusCode()
        );
    }
}
