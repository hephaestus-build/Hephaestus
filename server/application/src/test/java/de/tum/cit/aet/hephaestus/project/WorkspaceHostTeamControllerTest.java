package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.core.exception.RefusalProblem;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.project.HostSessionPrincipal.HostTeamScope;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDetailDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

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
                .isInstanceOfSatisfying(ErrorResponseException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(refused.getBody()).isEqualTo(RefusalProblem.UNKNOWN_TEAM.create());
                });
    }

    // Each latest review costs a guarded read, so a team with many items looks up only the newest of them.
    @Test
    void shouldLookUpTheLatestReviewOfTheNewestItemsOnly() {
        var teams = mock(ProjectTeamRepository.class);
        var submissions = mock(TeamSubmissions.class);
        var reviews = mock(TeamReviewObservations.class);
        UUID teamId = UUID.randomUUID();
        var session = new HostSessionPrincipal(
                UUID.randomUUID(), 1L, InstalledClientKind.FIGMA_PLUGIN, new HostTeamScope(2L, teamId));
        var workspace = new WorkspaceContext(2L, "course", "Course", null, null, Set.of(WorkspaceRole.MEMBER));
        var items = LongStream.rangeClosed(1, HostTeamDetailDTO.REVIEWED_ITEMS + 1L)
                .mapToObj(id -> new TeamSubmissions.Item(
                        id, new ItemKind("team.board"), null, UUID.randomUUID(), 1, Instant.EPOCH))
                .toList();
        when(teams.findStandingName(2L, teamId)).thenReturn(Optional.of("Cups"));
        when(submissions.items(any())).thenReturn(items);
        when(reviews.latest(anyLong(), any(), anyLong(), anyCollection())).thenReturn(Map.of());

        var read = new WorkspaceHostTeamController(teams, submissions, reviews).read(session, workspace, teamId);

        assertThat(read.items()).hasSize(HostTeamDetailDTO.REVIEWED_ITEMS + 1);
        verify(reviews)
                .latest(
                        2L,
                        teamId,
                        1L,
                        items.subList(0, HostTeamDetailDTO.REVIEWED_ITEMS).stream()
                                .map(TeamSubmissions.Item::itemId)
                                .toList());
    }
}
