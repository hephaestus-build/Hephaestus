package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.platform.errors.RefusalProblem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal.HostTeamScope;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSourceReviewDTO.HostLatestReviewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

class WorkspaceHostTeamControllerTest extends BaseUnitTest {

    private WorkspaceHostTeamController controller(ProjectTeamRepository teams, TeamWorkReads work) {
        return new WorkspaceHostTeamController(new HostTeamQuery(
                teams,
                mock(ProjectTeamMemberRepository.class),
                mock(WorkspaceMemberships.class),
                mock(WorkspaceSummaryQuery.class),
                work));
    }

    // The host chain checked the team; it can still go away before the handler reads it.
    @Test
    void shouldAnswerAnUnknownTeamWhenTheTeamWentAwayAfterTheCheck() {
        var controller = controller(mock(ProjectTeamRepository.class), mock(TeamWorkReads.class));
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
        var work = mock(TeamWorkReads.class);
        UUID teamId = UUID.randomUUID();
        var session = new HostSessionPrincipal(
                UUID.randomUUID(), 1L, InstalledClientKind.FIGMA_PLUGIN, new HostTeamScope(2L, teamId));
        var workspace = new WorkspaceContext(2L, "course", "Course", null, null, Set.of(WorkspaceRole.MEMBER));
        var items = LongStream.rangeClosed(1, HostTeamDetailDTO.REVIEWED_ITEMS + 1L)
                .mapToObj(id -> new TeamWorkReads.TeamItem(id, "team.board", null, UUID.randomUUID(), 1, Instant.EPOCH))
                .toList();
        when(teams.findStandingName(2L, teamId)).thenReturn(Optional.of("Cups"));
        when(work.items(2L, teamId, 1L)).thenReturn(items);
        when(work.latestReviews(anyLong(), any(), anyLong(), anyCollection())).thenReturn(Map.of());

        var read = controller(teams, work).read(session, workspace, teamId);

        assertThat(read.items()).hasSize(HostTeamDetailDTO.REVIEWED_ITEMS + 1);
        verify(work)
                .latestReviews(
                        2L,
                        teamId,
                        1L,
                        items.subList(0, HostTeamDetailDTO.REVIEWED_ITEMS).stream()
                                .map(TeamWorkReads.TeamItem::itemId)
                                .toList());
    }

    // A key that no readable item carries, and a carried key without a readable review, get the same empty answer.
    @Test
    void shouldAnswerTheNewestItemWithAReviewForASourceKeyAndOtherwiseNothing() {
        var work = mock(TeamWorkReads.class);
        var controller = new WorkspaceHostTeamController(mock(ProjectTeamRepository.class), work);
        UUID teamId = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID unreviewed = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        var session = new HostSessionPrincipal(
                UUID.randomUUID(), 1L, InstalledClientKind.FIGMA_PLUGIN, new HostTeamScope(2L, teamId));
        var workspace = new WorkspaceContext(2L, "course", "Course", null, null, Set.of(WorkspaceRole.MEMBER));
        var newest = new TeamWorkReads.TeamItem(9L, "team.board", null, UUID.randomUUID(), 2, Instant.EPOCH);
        var older = new TeamWorkReads.TeamItem(7L, "team.board", null, UUID.randomUUID(), 1, Instant.EPOCH);
        when(work.itemsWithSource(2L, teamId, 1L, source)).thenReturn(List.of(newest, older));
        when(work.itemsWithSource(2L, teamId, 1L, unreviewed)).thenReturn(List.of(newest));
        when(work.latestReviews(2L, teamId, 1L, List.of(9L, 7L)))
                .thenReturn(Map.of(
                        7L,
                        new TeamWorkReads.LatestReview(
                                review, older.newestVersionId(), 1, "COMPLETE", true, Instant.EPOCH)));

        assertThat(controller.latestReview(session, workspace, teamId, source).latest())
                .isEqualTo(new HostLatestReviewDTO(7L, review, Instant.EPOCH));
        assertThat(controller
                        .latestReview(session, workspace, teamId, unreviewed)
                        .latest())
                .isNull();
        assertThat(controller
                        .latestReview(session, workspace, teamId, UUID.randomUUID())
                        .latest())
                .isNull();
    }
}
