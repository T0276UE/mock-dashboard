package com.mockdashboard.backend.access;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.customers.access.CustomerAssignmentWriteService;
import com.mockdashboard.backend.hierarchy.model.ManagementRelationship;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.users.service.UserManagerWriteService;
import com.mockdashboard.backend.config.CsrfTokenController;
import com.mockdashboard.backend.config.SecurityConfig;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.session.DevSessionController;
import com.mockdashboard.backend.identity.session.DevSessionResponse;
import com.mockdashboard.backend.identity.session.SessionMeResponse;
import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.users.service.UserRoleWriteService;
import com.mockdashboard.backend.vehicles.PostgresAccessDataController;
import com.mockdashboard.backend.vehicles.PostgresLocalVinAccessService;
import com.mockdashboard.backend.vehicles.UploadLocalVinAccessRequest;
import com.mockdashboard.backend.vehicles.UploadLocalVinAccessResponse;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
    PostgresAccessController.class,
    PostgresAccessDataController.class,
    DevSessionController.class,
    CsrfTokenController.class
})
@AutoConfigureMockMvc
@Import({
    SecurityConfig.class,
    AuthenticatedMarketplaceUserService.class,
    PermissionAuthorizationService.class,
    UserHierarchyService.class
})
@ActiveProfiles({"postgres", "development-auth"})
class PostgresUserListAuthorizationIntegrationTest {

    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private IdentityService identityService;

    @MockitoBean
    private CustomerAssignmentWriteService customerAssignmentWriteService;

    @MockitoBean
    private UserRoleWriteService userRoleWriteService;

    @MockitoBean
    private UserManagerWriteService userManagerWriteService;

    @MockitoBean
    private PostgresLocalVinAccessService localVinAccessService;

    @MockitoBean
    private EffectivePermissionsResolver permissionsResolver;

    @MockitoBean
    private UserHierarchyService hierarchyService;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        when(identityService.requireUserById(USER_ID.toString())).thenReturn(new DbAppUser(
            USER_ID,
            ORGANIZATION_ID,
            "Alex User",
            "alex@example.test",
            "ACTIVE"
        ));
        when(identityService.buildSession(USER_ID)).thenReturn(new SessionMeResponse(
            USER_ID.toString(),
            "Alex User",
            "admin",
            "active",
            List.of("user", "admin"),
            List.of("legacy:permission"),
            List.of("CUSTOMER-1")
        ));
        when(hierarchyService.visibleUsers(USER_ID, ORGANIZATION_ID))
            .thenReturn(new UserHierarchyService.VisibleUsers(Set.of(USER_ID), Map.of()));
    }

    @Test
    void managerAndVinWritesRequireAuthenticatedSessionAndCsrf() throws Exception {
        MockHttpSession session = establishAdminSession();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/manager", USER_ID)
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"managerUserId\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\"}"))
            .andExpect(status().isForbidden());

        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/security/csrf").session(session))
            .andExpect(status().isOk())
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(
            tokenResponse.getResponse().getContentAsString(), "$.token"
        );
        Cookie cookie = tokenResponse.getResponse().getCookie("XSRF-TOKEN");
        when(userManagerWriteService.updateManager(
            eq(USER_ID.toString()),
            eq(UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2")),
            org.mockito.ArgumentMatchers.any()
        )).thenReturn(new DevUserSummaryResponse(
            USER_ID, ORGANIZATION_ID, "Alex User", "alex@example.test", "active", "user",
            List.of(), "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2", List.of()
        ));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/manager", USER_ID)
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"managerUserId\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\"}"))
            .andExpect(status().isOk());

        when(localVinAccessService.uploadLocalVinAccess(
            org.mockito.ArgumentMatchers.any(UploadLocalVinAccessRequest.class),
            org.mockito.ArgumentMatchers.any()
        )).thenReturn(new UploadLocalVinAccessResponse(1));
        String body = """
            {"records":[{"vehicleId":"LV-1","customerId":"CUST-000124","vin":"1HGCM82633A764219"}]}
            """;
        mockMvc.perform(post("/api/v1/local-vin-access")
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(1));
    }

    @Test
    void missingAuthenticationGets401() throws Exception {
        mockMvc.perform(get("/api/v1/users"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/{userId}/customers", USER_ID))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/local-vin-access"))
            .andExpect(status().isUnauthorized());
        MvcResult unauthenticatedToken = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        String unauthenticatedCsrfValue = com.jayway.jsonpath.JsonPath.read(
            unauthenticatedToken.getResponse().getContentAsString(), "$.token"
        );
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/customers", USER_ID)
                .cookie(unauthenticatedToken.getResponse().getCookie("XSRF-TOKEN"))
                .header("X-XSRF-TOKEN", unauthenticatedCsrfValue)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerIds\":[]}"))
            .andExpect(status().isUnauthorized());

        verify(permissionsResolver, never()).hasPermission(
            eq(USER_ID),
            eq("users:read"),
            eq("organization"),
            eq(ORGANIZATION_ID.toString())
        );
    }

    @Test
    void matchingOrganizationGrantReturnsOnlyOrganizationScopedRowsAndIgnoresActorHeader() throws Exception {
        when(permissionsResolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(true);
        when(identityService.listAccessUsers(ORGANIZATION_ID, Set.of(USER_ID), Map.of())).thenReturn(List.of(
            new AccessUser(USER_ID.toString(), "Alex User", "alex@example.test", null, "admin", List.of(), "active")
        ));
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/users")
                .session(session)
                .header("X-User-ID", "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].userId").value(USER_ID.toString()))
            .andExpect(jsonPath("$[1]").doesNotExist());

        verify(permissionsResolver).hasPermission(
            USER_ID,
            "users:read",
            "organization",
            ORGANIZATION_ID.toString()
        );
        verify(identityService).listAccessUsers(ORGANIZATION_ID, Set.of(USER_ID), Map.of());
    }

    @Test
    void administratorRoleWithoutDirectGrantGets403() throws Exception {
        when(permissionsResolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(false);
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/users").session(session))
            .andExpect(status().isForbidden());

        verify(identityService, never()).listAccessUsers(
            eq(ORGANIZATION_ID),
            org.mockito.ArgumentMatchers.anySet(),
            org.mockito.ArgumentMatchers.anyMap()
        );
    }

    @Test
    void hierarchyVisibilityFiltersReturnedUserIds() throws Exception {
        UUID directReport = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        UUID descendant = UUID.fromString("cccccccc-cccc-cccc-cccc-ccccccccccc3");
        UUID unrelated = UUID.fromString("dddddddd-dddd-dddd-dddd-ddddddddddd4");
        Set<UUID> visibleIds = Set.of(USER_ID, directReport, descendant);
        Map<UUID, UUID> managers = Map.of(directReport, USER_ID, descendant, directReport);
        when(permissionsResolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(true);
        when(hierarchyService.visibleUsers(USER_ID, ORGANIZATION_ID))
            .thenReturn(new UserHierarchyService.VisibleUsers(visibleIds, managers));
        when(identityService.listAccessUsers(ORGANIZATION_ID, visibleIds, managers)).thenReturn(List.of(
            new AccessUser(USER_ID.toString(), "Alex", null, null, "user", List.of(), "active"),
            new AccessUser(directReport.toString(), "Direct", null, USER_ID.toString(), "user", List.of(), "active"),
            new AccessUser(descendant.toString(), "Descendant", null, directReport.toString(), "user", List.of(), "active")
        ));

        mockMvc.perform(get("/api/v1/users").session(establishAdminSession()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].userId").value(USER_ID.toString()))
            .andExpect(jsonPath("$[1].userId").value(directReport.toString()))
            .andExpect(jsonPath("$[2].userId").value(descendant.toString()))
            .andExpect(jsonPath("$[3]").doesNotExist());

        verify(identityService).listAccessUsers(ORGANIZATION_ID, visibleIds, managers);
        org.junit.jupiter.api.Assertions.assertFalse(visibleIds.contains(unrelated));
    }

    @Test
    void authorizedCustomerAccessReturnsOnlyCurrentAssignmentIntersection() throws Exception {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(permissionsResolver.hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Direct report", "direct@example.test", "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId)).thenReturn(
            ManagementRelationship.DIRECT_REPORT
        );
        when(identityService.intersectCustomerAssignments(USER_ID, targetId))
            .thenReturn(List.of("CUSTOMER-A"));

        mockMvc.perform(get("/api/v1/users/{userId}/customers", targetId)
                .session(establishAdminSession()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0]").value("CUSTOMER-A"))
            .andExpect(jsonPath("$[1]").doesNotExist());

        verify(identityService).intersectCustomerAssignments(USER_ID, targetId);
    }

    @Test
    void customerAccessReadRequiresGrantEvenForAdministrator() throws Exception {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(permissionsResolver.hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(false);

        mockMvc.perform(get("/api/v1/users/{userId}/customers", targetId)
                .session(establishAdminSession()))
            .andExpect(status().isForbidden());

        verify(identityService, never()).intersectCustomerAssignments(USER_ID, targetId);
        verify(identityService, never()).requireUserById(targetId.toString());
    }

    @Test
    void unrelatedCustomerAccessIsDeniedAndAssignmentMutationRemainsDenied() throws Exception {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(permissionsResolver.hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Unrelated", null, "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.UNRELATED);
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/users/{userId}/customers", targetId).session(session))
            .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/customers", targetId)
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerIds\":[]}"))
            .andExpect(status().isForbidden());
    }

    @Test
    void customerAssignmentPutRequiresCsrfAndReachesOnlyTheAssignmentService() throws Exception {
        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(customerAssignmentWriteService.replaceCustomerAssignments(
            eq(targetId.toString()),
            org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        )).thenReturn(List.of("CUST-000124"));
        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(tokenResponse.getResponse().getContentAsString(), "$.token");
        Cookie cookie = tokenResponse.getResponse().getCookie("XSRF-TOKEN");
        MockHttpSession session = (MockHttpSession) mockMvc.perform(post("/api/v1/dev/session")
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + USER_ID + "\"}"))
            .andExpect(status().isOk())
            .andReturn()
            .getRequest()
            .getSession(false);
        var put = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
            "/api/v1/users/{userId}/customers", targetId
        ).session(session)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"customerIds\":[\"CUST-000124\"]}");

        mockMvc.perform(put)
            .andExpect(status().isForbidden());
        verify(customerAssignmentWriteService, never()).replaceCustomerAssignments(
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any()
        );

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/customers", targetId)
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerIds\":[\"CUST-000124\"]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0]").value("CUST-000124"))
            .andExpect(jsonPath("$[1]").doesNotExist());

        verify(customerAssignmentWriteService).replaceCustomerAssignments(
            eq(targetId.toString()),
            org.mockito.ArgumentMatchers.eq(List.of("CUST-000124")),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void protectedMutationRoutesRequireCsrfAndDelegateAuthorization() throws Exception {
        MockHttpSession session = establishAdminSession();
        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(tokenResponse.getResponse().getContentAsString(), "$.token");
        Cookie cookie = tokenResponse.getResponse().getCookie("XSRF-TOKEN");

        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(userRoleWriteService.updateRole(
            eq(targetId.toString()),
            eq("user"),
            org.mockito.ArgumentMatchers.any()
        )).thenReturn(new DevUserSummaryResponse(
            targetId,
            ORGANIZATION_ID,
            "Report",
            "report@example.test",
            "active",
            "user",
            List.of("dashboard:view", "customers:view"),
            USER_ID.toString(),
            List.of()
        ));
        var rolePut = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
            "/api/v1/users/{userId}/role", targetId
        ).session(session)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"role\":\"user\"}");
        mockMvc.perform(rolePut)
            .andExpect(status().isForbidden());
        verify(userRoleWriteService, never()).updateRole(
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.any()
        );

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/role", targetId)
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"user\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("user"));

        when(userManagerWriteService.updateManager(
            eq(USER_ID.toString()),
            org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.any()
        )).thenThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN
        ));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/manager", USER_ID)
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"managerUserId\":null}"))
            .andExpect(status().isForbidden());
        when(localVinAccessService.uploadLocalVinAccess(
            org.mockito.ArgumentMatchers.any(UploadLocalVinAccessRequest.class),
            org.mockito.ArgumentMatchers.any()
        )).thenThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN
        ));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/v1/local-vin-access")
                .session(session)
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"records":[{"vehicleId":"LV-1","customerId":"CUST-000124","vin":"1HGCM82633A764219"}]}
                    """))
            .andExpect(status().isForbidden());

        verify(userRoleWriteService).updateRole(
            eq(targetId.toString()),
            eq("user"),
            org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void resolverFailureReturns503WithoutDatabaseDetails() throws Exception {
        when(permissionsResolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private database detail"));
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/users").session(session))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.message").value("Authorization data is temporarily unavailable"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not("private database detail")));
    }

    @Test
    void hierarchyAndCustomerAssignmentInfrastructureFailuresReturn503() throws Exception {
        when(permissionsResolver.hasPermission(USER_ID, "users:read", "organization", ORGANIZATION_ID.toString()))
            .thenReturn(true);
        when(hierarchyService.visibleUsers(USER_ID, ORGANIZATION_ID))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private hierarchy detail"));
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/users").session(session))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.message").value("Authorization data is temporarily unavailable"));

        UUID targetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2");
        when(permissionsResolver.hasPermission(
            USER_ID, "customer-access:read", "organization", ORGANIZATION_ID.toString()
        )).thenReturn(true);
        when(identityService.requireUserById(targetId.toString())).thenReturn(new DbAppUser(
            targetId, ORGANIZATION_ID, "Direct report", null, "ACTIVE"
        ));
        when(hierarchyService.relationship(USER_ID, targetId))
            .thenReturn(ManagementRelationship.DIRECT_REPORT);
        when(identityService.intersectCustomerAssignments(USER_ID, targetId))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private assignment detail"));

        mockMvc.perform(get("/api/v1/users/{userId}/customers", targetId).session(session))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.message").value("Authorization data is temporarily unavailable"));
    }

    @Test
    void sessionResponseDtoContractRemainsUnchanged() throws Exception {
        MockHttpSession session = establishAdminSession();

        mockMvc.perform(get("/api/v1/session/me").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
            .andExpect(jsonPath("$.effectiveRoles[1]").value("admin"))
            .andExpect(jsonPath("$.effectivePermissions[0]").value("legacy:permission"))
            .andExpect(jsonPath("$.managedCustomerIds[0]").value("CUSTOMER-1"))
            .andExpect(jsonPath("$.authenticated").doesNotExist());
    }

    @Test
    void developmentSessionMutationRequiresCsrfTokenExchange() throws Exception {
        String body = """
            {"userId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"}
            """;

        mockMvc.perform(post("/api/v1/dev/session")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden());

        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(tokenResponse.getResponse().getContentAsString(), "$.token");
        Cookie cookie = tokenResponse.getResponse().getCookie("XSRF-TOKEN");

        MvcResult sessionResponse = mockMvc.perform(post("/api/v1/dev/session")
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.authenticated").value(true))
            .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
            .andReturn();

        org.junit.jupiter.api.Assertions.assertNotNull(sessionResponse.getRequest().getSession(false));
    }

    private MockHttpSession establishAdminSession() throws Exception {
        when(identityService.buildSession(USER_ID)).thenReturn(new SessionMeResponse(
            USER_ID.toString(),
            "Alex User",
            "admin",
            "active",
            List.of("user", "admin"),
            List.of("legacy:permission"),
            List.of("CUSTOMER-1")
        ));
        return (MockHttpSession) startDevelopmentSession().getRequest().getSession(false);
    }

    private MvcResult startDevelopmentSession() throws Exception {
        String body = """
            {"userId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"}
            """;
        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(tokenResponse.getResponse().getContentAsString(), "$.token");
        Cookie cookie = tokenResponse.getResponse().getCookie("XSRF-TOKEN");

        return mockMvc.perform(post("/api/v1/dev/session")
                .cookie(cookie)
                .header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andReturn();
    }
}
