package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A page reads its review in an earlier transaction, so access can end before the runs are read. */
@Tag("unit")
class RunSummariesTest {
    private static final long WORKSPACE = 9;
    private static final long READER = 8;
    private static final long PRACTICE = 17;

    private final UUID run = UUID.randomUUID();
    private final Review review = mock(Review.class);
    private final RunHistoryRepository history = mock(RunHistoryRepository.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final McpWorkspaceDirectory memberships = mock(McpWorkspaceDirectory.class);
    private final WorkReadAccess work = mock(WorkReadAccess.class);
    private final ReviewTargetRepository targets = mock(ReviewTargetRepository.class);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final RunSummaries summaries = new RunSummaries(
            transactions,
            targets,
            history,
            access,
            memberships,
            mock(SavedTrialInputs.class),
            work,
            mock(ReviewPracticeQueries.class));

    @BeforeEach
    void readerHasAccess() {
        var id = UUID.randomUUID();
        when(review.getId()).thenReturn(id);
        when(review.getWorkspaceId()).thenReturn(WORKSPACE);
        when(review.getItemId()).thenReturn(15L);
        doAnswer(call -> call.<Supplier<?>>getArgument(1).get())
                .when(transactions)
                .readOfWorkspace(anyLong(), any());
        when(memberships.hasAdminMembership(READER, WORKSPACE)).thenReturn(true);
        when(access.isMember(WORKSPACE, READER)).thenReturn(true);
        var asked = Set.of(Reviewed.of(review));
        when(work.readable(WORKSPACE, asked, READER)).thenReturn(asked);

        var target = mock(ReviewTarget.class);
        when(target.getPerson()).thenReturn(READER);
        when(target.getPracticeId()).thenReturn(PRACTICE);
        when(target.getRunId()).thenReturn(run);
        when(targets.findByWorkspaceIdAndReviewIdOrderById(WORKSPACE, id)).thenReturn(List.of(target));
        var now = Instant.EPOCH;
        when(history.page(eq(WORKSPACE), eq(READER), eq(id), anyInt(), anyLong(), any()))
                .thenReturn(List.of(new RunSummaryDTO(
                        run, "review", id, null, null, "ended", null, now, null, now, null, null, null, null)));
        when(history.outcomes(eq(WORKSPACE), eq(id), any()))
                .thenReturn(List.of(new RunHistoryRepository.Outcome(
                        UUID.randomUUID(), run, PRACTICE, 18, "open", null, null, null)));
    }

    @Test
    void shouldShowNoRunsOnTheStaffPageOnceTheReaderLostAccess() {
        when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        assertShown(summaries.summary(review, READER));

        when(work.readable(anyLong(), any(), anyLong())).thenReturn(Set.of());
        assertNothing(summaries.summary(review, READER));

        readerHasAccess();
        when(memberships.hasAdminMembership(READER, WORKSPACE)).thenReturn(false);
        assertNothing(summaries.summary(review, READER));
    }

    @Test
    void shouldShowNoRunsOfAnOwnReviewOnceTheReaderLostAccess() {
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        assertShown(own());

        when(work.readable(anyLong(), any(), anyLong())).thenReturn(Set.of());
        assertNothing(own());

        readerHasAccess();
        when(access.isMember(WORKSPACE, READER)).thenReturn(false);
        assertNothing(own());
    }

    private RunSummaries.Summary own() {
        return summaries.ownSummary(review, READER, Set.of(PRACTICE), Set.of());
    }

    private void assertShown(RunSummaries.Summary shown) {
        assertThat(shown.runs()).extracting(RunSummaryDTO::run).containsExactly(run);
        assertThat(shown.outcomes()).extracting(RunOutcomeDTO::run).containsExactly(run);
    }

    private static void assertNothing(RunSummaries.Summary shown) {
        assertThat(shown.runs()).isEmpty();
        assertThat(shown.outcomes()).isEmpty();
    }
}
