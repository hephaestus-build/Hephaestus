package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationRequestDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class GitLabTokenValidationControllerTest {

    private final GitLabTokenValidationService service = mock(GitLabTokenValidationService.class);
    private final GitLabTokenValidationController controller = new GitLabTokenValidationController(
            service, new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRefuseANonAdminBeforeAnyGitLabCallWhenOnlyAdminsCreateWorkspaces() {
        var request = new GitLabTokenValidationRequestDTO("glpat-not-real", null, null);

        assertForbidden(() -> controller.validateGitLabToken(request));
        assertForbidden(() -> controller.listGitLabGroups(request));
        assertForbidden(() -> controller.listGitLabProjects(request, null, null));
        verifyNoInteractions(service);
    }

    private static void assertForbidden(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
