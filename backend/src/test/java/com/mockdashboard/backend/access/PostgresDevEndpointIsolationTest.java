package com.mockdashboard.backend.access;

import com.mockdashboard.backend.authorization.enforcement.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.resolver.EffectivePermissionsResolver;
import com.mockdashboard.backend.customers.access.CustomerAssignmentWriteService;
import com.mockdashboard.backend.hierarchy.service.UserHierarchyService;
import com.mockdashboard.backend.users.service.UserManagerWriteService;
import com.mockdashboard.backend.users.service.UserRoleWriteService;
import com.mockdashboard.backend.config.SecurityConfig;
import com.mockdashboard.backend.config.CsrfTokenController;
import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.IdentityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PostgresAccessController.class, CsrfTokenController.class})
@AutoConfigureMockMvc
@Import({
    SecurityConfig.class,
    AuthenticatedMarketplaceUserService.class,
    PermissionAuthorizationService.class,
    UserHierarchyService.class
})
@ActiveProfiles("postgres")
class PostgresDevEndpointIsolationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private IdentityService identityService;

    @MockitoBean
    private EffectivePermissionsResolver permissionsResolver;

    @MockitoBean
    private CustomerAssignmentWriteService customerAssignmentWriteService;

    @MockitoBean
    private UserRoleWriteService userRoleWriteService;

    @MockitoBean
    private UserManagerWriteService userManagerWriteService;

    @Test
    void developmentIdentitySelectionIsDeniedWithoutExplicitDevelopmentAuthProfile() throws Exception {
        mockMvc.perform(get("/api/v1/dev/users"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/local-vin-access"))
            .andExpect(status().isUnauthorized());
        var tokenResponse = mockMvc.perform(get("/api/v1/security/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        String token = com.jayway.jsonpath.JsonPath.read(
            tokenResponse.getResponse().getContentAsString(), "$.token"
        );
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/customers",
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"
            ).cookie(tokenResponse.getResponse().getCookie("XSRF-TOKEN"))
            .header("X-XSRF-TOKEN", token)
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content("{\"customerIds\":[]}"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/users/{userId}/role",
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"
            ).cookie(tokenResponse.getResponse().getCookie("XSRF-TOKEN"))
            .header("X-XSRF-TOKEN", token)
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content("{\"role\":\"user\"}"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
            "/api/v1/users/{userId}/manager",
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"
            ).cookie(tokenResponse.getResponse().getCookie("XSRF-TOKEN"))
            .header("X-XSRF-TOKEN", token)
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content("{\"managerUserId\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2\"}"))
            .andExpect(status().isUnauthorized());
    }
}
