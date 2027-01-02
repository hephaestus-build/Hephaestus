package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

class EndedVersionCheckSweeperTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    private final EndedVersionRepository reviews = mock(EndedVersionRepository.class);
    private final DerivedCheckEraser eraser = mock(DerivedCheckEraser.class);
    private final CriterionChecks answers = mock(CriterionChecks.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final ReviewRuntimeQuery runtime = mock(ReviewRuntimeQuery.class);
    private final CleanupRuns.Cleanup cleanup = mock(CleanupRuns.Cleanup.class);

    @Test
    void shouldSucceedWithoutAnyReviewOfSubmittedWork() {
        when(reviews.page(any(), anyInt())).thenReturn(List.of());

        sweep(sweeper());

        verify(cleanup).ended(0, true);
    }

    @Test
    void shouldDeleteEveryOtherReviewAndStayIncompleteWhenACopyStillWaitsForCleanup() {
        var blocked = ended(review(1));
        var free = ended(review(2));
        states(blocked, free);
        when(eraser.erase(WORKSPACE, List.of(blocked.check()), CheckErasureCause.WITHDRAWAL))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        when(eraser.erase(WORKSPACE, List.of(free.check()), CheckErasureCause.WITHDRAWAL))
                .thenReturn(1);

        sweep(sweeper());

        verify(eraser).erase(WORKSPACE, List.of(free.check()), CheckErasureCause.WITHDRAWAL);
        verify(cleanup).ended(1, false);
    }

    @Test
    void shouldDeleteEveryOtherReviewAndFailWhenOneDeletionBreaks() {
        var broken = ended(review(1));
        var free = ended(review(2));
        states(broken, free);
        when(eraser.erase(WORKSPACE, List.of(broken.check()), CheckErasureCause.WITHDRAWAL))
                .thenThrow(new IllegalStateException());
        when(eraser.erase(WORKSPACE, List.of(free.check()), CheckErasureCause.WITHDRAWAL))
                .thenReturn(1);

        sweep(sweeper());

        verify(eraser).erase(WORKSPACE, List.of(free.check()), CheckErasureCause.WITHDRAWAL);
        verify(cleanup).failed(1);
    }

    @Test
    void shouldGoOnWhereTheDeadlineStoppedItAndStillReadTheReviewsBeforeThatPoint() {
        var first = ended(review(1));
        var second = ended(review(2));
        states(first, second);
        UUID cursor = first.row().getReviewId();
        when(reviews.page(eq(cursor), anyInt())).thenReturn(List.of(second.row()));
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        var clock = mock(Clock.class);
        // The first run's deadline passes after its first review; every later run finishes in time.
        when(clock.instant()).thenReturn(start, start.plus(Duration.ofHours(1)));
        var sweeper = sweeper(clock);

        sweep(sweeper);

        verify(eraser).erase(WORKSPACE, List.of(first.check()), CheckErasureCause.WITHDRAWAL);
        verify(eraser, never()).erase(WORKSPACE, List.of(second.check()), CheckErasureCause.WITHDRAWAL);
        verify(cleanup).ended(0, false);

        sweep(sweeper);

        verify(reviews).page(eq(cursor), anyInt());
        verify(eraser, times(2)).erase(WORKSPACE, List.of(first.check()), CheckErasureCause.WITHDRAWAL);
        verify(eraser, times(2)).erase(WORKSPACE, List.of(second.check()), CheckErasureCause.WITHDRAWAL);
        verify(cleanup).ended(0, true);
    }

    @Test
    void shouldLeaveAReviewThatHoldsNothingAloneEvenWhenItNamesNoKnownVersion() {
        var emptied = mock(ReviewedVersion.class);
        when(emptied.getWorkspaceId()).thenReturn(WORKSPACE);
        when(emptied.getReviewId()).thenReturn(UUID.randomUUID());
        when(reviews.page(any(), anyInt())).thenReturn(List.of(emptied));

        sweep(sweeper());

        verify(reviews, never()).lockReview(anyLong(), any());
        verify(cleanup).ended(0, true);
    }

    /** The fence comes before the review, as every eraser takes it. */
    @Test
    void shouldTakeTheContextFenceBeforeItLocksAReviewWhoseResultsItErases() {
        var ended = ended(review(1));
        // Read from the row before a verification starts: Mockito counts a call on a mock inside one as part of it.
        UUID review = ended.row().getReviewId();
        states(ended);

        sweep(sweeper());

        var order = inOrder(context, reviews, eraser);
        order.verify(context).exclude(List.of(WORKSPACE));
        order.verify(reviews).lockReview(WORKSPACE, review);
        order.verify(eraser).erase(WORKSPACE, List.of(ended.check()), CheckErasureCause.WITHDRAWAL);
    }

    /** A review that erases no check does not refuse the workspace's turns, even for a moment. */
    @Test
    void shouldTakeNoContextFenceForAReviewWithNoResultsOrWithAnOpenRun() {
        var empty = ended(review(1));
        var running = ended(review(2));
        UUID emptyId = empty.row().getReviewId();
        UUID runningId = running.row().getReviewId();
        when(reviews.checkIds(WORKSPACE, emptyId)).thenReturn(List.of());
        when(runtime.activeJobIds(WORKSPACE, runningId)).thenReturn(Set.of(UUID.randomUUID()));
        states(empty, running);

        sweep(sweeper());

        verify(context, never()).exclude(anyCollection());
        verify(eraser, never()).erase(anyLong(), any(), any());
    }

    private record Ended(ReviewedVersion row, SubmittedVersions.Ref ref, UUID check) {}

    private ReviewedVersion review(long item) {
        var row = mock(ReviewedVersion.class);
        when(row.getWorkspaceId()).thenReturn(WORKSPACE);
        when(row.getReviewId()).thenReturn(UUID.randomUUID());
        when(row.getItemId()).thenReturn(item);
        when(row.getItemVersion()).thenReturn(UUID.randomUUID().toString());
        return row;
    }

    private Ended ended(ReviewedVersion row) {
        UUID check = UUID.randomUUID();
        // Read from the row before a stubbing starts: Mockito counts a call on a mock inside one as part of it.
        UUID review = row.getReviewId();
        var ref = new SubmittedVersions.Ref(
                row.getItemId() + 100, UUID.fromString(Objects.requireNonNull(row.getItemVersion())));
        when(reviews.lockReview(WORKSPACE, review)).thenReturn(List.of(review));
        when(reviews.checkIds(WORKSPACE, review)).thenReturn(List.of(check));
        return new Ended(row, ref, check);
    }

    private void states(Ended... ended) {
        Map<Long, Long> rows = Arrays.stream(ended)
                .collect(Collectors.toMap(
                        one -> one.row().getItemId(), one -> one.ref().boardId()));
        when(items.submissionIds(anyLong(), anyCollection())).thenReturn(rows);
        when(reviews.page(any(), anyInt()))
                .thenReturn(Arrays.stream(ended).map(Ended::row).toList());
        var ids = Arrays.stream(ended).map(one -> one.row().getReviewId()).toList();
        when(reviews.holdingContent(anyLong(), any())).thenReturn(ids);
        Map<SubmittedVersions.Ref, SubmittedVersions.State> states =
                Arrays.stream(ended).collect(Collectors.toMap(Ended::ref, ignored -> SubmittedVersions.State.ENDED));
        when(versions.states(anyLong(), any())).thenReturn(states);
    }

    private static void sweep(EndedVersionCheckSweeper sweeper) {
        TwoOrganizations.FIRST.bind().run(sweeper::sweepNow);
    }

    private EndedVersionCheckSweeper sweeper() {
        return sweeper(Clock.systemUTC());
    }

    private EndedVersionCheckSweeper sweeper(Clock clock) {
        return new EndedVersionCheckSweeper(
                reviews,
                mock(CheckRepository.class),
                eraser,
                answers,
                context,
                items,
                versions,
                runtime,
                name -> cleanup,
                mock(PlatformTransactionManager.class),
                clock);
    }
}
