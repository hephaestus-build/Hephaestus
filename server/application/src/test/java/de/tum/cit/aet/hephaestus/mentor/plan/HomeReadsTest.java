package de.tum.cit.aet.hephaestus.mentor.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService.HomeFeedbackPreviewDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberWorkspaces;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class HomeReadsTest extends BaseUnitTest {
    private static final long ACCOUNT = 7;

    @Mock
    MemberWorkspaces memberships;

    @Mock
    PracticePageFeedbackService feedback;

    @Mock
    OwnMentoringPlans plans;

    @Test
    void shouldDropFormerMembershipAndKeepOtherResultsAndVisibleFailures() {
        var current = workspace(1, "current");
        var broken = workspace(2, "broken");
        var departing = workspace(3, "departing");
        var refused = workspace(4, "refused");
        var card = new HomeFeedbackPreviewDTO(
                UUID.randomUUID(),
                "Test a missing value",
                "Write tests",
                "tests",
                Instant.EPOCH,
                true,
                true,
                null,
                null,
                null);
        when(memberships.activeTeamWorkspaces(ACCOUNT)).thenReturn(List.of(current, broken, departing, refused));
        when(memberships.activeTeamWorkspace(ACCOUNT, current.id())).thenReturn(Optional.of(current));
        when(memberships.activeTeamWorkspace(ACCOUNT, broken.id())).thenReturn(Optional.of(broken));
        when(memberships.activeTeamWorkspace(ACCOUNT, departing.id()))
                .thenReturn(Optional.of(departing))
                .thenReturn(Optional.empty());
        when(memberships.activeTeamWorkspace(ACCOUNT, refused.id())).thenReturn(Optional.empty());
        when(feedback.previews(current.id(), ACCOUNT)).thenAnswer(invocation -> {
            assertThat(WorkspaceContextHolder.getContext()).isEqualTo(current);
            return List.of(card);
        });
        when(feedback.previews(broken.id(), ACCOUNT)).thenThrow(new IllegalStateException());
        when(feedback.previews(departing.id(), ACCOUNT)).thenThrow(new IllegalStateException());
        var home = new HomeReads(memberships, feedback, plans, new SimpleMeterRegistry(), Clock.systemUTC());

        var page = home.feedback(ACCOUNT);

        assertThat(page.feedback()).singleElement().satisfies(row -> {
            assertThat(row.workspace().slug()).isEqualTo(current.slug());
            assertThat(row.feedback()).isEqualTo(card);
        });
        assertThat(page.unavailable())
                .extracting(HomeReads.HomeWorkspaceDTO::slug)
                .containsExactly(broken.slug());
        assertThat(WorkspaceContextHolder.getContext()).isNull();
        verify(feedback, never()).previews(refused.id(), ACCOUNT);
    }

    private static WorkspaceContext workspace(long id, String slug) {
        return new WorkspaceContext(id, slug, slug, null, null, Set.of(WorkspaceRole.MEMBER));
    }
}
