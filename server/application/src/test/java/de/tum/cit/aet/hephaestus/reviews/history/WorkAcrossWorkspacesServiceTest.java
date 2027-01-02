package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberWorkspaces;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContextDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkAcrossWorkspacesServiceTest extends BaseUnitTest {
    private static final long ACCOUNT = 7L;
    private static final String URL = "https://github.com/octo/app/pull/1";

    @Mock
    MemberWorkspaces memberWorkspaces;

    @Mock
    ReviewContextService contexts;

    @Mock
    OwnItemTraceQueryService traces;

    private static WorkspaceContext workspace(long id, String slug) {
        return new WorkspaceContext(id, slug, slug, null, null, Set.of(WorkspaceRole.MEMBER));
    }

    private static ReviewContextDTO known(long workspaceId) {
        var item = new ItemRefDTO("1", "github.pull_request", null, null, ProviderReference.UNAVAILABLE);
        return new ReviewContextDTO(Long.toString(workspaceId), "slug", item, true, false, null, null);
    }

    @Test
    void shouldNameAndCountAWorkspaceThatCannotBeAskedAndStillAnswerForTheOthers() {
        when(memberWorkspaces.activeScmWorkspaces(ACCOUNT))
                .thenReturn(List.of(
                        workspace(1, "answering"),
                        workspace(2, "broken"),
                        workspace(3, "without"),
                        workspace(4, "vanished"),
                        workspace(5, "last"),
                        workspace(6, "away")));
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
            if (asked == 6) throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "The tool is away");
            return Optional.of(known(asked));
        });
        var meters = new SimpleMeterRegistry();
        var service = new WorkAcrossWorkspacesService(
                memberWorkspaces, new OwnWorkInWorkspace(contexts, traces, meters), meters);

        var answer = service.resolve(ACCOUNT, URL);

        assertThat(answer.workspaces())
                .extracting(entry -> entry.workspace().slug())
                .containsExactly("answering", "last");
        assertThat(answer.unavailable())
                .extracting(WorkspaceRefDTO::slug)
                .containsExactly("broken", "vanished", "away");
        assertThat(meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "workspace")
                        .count())
                .as("a tool that is away has its own signal, so the lookup does not count it")
                .isEqualTo(2);
        assertThat(meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "trace")
                        .count())
                .isZero();
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }
}
