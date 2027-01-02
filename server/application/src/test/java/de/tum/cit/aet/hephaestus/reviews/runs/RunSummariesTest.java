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
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess.Reviewed;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    private final UUID run = UUID.randomUUID();
    private final Review review = mock(Review.class);
    private final RunHistoryRepository history = mock(RunHistoryRepository.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final McpWorkspaceDirectory memberships = mock(McpWorkspaceDirectory.class);
    private final WorkReadAccess work = mock(WorkReadAccess.class);
    private final RunReaders readers = mock(RunReaders.class);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final LearningEntries learning = mock(LearningEntries.class);
    private final SavedTrialInputs trials = mock(SavedTrialInputs.class);
    private final RunSummaries summaries =
            new RunSummaries(transactions, readers, history, access, memberships, trials, work, learning);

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

        when(readers.isAlone(review, READER)).thenReturn(true);
        when(history.ofReview(WORKSPACE, id)).thenReturn(Set.of(run));
        var now = Instant.EPOCH;
        when(history.page(eq(WORKSPACE), eq(READER), eq(id), anyInt(), anyLong(), any()))
                .thenReturn(List.of(new RunSummaryDTO(
                        run, "review", id, null, null, "ended", null, now, null, now, null, null, null, null)));
        when(history.outcomes(WORKSPACE, id))
                .thenReturn(
                        List.of(new RunHistoryRepository.Outcome(UUID.randomUUID(), run, 17, 18, "open", null, null)));
    }

    @Test
    void shouldShowNoRunsOnTheStaffPageOnceTheReaderLostAccess() {
        when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        when(review.getKind()).thenReturn(ReviewKind.ITEM);
        var summary = summaries.summary(review, READER);
        assertThat(summary.runs()).extracting(RunSummaryDTO::run).containsExactly(run);
        assertThat(summary.outcomes()).isEmpty();

        when(work.readable(anyLong(), any(), anyLong())).thenReturn(Set.of());
        assertNothing(summaries.summary(review, READER));

        readerHasAccess();
        when(memberships.hasAdminMembership(READER, WORKSPACE)).thenReturn(false);
        assertNothing(summaries.summary(review, READER));
    }

    @Test
    void shouldShowNoRunsOfAnOwnReviewOnceTheReaderLostAccess() {
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        assertThat(own().runs()).extracting(RunSummaryDTO::run).containsExactly(run);

        when(work.readable(anyLong(), any(), anyLong())).thenReturn(Set.of());
        assertNothing(own());

        readerHasAccess();
        when(access.isMember(WORKSPACE, READER)).thenReturn(false);
        assertNothing(own());
    }

    /** A step can hold what the run read about each person. */
    @Test
    void shouldShowTheRunsOfAnOwnReviewOnlyWhenItIsAboutTheReaderAlone() {
        when(review.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        assertNothing(summaries.ownSummary(review, READER, false));

        when(readers.isAlone(review, READER)).thenReturn(false);
        assertNothing(own());
    }

    private RunSummaries.Summary own() {
        return summaries.ownSummary(review, READER, true);
    }

    @Test
    void shouldNameOnlyTheVersionOfThePracticeTriedByThisReader() {
        when(review.getAudience()).thenReturn(ReviewAudience.OPERATIONAL);
        when(review.getKind()).thenReturn(ReviewKind.TRIAL);
        when(review.getRequestedById()).thenReturn(READER);
        when(trials.available(review)).thenReturn(true);
        var version = mock(LearningEntries.Version.class);
        when(version.type()).thenReturn(LearningType.PRACTICE);
        when(version.entryId()).thenReturn(17L);
        when(version.name()).thenReturn("Explain the decision");
        when(learning.versions(WORKSPACE, Set.of(18L))).thenReturn(Map.of(18L, version));
        assertThat(summaries.summary(review, READER).outcomes())
                .extracting(RunOutcomeDTO::practiceName)
                .containsExactly("Explain the decision");
        when(version.entryId()).thenReturn(99L);
        assertThat(summaries.summary(review, READER).outcomes())
                .singleElement()
                .satisfies(row -> assertThat(row.practiceName()).isNull());
        when(review.getRequestedById()).thenReturn(33L);
        assertNothing(summaries.summary(review, READER));
    }

    private static void assertNothing(RunSummaries.Summary shown) {
        assertThat(shown.runs()).isEmpty();
        assertThat(shown.outcomes()).isEmpty();
    }
}
