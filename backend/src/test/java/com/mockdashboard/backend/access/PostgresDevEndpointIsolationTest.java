package com.mockdashboard.backend.access;

import com.mockdashboard.backend.authorization.EffectivePermissionsResolver;
import com.mockdashboard.backend.authorization.PermissionAuthorizationService;
import com.mockdashboard.backend.authorization.UserHierarchyService;
import com.mockdashboard.backend.config.SecurityConfig;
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

@WebMvcTest(controllers = PostgresAccessController.class)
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

    @Test
    void developmentIdentitySelectionIsDeniedWithoutExplicitDevelopmentAuthProfile() throws Exception {
        mockMvc.perform(get("/api/v1/dev/users"))
            .andExpect(status().isUnauthorized());
    }
}
