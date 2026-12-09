package com.mockdashboard.backend.hierarchy.service;

import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PostgresUserHierarchyServiceTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ORGANIZATION_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ROOT = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID MANAGER = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
    private static final UUID MEMBER = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
    private static final UUID PEER = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd4");
    private static final UUID CYCLE_A = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee5");
    private static final UUID CYCLE_B = UUID.fromString("ffffffff-ffff-ffff-ffff-fffffffffff6");

    private IdentityService identityService;
    private UserHierarchyService hierarchyService;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        hierarchyService = new UserHierarchyService(identityService, null);
        when(identityService.requireUserById(ROOT.toString())).thenReturn(user(ROOT, ORGANIZATION_ID));
        when(identityService.requireUserById(MANAGER.toString())).thenReturn(user(MANAGER, ORGANIZATION_ID));
        when(identityService.requireUserById(MEMBER.toString())).thenReturn(user(MEMBER, ORGANIZATION_ID));
        when(identityService.requireUserById(PEER.toString())).thenReturn(user(PEER, ORGANIZATION_ID));
        when(identityService.findUserStatuses(ORGANIZATION_ID)).thenReturn(Map.of(
            ROOT, "ACTIVE",
            MANAGER, "ACTIVE",
            MEMBER, "ACTIVE",
            PEER, "ACTIVE",
            CYCLE_A, "ACTIVE",
            CYCLE_B, "ACTIVE"
        ));
    }

    @Test
    void classifiesSelfDirectTransitiveAndUnrelatedUsersFromCurrentTree() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT
        )));

        assertEquals(ManagementRelationship.SELF, hierarchyService.relationship(ROOT, ROOT));
        assertEquals(ManagementRelationship.DIRECT_REPORT, hierarchyService.relationship(ROOT, MANAGER));
        assertEquals(ManagementRelationship.TRANSITIVE_DESCENDANT, hierarchyService.relationship(ROOT, MEMBER));
        assertEquals(ManagementRelationship.UNRELATED, hierarchyService.relationship(MANAGER, PEER));
    }

    @Test
    void reportsCrossOrganizationBeforeLoadingTheOtherOrganizationsHierarchy() {
        UUID foreignUserId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee5");
        when(identityService.requireUserById(foreignUserId.toString())).thenReturn(user(foreignUserId, OTHER_ORGANIZATION_ID));

        assertEquals(ManagementRelationship.CROSS_ORGANIZATION, hierarchyService.relationship(ROOT, foreignUserId));
    }

    @Test
    void failsClosedForMissingOrInvalidHierarchy() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.empty());
        assertEquals(ManagementRelationship.MISSING_HIERARCHY, hierarchyService.relationship(ROOT, MEMBER));

        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, MEMBER,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT
        )));
        assertEquals(ManagementRelationship.INVALID_HIERARCHY, hierarchyService.relationship(ROOT, MEMBER));
    }

    @Test
    void rejectsHierarchyReferencesOutsideTheActiveOrganization() {
        UUID foreignUserId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee5");
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, foreignUserId,
            PEER, ROOT
        )));

        assertEquals(ManagementRelationship.INVALID_HIERARCHY, hierarchyService.relationship(ROOT, MEMBER));
    }

    @Test
    void doesNotDenyValidRelationshipForAnUnrelatedCyclicBranch() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT,
            CYCLE_A, CYCLE_B,
            CYCLE_B, CYCLE_A
        )));

        assertEquals(ManagementRelationship.TRANSITIVE_DESCENDANT, hierarchyService.relationship(ROOT, MEMBER));
    }

    @Test
    void rejectsInactiveUsersOnTheRelationshipPath() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT
        )));
        when(identityService.findUserStatuses(ORGANIZATION_ID)).thenReturn(Map.of(
            ROOT, "ACTIVE",
            MANAGER, "INACTIVE",
            MEMBER, "ACTIVE",
            PEER, "ACTIVE"
        ));

        assertEquals(ManagementRelationship.INVALID_HIERARCHY, hierarchyService.relationship(ROOT, MEMBER));
    }

    @Test
    void resolvesVisibleUserIdsInOneSnapshotAndExcludesUnrelatedAndInvalidBranches() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT,
            CYCLE_A, CYCLE_B,
            CYCLE_B, CYCLE_A
        )));

        UserHierarchyService.VisibleUsers visible = hierarchyService.visibleUsers(MANAGER, ORGANIZATION_ID);

        assertEquals(Set.of(MANAGER, MEMBER), visible.userIds());
        assertEquals(Map.of(MEMBER, MANAGER), visible.managerByUser());
    }

    @Test
    void missingOrInvalidSnapshotLeavesOnlyIndependentlyAuthorizedSelfVisible() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.empty());
        assertEquals(
            Set.of(MANAGER),
            hierarchyService.visibleUsers(MANAGER, ORGANIZATION_ID).userIds()
        );

        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, MEMBER,
            MANAGER, ROOT,
            MEMBER, MANAGER
        )));
        assertEquals(
            Set.of(MANAGER),
            hierarchyService.visibleUsers(MANAGER, ORGANIZATION_ID).userIds()
        );
    }

    @Test
    void inactivePathAndCrossOrganizationReferencesDoNotExpandVisibility() {
        when(identityService.findCurrentManagerByUser(ORGANIZATION_ID)).thenReturn(Optional.of(tree(
            ROOT, null,
            MANAGER, ROOT,
            MEMBER, MANAGER,
            PEER, ROOT
        )));
        when(identityService.findUserStatuses(ORGANIZATION_ID)).thenReturn(Map.of(
            ROOT, "ACTIVE",
            MANAGER, "INACTIVE",
            MEMBER, "ACTIVE",
            PEER, "ACTIVE"
        ));

        assertEquals(
            Set.of(MANAGER),
            hierarchyService.visibleUsers(MANAGER, ORGANIZATION_ID).userIds()
        );
    }

    private DbAppUser user(UUID id, UUID organizationId) {
        return new DbAppUser(id, organizationId, "Test user", null, "ACTIVE");
    }

    private Map<UUID, UUID> tree(UUID... links) {
        Map<UUID, UUID> tree = new HashMap<>();
        for (int index = 0; index < links.length; index += 2) {
            tree.put(links[index], links[index + 1]);
        }
        return tree;
    }
}
