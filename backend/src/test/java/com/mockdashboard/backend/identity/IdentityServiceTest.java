package com.mockdashboard.backend.identity;

import tools.jackson.databind.ObjectMapper;
import com.mockdashboard.backend.access.AccessUser;
import com.mockdashboard.backend.hierarchy.model.ManagementTreeHead;
import com.mockdashboard.backend.hierarchy.model.ManagementTreeSnapshot;
import com.mockdashboard.backend.identity.session.MeContextResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdentityServiceTest {

    @Mock
    private IdentityRepository identityRepository;

    private IdentityService identityService;

    @BeforeEach
    void setUp() {
        identityService = new IdentityService(identityRepository, new ObjectMapper());
    }

    @Test
    void requireUserById_rejectsInvalidUuid() {
        assertThatThrownBy(() -> identityService.requireUserById("not-a-uuid"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies((error) -> {
                ResponseStatusException ex = (ResponseStatusException) error;
                assertThat(ex.getStatusCode().value()).isEqualTo(400);
            });
    }

    @Test
    void requireUserById_rejectsInactiveUsers() {
        UUID userId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        DbAppUser inactiveUser = new DbAppUser(
            userId,
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "Alice Patel",
            "alice@example.com",
            "INACTIVE"
        );

        when(identityRepository.findUserById(eq(userId))).thenReturn(Optional.of(inactiveUser));

        assertThatThrownBy(() -> identityService.requireUserById(userId.toString()))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies((error) -> {
                ResponseStatusException ex = (ResponseStatusException) error;
                assertThat(ex.getStatusCode().value()).isEqualTo(403);
            });
    }

    @Test
    void buildSessionPreservesLegacyRoleAndPermissionResponseContractUntilApprovedGrantCutover() {
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID userId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        when(identityRepository.findUserProfileById(eq(userId))).thenReturn(Optional.of(new DbUserProfile(
            userId,
            organizationId,
            "Alice Patel",
            "alice@example.com",
            "ACTIVE",
            "admin",
            "[]",
            null,
            "active"
        )));
        when(identityRepository.findCustomerIdsForUser(eq(userId))).thenReturn(List.of("CUST-000124"));

        var response = identityService.buildSession(userId);

        assertThat(response.role()).isEqualTo("admin");
        assertThat(response.effectiveRoles()).containsExactly("user", "admin");
        assertThat(response.effectivePermissions()).containsExactly(
            "dashboard:view",
            "customers:manage",
            "vehicles:manage",
            "products:view",
            "users:manage"
        );
        assertThat(response.managedCustomerIds()).containsExactly("CUST-000124");
    }

    @Test
    void listAccessUsersUsesOrganizationScopedProfiles() {
        UUID organizationId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID userId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        when(identityRepository.findTreeHeadByOrganizationId(eq(organizationId))).thenReturn(Optional.empty());
        when(identityRepository.findActiveUserProfiles(eq(organizationId))).thenReturn(List.of(new DbUserProfile(
            userId,
            organizationId,
            "Alice Patel",
            "alice@example.com",
            "ACTIVE",
            "user",
            "[]",
            null,
            "active"
        )));
        when(identityRepository.findCustomerIdsForUser(eq(userId))).thenReturn(List.of());

        var users = identityService.listAccessUsers(organizationId);

        assertThat(users).extracting(AccessUser::userId).containsExactly(userId.toString());
        verify(identityRepository).findActiveUserProfiles(eq(organizationId));
        verify(identityRepository, never()).findActiveUserProfiles();
    }

    @Test
    void customerAssignmentIntersectionKeepsOnlyTargetAssignmentsAlsoHeldByActor() {
        UUID actorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(identityRepository.findCustomerIdsForUser(eq(actorId)))
            .thenReturn(List.of("CUSTOMER-A", "CUSTOMER-B"));
        when(identityRepository.findCustomerIdsForUser(eq(targetId)))
            .thenReturn(List.of("CUSTOMER-B", "CUSTOMER-C"));

        assertThat(identityService.intersectCustomerAssignments(actorId, targetId))
            .containsExactly("CUSTOMER-B");
    }

    @Test
    void selfCustomerAssignmentReadDoesNotApplyAnIntersection() {
        UUID actorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        when(identityRepository.findCustomerIdsForUser(eq(actorId)))
            .thenReturn(List.of("CUSTOMER-A", "CUSTOMER-B"));

        assertThat(identityService.intersectCustomerAssignments(actorId, actorId))
            .containsExactly("CUSTOMER-A", "CUSTOMER-B");
        verify(identityRepository).findCustomerIdsForUser(eq(actorId));
    }

    @Test
    void buildUserContext_buildsImmediateRelationsAndPathToRoot() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID managerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID userId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID directReportId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
        UUID peerId = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd4");

        when(identityRepository.findUserById(eq(userId))).thenReturn(Optional.of(new DbAppUser(
            userId,
            orgId,
            "Morgan Lee",
            "morgan@example.com",
            "ACTIVE"
        )));
        when(identityRepository.findUserProfileById(eq(userId))).thenReturn(Optional.of(new DbUserProfile(
            userId, orgId, "Morgan Lee", "morgan@example.com", "ACTIVE", "user", "[]", null, "active"
        )));
        when(identityRepository.findCustomerIdsForUser(eq(userId))).thenReturn(List.of("CUST-000124"));
        when(identityRepository.findTreeHeadByOrganizationId(eq(orgId))).thenReturn(Optional.of(new ManagementTreeHead(treeId, orgId, 1L)));
        when(identityRepository.findTreeSnapshot(eq(treeId), eq(1L))).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{" +
                "\"managerByUser\":{" +
                "\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1\":null," +
                "\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\":\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1\"," +
                "\"cccccccc-cccc-cccc-cccc-ccccccccccc3\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\"," +
                "\"dddddddd-dddd-dddd-dddd-ddddddddddd4\":\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1\"}" +
                "}",
            1
        )));

        MeContextResponse response = identityService.buildUserContext(userId);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.treeId()).isEqualTo(treeId);
        assertThat(response.treeVersion()).isEqualTo(1L);
        assertThat(response.managerUserId()).isEqualTo(managerId);
        assertThat(response.directReportUserIds()).containsExactly(directReportId);
        assertThat(response.peerUserIds()).containsExactly(peerId);
        assertThat(response.pathToRootUserIds()).containsExactly(managerId);
    }

    @Test
    void buildUserContext_rejectsCycleInManagerHierarchy() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID userId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID managerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");

        when(identityRepository.findUserById(eq(userId))).thenReturn(Optional.of(new DbAppUser(
            userId,
            orgId,
            "Morgan Lee",
            "morgan@example.com",
            "ACTIVE"
        )));
        when(identityRepository.findUserProfileById(eq(userId))).thenReturn(Optional.of(new DbUserProfile(
            userId, orgId, "Morgan Lee", "morgan@example.com", "ACTIVE", "user", "[]", null, "active"
        )));
        when(identityRepository.findCustomerIdsForUser(eq(userId))).thenReturn(List.of());
        when(identityRepository.findTreeHeadByOrganizationId(eq(orgId))).thenReturn(Optional.of(new ManagementTreeHead(treeId, orgId, 1L)));
        when(identityRepository.findTreeSnapshot(eq(treeId), eq(1L))).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{" +
                "\"managerByUser\":{" +
                "\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\"," +
                "\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\":\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1\"}" +
                "}",
            1
        )));

        assertThatThrownBy(() -> identityService.buildUserContext(userId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies((error) -> {
                ResponseStatusException ex = (ResponseStatusException) error;
                assertThat(ex.getStatusCode().value()).isEqualTo(422);
            });
    }

    @Test
    void buildUserContext_rejectsInvalidManagerUuid() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID userId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");

        when(identityRepository.findUserById(eq(userId))).thenReturn(Optional.of(new DbAppUser(
            userId,
            orgId,
            "Morgan Lee",
            "morgan@example.com",
            "ACTIVE"
        )));
        when(identityRepository.findUserProfileById(eq(userId))).thenReturn(Optional.of(new DbUserProfile(
            userId, orgId, "Morgan Lee", "morgan@example.com", "ACTIVE", "user", "[]", null, "active"
        )));
        when(identityRepository.findCustomerIdsForUser(eq(userId))).thenReturn(List.of());
        when(identityRepository.findTreeHeadByOrganizationId(eq(orgId))).thenReturn(Optional.of(new ManagementTreeHead(treeId, orgId, 1L)));
        when(identityRepository.findTreeSnapshot(eq(treeId), eq(1L))).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{" +
                "\"managerByUser\":{" +
                "\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\":\"not-a-uuid\"}" +
                "}",
            1
        )));

        assertThatThrownBy(() -> identityService.buildUserContext(userId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies((error) -> {
                ResponseStatusException ex = (ResponseStatusException) error;
                assertThat(ex.getStatusCode().value()).isEqualTo(422);
            });
    }

    @Test
    void buildManagementTree_managerViewStartsAtViewerAndHonorsDepth() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID managerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID reportId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID grandchildId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");

        when(identityRepository.findUserById(managerId)).thenReturn(Optional.of(user(managerId, orgId, "Manager")));
        when(identityRepository.findUserProfileById(managerId)).thenReturn(Optional.of(profile(managerId, orgId, "Manager", "user")));
        when(identityRepository.findTreeHeadByOrganizationId(orgId))
            .thenReturn(Optional.of(new ManagementTreeHead(treeId, orgId, 7L)));
        when(identityRepository.findTreeSnapshot(treeId, 7L)).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{\"managerByUser\":{" +
                "\"" + managerId + "\":null," +
                "\"" + reportId + "\":\"" + managerId + "\"," +
                "\"" + grandchildId + "\":\"" + reportId + "\"}}",
            1
        )));
        when(identityRepository.findUserProfilesByOrganizationId(orgId)).thenReturn(List.of(
            profile(managerId, orgId, "Manager", "user"),
            profile(reportId, orgId, "Direct Report", "user"),
            profile(grandchildId, orgId, "Grandchild", "user")
        ));

        ManagementTreeViewResponse response = identityService.buildManagementTree(managerId, 1);

        assertThat(response.viewType()).isEqualTo("manager");
        assertThat(response.rootUserId()).isEqualTo(managerId);
        assertThat(response.requestedDepth()).isEqualTo(1);
        assertThat(response.availableDepth()).isEqualTo(2);
        assertThat(response.root().children()).extracting(ManagementTreeNodeResponse::userId)
            .containsExactly(reportId);
        assertThat(response.root().children().getFirst().children()).isEmpty();
        assertThat(response.root().children().getFirst().hasMoreChildren()).isTrue();
    }

    @Test
    void buildManagementTree_administratorViewStartsAtManagerAndIncludesPeerBranches() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID rootManagerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID administratorId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID peerId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
        UUID administratorReportId = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd4");
        UUID peerReportId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee5");

        when(identityRepository.findUserById(administratorId))
            .thenReturn(Optional.of(user(administratorId, orgId, "Administrator")));
        when(identityRepository.findUserProfileById(administratorId))
            .thenReturn(Optional.of(profile(administratorId, orgId, "Administrator", "admin")));
        when(identityRepository.findTreeHeadByOrganizationId(orgId))
            .thenReturn(Optional.of(new ManagementTreeHead(treeId, orgId, 9L)));
        when(identityRepository.findTreeSnapshot(treeId, 9L)).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{\"managerByUser\":{" +
                "\"" + rootManagerId + "\":null," +
                "\"" + administratorId + "\":\"" + rootManagerId + "\"," +
                "\"" + peerId + "\":\"" + rootManagerId + "\"," +
                "\"" + administratorReportId + "\":\"" + administratorId + "\"," +
                "\"" + peerReportId + "\":\"" + peerId + "\"}}",
            1
        )));
        when(identityRepository.findUserProfilesByOrganizationId(orgId)).thenReturn(List.of(
            profile(rootManagerId, orgId, "Root Manager", "user"),
            profile(administratorId, orgId, "Administrator", "admin"),
            profile(peerId, orgId, "Peer", "user"),
            profile(administratorReportId, orgId, "Admin Report", "user"),
            profile(peerReportId, orgId, "Peer Report", "user")
        ));

        ManagementTreeViewResponse response = identityService.buildManagementTree(administratorId, null);

        assertThat(response.viewType()).isEqualTo("administrator");
        assertThat(response.rootUserId()).isEqualTo(rootManagerId);
        assertThat(response.requestedDepth()).isEqualTo(2);
        assertThat(response.availableDepth()).isEqualTo(2);
        assertThat(response.root().children()).extracting(ManagementTreeNodeResponse::userId)
            .containsExactly(administratorId, peerId);
        assertThat(response.root().children().get(0).children())
            .extracting(ManagementTreeNodeResponse::userId)
            .containsExactly(administratorReportId);
        assertThat(response.root().children().get(1).children())
            .extracting(ManagementTreeNodeResponse::userId)
            .containsExactly(peerReportId);
    }

    @Test
    void buildManagementTree_rejectsDepthOutsideSupportedRange() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID userId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");

        when(identityRepository.findUserById(userId)).thenReturn(Optional.of(user(userId, orgId, "Manager")));
        when(identityRepository.findUserProfileById(userId)).thenReturn(Optional.of(profile(userId, orgId, "Manager", "user")));

        assertThatThrownBy(() -> identityService.buildManagementTree(userId, 21))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void publishManagerChangeAppendsANewSnapshot() {
        UUID orgId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID actorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID managerId = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");

        when(identityRepository.findTreeHeadByOrganizationId(orgId)).thenReturn(
            Optional.of(new ManagementTreeHead(treeId, orgId, 4L)),
            Optional.of(new ManagementTreeHead(treeId, orgId, 5L))
        );
        when(identityRepository.findTreeSnapshot(treeId, 4L)).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{\"managerByUser\":{\"" + actorId + "\":null,\"" + targetId + "\":\"" + actorId + "\",\"" + managerId + "\":\"" + actorId + "\"}}",
            1
        )));
        when(identityRepository.findTreeSnapshot(treeId, 5L)).thenReturn(Optional.of(new ManagementTreeSnapshot(
            "{\"managerByUser\":{\"" + actorId + "\":null,\"" + targetId + "\":\"" + managerId + "\",\"" + managerId + "\":\"" + actorId + "\"}}",
            1
        )));
        when(identityRepository.publishManagementTreeSnapshot(eq(treeId), eq(4L), anyString(), eq(1), eq(actorId), anyString()))
            .thenReturn(5L);
        when(identityRepository.findUserProfileById(targetId)).thenReturn(Optional.of(profile(targetId, orgId, "Target", "user")));
        when(identityRepository.findCustomerIdsForUser(targetId)).thenReturn(List.of());

        DevUserSummaryResponse response = identityService.publishManagerChange(orgId, targetId, managerId, actorId);

        assertThat(response.managerUserId()).isEqualTo(managerId.toString());
        verify(identityRepository).publishManagementTreeSnapshot(eq(treeId), eq(4L), anyString(), eq(1), eq(actorId), anyString());
    }

    private DbAppUser user(UUID id, UUID organizationId, String name) {
        return new DbAppUser(id, organizationId, name, name.toLowerCase() + "@example.com", "ACTIVE");
    }

    private DbUserProfile profile(UUID id, UUID organizationId, String name, String role) {
        return new DbUserProfile(
            id,
            organizationId,
            name,
            name.toLowerCase() + "@example.com",
            "ACTIVE",
            role,
            "[]",
            null,
            "active"
        );
    }
}
