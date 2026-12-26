package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.adapter.NewWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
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
import org.springframework.web.server.ResponseStatusException;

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
    void shouldRejectNonAdminWhenCreationPolicyIsAdminOnly() {
        authenticate(List.of());

        assertThatThrownBy(() -> controller.createWorkspace(request(IntegrationKind.GITHUB)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(workspaceCreation);
    }

    @Test
    void shouldCreateWorkspaceWhenAdminUsesAdminOnlyPolicy() {
        authenticate(List.of(SecurityUtils.APP_ADMIN_AUTHORITY));
        var request = request(IntegrationKind.GITHUB);
        var dto = mock(WorkspaceDTO.class);
        when(workspaceCreation.create(request)).thenReturn(11L);
        when(workspaceQueryService.createdWorkspace(11L)).thenReturn(dto);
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
        var workspaces = new NewWorkspacesAdapter(
                mock(), mock(), mock(), mock(), mock(), new WorkspaceProperties(policy), mock(), mock(), mock());
        return new WorkspaceCreationController(
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                workspaces,
                workspaceCreation,
                workspaceQueryService);
    }

    private static CreateWorkspaceRequestDTO request(IntegrationKind kind) {
        return new CreateWorkspaceRequestDTO(
                "test-workspace", "Test Workspace", "test-org", null, kind, "test-token", null, null, null);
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
