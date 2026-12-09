package com.mockdashboard.backend.identity;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ManagementTreeController.class)
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("postgres")
class ManagementTreeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private IdentityService identityService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getManagementTree_returnsViewScopedTreeAtRequestedDepth() throws Exception {
        UUID viewerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
        UUID treeId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        UsernamePasswordAuthenticationToken authentication =
            new UsernamePasswordAuthenticationToken(viewerId.toString(), null, List.of());

        ManagementTreeNodeResponse root = new ManagementTreeNodeResponse(
            viewerId,
            "Manager",
            "manager@example.com",
            "active",
            "user",
            null,
            0,
            0,
            false,
            List.of()
        );
        when(identityService.buildManagementTree(viewerId, 3)).thenReturn(new ManagementTreeViewResponse(
            viewerId,
            "manager",
            treeId,
            4L,
            viewerId,
            3,
            0,
            root
        ));

        mockMvc.perform(get("/api/v1/management-tree").param("depth", "3").principal(authentication))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.viewType").value("manager"))
            .andExpect(jsonPath("$.treeVersion").value(4))
            .andExpect(jsonPath("$.requestedDepth").value(3))
            .andExpect(jsonPath("$.root.userId").value(viewerId.toString()));
    }

    @Test
    void getManagementTree_requiresAuthenticatedPrincipal() throws Exception {
        mockMvc.perform(get("/api/v1/management-tree"))
            .andExpect(status().isUnauthorized());
    }
}
