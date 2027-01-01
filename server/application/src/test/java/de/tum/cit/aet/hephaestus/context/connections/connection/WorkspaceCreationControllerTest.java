package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.NewWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
class WorkspaceCreationControllerTest {

    @Mock
    private WorkspaceCreationService workspaceCreation;

    @Mock
    private WorkspaceQueryService workspaceQueryService;

    private WorkspaceCreationController controller;

    @BeforeEach
    void setUp() {
        controller = controller(WorkspaceProperties.CreationPolicy.ADMIN_ONLY);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldCreateWorkspaceWhenOrganizationAdminUsesAdminOnlyPolicy() {
        authenticate(List.of(SecurityUtils.ORGANIZATION_ADMIN_AUTHORITY));
        var request = new CreateWorkspaceRequestDTO("test-workspace", "Test Workspace");
        var dto = mock(WorkspaceDTO.class);
        when(workspaceCreation.create(request)).thenReturn(11L);
        when(workspaceQueryService.workspaceById(11L)).thenReturn(dto);
        when(dto.workspaceSlug()).thenReturn("test-workspace");
        var servletRequest = new MockHttpServletRequest("POST", "/workspaces");
        servletRequest.setScheme("http");
        servletRequest.setServerName("localhost");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));

        var response = controller.createWorkspace(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isSameAs(dto);
        assertThat(response.getHeaders().getLocation()).hasPath("/api/workspaces/test-workspace");
    }

    private WorkspaceCreationController controller(WorkspaceProperties.CreationPolicy policy) {
        var workspaces = new NewWorkspacesAdapter(mock(), new WorkspaceProperties(policy), mock(), mock(), mock());
        return new WorkspaceCreationController(
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                workspaces,
                workspaceCreation,
                workspaceQueryService);
    }

    private static void authenticate(List<String> roles) {
        Instant issuedAt = Instant.now();
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("1")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(60))
                .claim("roles", roles)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
