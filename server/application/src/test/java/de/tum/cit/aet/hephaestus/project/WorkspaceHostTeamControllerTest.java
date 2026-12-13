package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.core.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.project.HostSessionPrincipal.HostTeamScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkspaceHostTeamControllerTest extends BaseUnitTest {

    // The host chain checked the team; it can still go away before the handler reads it.
    @Test
    void shouldAnswerAnUnknownTeamWhenTheTeamWentAwayAfterTheCheck() {
        var controller = new WorkspaceHostTeamController(
                mock(ProjectTeamRepository.class), mock(TeamSubmissions.class), mock(TeamReviewObservations.class));
        UUID teamId = UUID.randomUUID();
        var session = new HostSessionPrincipal(
                UUID.randomUUID(), 1L, InstalledClientKind.FIGMA_PLUGIN, new HostTeamScope(2L, teamId));
        var workspace = new WorkspaceContext(2L, "course", "Course", null, null, Set.of(WorkspaceRole.MEMBER));

        assertThatThrownBy(() -> controller.read(session, workspace, teamId))
                .isInstanceOf(TeamSubmissionRefusedException.class);
    }
}
