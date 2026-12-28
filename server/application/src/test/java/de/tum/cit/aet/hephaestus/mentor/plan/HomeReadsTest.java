package de.tum.cit.aet.hephaestus.mentor.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch;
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
        when(memberships.activeTeamWorkspaces(ACCOUNT))
                .thenReturn(List.of(current, broken, departing))
                .thenReturn(List.of(current, broken, refused));
        var search = new HomeFeedbackSearch(null, null, null, null, null, null, null, null, null);
        when(feedback.homePage(current.id(), current.slug(), ACCOUNT, null, 51, search))
                .thenAnswer(invocation -> {
                    assertThat(WorkspaceContextHolder.getContext()).isEqualTo(current);
                    return new PracticePageFeedbackService.HomePage(List.of(card), null);
                });
        when(feedback.homePage(broken.id(), broken.slug(), ACCOUNT, null, 51, search))
                .thenThrow(new IllegalStateException());
        when(feedback.homePage(departing.id(), departing.slug(), ACCOUNT, null, 51, search))
                .thenThrow(new IllegalStateException());
        var home = new HomeReads(memberships, feedback, plans, new SimpleMeterRegistry(), Clock.systemUTC());

        var page = home.feedback(ACCOUNT, null, 50, search);

        assertThat(page.page().content()).singleElement().satisfies(row -> {
            assertThat(row.workspace().slug()).isEqualTo(current.slug());
            assertThat(row.feedback()).isEqualTo(card);
        });
        assertThat(page.unavailable())
                .extracting(HomeReads.HomeWorkspaceDTO::slug)
                .containsExactly(broken.slug());
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }

    @Test
    void shouldKeepNewPlanActivityWhenFeedbackFailsAndStopAfterAConfirmedResult() {
        var partial = workspace(9_001, "partial");
        var later = workspace(2, "later");
        when(memberships.activeTeamWorkspaces(ACCOUNT))
                .thenReturn(List.of(partial, later))
                .thenReturn(List.of(workspace(9_001, "partial"), later));
        when(feedback.hasNew(partial.id(), ACCOUNT)).thenThrow(new IllegalStateException());
        when(plans.hasNew(partial.id(), ACCOUNT)).thenReturn(true);
        var home = new HomeReads(memberships, feedback, plans, new SimpleMeterRegistry(), Clock.systemUTC());

        var activity = home.activity(ACCOUNT);

        assertThat(activity.hasNew()).isTrue();
        assertThat(activity.unavailable())
                .extracting(HomeReads.HomeWorkspaceDTO::slug)
                .containsExactly("partial");
        verify(feedback, never()).hasNew(later.id(), ACCOUNT);
    }

    private static WorkspaceContext workspace(long id, String slug) {
        return new WorkspaceContext(id, slug, slug, null, null, Set.of(WorkspaceRole.MEMBER));
    }
}
