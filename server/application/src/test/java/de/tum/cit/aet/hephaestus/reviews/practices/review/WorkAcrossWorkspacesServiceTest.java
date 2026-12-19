package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContextDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberWorkspaces;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.data.domain.Page;

class WorkAcrossWorkspacesServiceTest extends BaseUnitTest {
    private static final long ACCOUNT = 7L;
    private static final String URL = "https://github.com/octo/app/pull/1";

    @Mock
    MemberWorkspaces memberWorkspaces;

    @Mock
    ReviewContextService contexts;

    @Mock
    PracticeProfileReviewService reviews;

    @Mock
    OwnItemTraceQueryService traces;

    private static WorkspaceContext workspace(long id, String slug) {
        return new WorkspaceContext(id, slug, slug, null, null, Set.of(WorkspaceRole.MEMBER));
    }

    private static ReviewContextDTO known(long workspaceId) {
        var item = new ItemRefDTO("1", "scm.pull_request", null, null, "#1", null, null, null, null, null);
        return new ReviewContextDTO(Long.toString(workspaceId), "slug", item, true, false, null);
    }

    @Test
    void shouldNameAndCountAWorkspaceThatCannotBeAskedAndStillAnswerForTheOthers() {
        when(memberWorkspaces.activeScmWorkspaces(ACCOUNT))
                .thenReturn(List.of(
                        workspace(1, "answering"),
                        workspace(2, "broken"),
                        workspace(3, "without"),
                        workspace(4, "vanished"),
                        workspace(5, "last")));
        when(contexts.find(anyLong(), eq(URL))).thenAnswer(call -> {
            long asked = call.getArgument(0);
            // Each workspace is asked in its own context, and in no other.
            assertThat(Objects.requireNonNull(WorkspaceContextHolder.getContext())
                            .id())
                    .isEqualTo(asked);
            if (asked == 2) throw new IllegalStateException("The source could not be read");
            if (asked == 3) return Optional.empty();
            // Something else that is missing says nothing about the work, so it is a failure like any other.
            if (asked == 4) throw new EntityNotFoundException("Workspace not found");
            return Optional.of(known(asked));
        });
        when(reviews.list(any(), any(), any())).thenReturn(Page.empty());
        var meters = new SimpleMeterRegistry();
        var service = new WorkAcrossWorkspacesService(
                memberWorkspaces, new OwnWorkInWorkspace(contexts, reviews, traces, meters), meters);

        var answer = service.resolve(ACCOUNT, URL);

        assertThat(answer.workspaces())
                .extracting(entry -> entry.workspace().slug())
                .containsExactly("answering", "last");
        assertThat(answer.unavailable()).extracting(WorkspaceRefDTO::slug).containsExactly("broken", "vanished");
        assertThat(meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "workspace")
                        .count())
                .isEqualTo(2);
        assertThat(meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "trace")
                        .count())
                .isZero();
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }
}
