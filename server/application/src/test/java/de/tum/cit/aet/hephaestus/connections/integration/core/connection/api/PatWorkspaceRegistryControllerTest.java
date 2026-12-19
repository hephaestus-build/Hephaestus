package de.tum.cit.aet.hephaestus.connections.integration.core.connection.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.PatWorkspaceService;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.core.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.Created;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
class PatWorkspaceRegistryControllerTest {

    @Mock
    private PatWorkspaceService patWorkspaceService;

    @Mock
    private WorkspaceQueryService workspaceQueryService;

    private PatWorkspaceRegistryController controller;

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
        verifyNoInteractions(patWorkspaceService);
    }

    @Test
    void shouldCreateWorkspaceWhenAdminUsesAdminOnlyPolicy() {
        authenticate(List.of(SecurityUtils.APP_ADMIN_AUTHORITY));
        var request = request(IntegrationKind.GITHUB);
        var workspace = new Workspace();
        workspace.setWorkspaceSlug(Objects.requireNonNull(request.workspaceSlug()));
        var dto = mock(WorkspaceDTO.class);
        when(patWorkspaceService.createWorkspace(request)).thenReturn(new Created(1L, workspace));
        when(workspaceQueryService.toWorkspaceDTO(workspace)).thenReturn(dto);
        var servletRequest = new MockHttpServletRequest("POST", "/workspaces");
        servletRequest.setScheme("http");
        servletRequest.setServerName("localhost");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(servletRequest));

        var response = controller.createWorkspace(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isSameAs(dto);
        assertThat(response.getHeaders().getLocation()).hasPath("/api/workspaces/test-workspace");
    }

    private PatWorkspaceRegistryController controller(WorkspaceProperties.CreationPolicy policy) {
        return new PatWorkspaceRegistryController(
                mock(AdminPasskeyAccess.class),
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                patWorkspaceService,
                workspaceQueryService,
                new WorkspaceProperties(false, null, false, null, policy));
    }

    private static CreateWorkspaceRequestDTO request(IntegrationKind kind) {
        return new CreateWorkspaceRequestDTO(
                "test-workspace", "Test Workspace", "test-org", AccountType.ORG, kind, "test-token", null, null, null);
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
