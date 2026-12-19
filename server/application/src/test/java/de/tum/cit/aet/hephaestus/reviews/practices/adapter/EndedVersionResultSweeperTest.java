package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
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

import de.tum.cit.aet.hephaestus.core.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.practices.adapter.EndedVersionRepository.ReviewedVersion;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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

class EndedVersionResultSweeperTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;

    private final EndedVersionRepository reviews = mock(EndedVersionRepository.class);
    private final DerivedResultEraser eraser = mock(DerivedResultEraser.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final ReviewRuntimeQuery runtime = mock(ReviewRuntimeQuery.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void shouldSucceedWithoutAnyReviewOfSubmittedWork() {
        when(reviews.page(any(), anyInt())).thenReturn(List.of());

        sweeper().sweepNow();

        assertThat(runs("success")).isOne();
    }

    @Test
    void shouldDeleteEveryOtherReviewAndStayIncompleteWhenACopyStillWaitsForCleanup() {
        var blocked = ended(review(1));
        var free = ended(review(2));
        states(blocked, free);
        when(eraser.erase(WORKSPACE, List.of(blocked.result()), AdviceStaleCause.WITHDRAWAL))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        when(eraser.erase(WORKSPACE, List.of(free.result()), AdviceStaleCause.WITHDRAWAL))
                .thenReturn(1);

        sweeper().sweepNow();

        verify(eraser).erase(WORKSPACE, List.of(free.result()), AdviceStaleCause.WITHDRAWAL);
        assertThat(runs("incomplete")).isOne();
    }

    @Test
    void shouldDeleteEveryOtherReviewAndFailWhenOneDeletionBreaks() {
        var broken = ended(review(1));
        var free = ended(review(2));
        states(broken, free);
        when(eraser.erase(WORKSPACE, List.of(broken.result()), AdviceStaleCause.WITHDRAWAL))
                .thenThrow(new IllegalStateException());
        when(eraser.erase(WORKSPACE, List.of(free.result()), AdviceStaleCause.WITHDRAWAL))
                .thenReturn(1);

        sweeper().sweepNow();

        verify(eraser).erase(WORKSPACE, List.of(free.result()), AdviceStaleCause.WITHDRAWAL);
        assertThat(runs("failure")).isOne();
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

        sweeper.sweepNow();

        verify(eraser).erase(WORKSPACE, List.of(first.result()), AdviceStaleCause.WITHDRAWAL);
        verify(eraser, never()).erase(WORKSPACE, List.of(second.result()), AdviceStaleCause.WITHDRAWAL);
        assertThat(runs("incomplete")).isOne();

        sweeper.sweepNow();

        verify(reviews).page(eq(cursor), anyInt());
        verify(eraser, times(2)).erase(WORKSPACE, List.of(first.result()), AdviceStaleCause.WITHDRAWAL);
        verify(eraser, times(2)).erase(WORKSPACE, List.of(second.result()), AdviceStaleCause.WITHDRAWAL);
        assertThat(runs("success")).isOne();
    }

    @Test
    void shouldLeaveAReviewThatHoldsNothingAloneEvenWhenItNamesNoKnownVersion() {
        var emptied = mock(ReviewedVersion.class);
        when(emptied.getWorkspaceId()).thenReturn(WORKSPACE);
        when(emptied.getReviewId()).thenReturn(UUID.randomUUID());
        when(reviews.page(any(), anyInt())).thenReturn(List.of(emptied));

        sweeper().sweepNow();

        verify(reviews, never()).lockReviewAndReusers(anyLong(), any());
        assertThat(runs("success")).isOne();
    }

    /** The fence comes before the review, as every eraser takes it. */
    @Test
    void shouldTakeTheContextFenceBeforeItLocksAReviewWhoseResultsItErases() {
        var ended = ended(review(1));
        // Read from the row before a verification starts: Mockito counts a call on a mock inside one as part of it.
        UUID review = ended.row().getReviewId();
        states(ended);

        sweeper().sweepNow();

        var order = inOrder(context, reviews, eraser);
        order.verify(context).exclude(List.of(WORKSPACE));
        order.verify(reviews).lockReviewAndReusers(WORKSPACE, review);
        order.verify(eraser).erase(WORKSPACE, List.of(ended.result()), AdviceStaleCause.WITHDRAWAL);
    }

    /** A review that erases no result does not refuse the workspace's turns, even for a moment. */
    @Test
    void shouldTakeNoContextFenceForAReviewWithNoResultsOrWithAnUnfinishedJob() {
        var empty = ended(review(1));
        var running = ended(review(2));
        UUID emptyId = empty.row().getReviewId();
        UUID runningId = running.row().getReviewId();
        when(reviews.resultIds(WORKSPACE, emptyId)).thenReturn(List.of());
        when(runtime.activeJobIds(WORKSPACE, runningId)).thenReturn(Set.of(UUID.randomUUID()));
        states(empty, running);

        sweeper().sweepNow();

        verify(context, never()).exclude(anyCollection());
        verify(eraser, never()).erase(anyLong(), any(), any());
    }

    private record Ended(ReviewedVersion row, SubmittedVersions.Ref ref, UUID result) {}

    private ReviewedVersion review(long item) {
        var row = mock(ReviewedVersion.class);
        when(row.getWorkspaceId()).thenReturn(WORKSPACE);
        when(row.getReviewId()).thenReturn(UUID.randomUUID());
        when(row.getItemId()).thenReturn(item);
        when(row.getVersionKind()).thenReturn("SUBMITTED_VERSION");
        when(row.getItemVersion()).thenReturn(UUID.randomUUID().toString());
        return row;
    }

    private Ended ended(ReviewedVersion row) {
        UUID result = UUID.randomUUID();
        // Read from the row before a stubbing starts: Mockito counts a call on a mock inside one as part of it.
        UUID review = row.getReviewId();
        var ref = new SubmittedVersions.Ref(
                row.getItemId(), UUID.fromString(Objects.requireNonNull(row.getItemVersion())));
        when(reviews.lockReviewAndReusers(WORKSPACE, review)).thenReturn(List.of(review));
        when(reviews.resultIds(WORKSPACE, review)).thenReturn(List.of(result));
        return new Ended(row, ref, result);
    }

    private void states(Ended... ended) {
        Map<Long, ItemRef> rows = Arrays.stream(ended)
                .map(Ended::ref)
                .collect(Collectors.toMap(
                        SubmittedVersions.Ref::teamItemId,
                        ref -> new ItemRef(
                                WORKSPACE,
                                ref.teamItemId(),
                                new ItemKind("team.board"),
                                ref.teamItemId(),
                                null,
                                null)));
        when(items.findAll(anyLong(), anyCollection())).thenReturn(rows);
        when(reviews.page(any(), anyInt()))
                .thenReturn(Arrays.stream(ended).map(Ended::row).toList());
        var ids = Arrays.stream(ended).map(one -> one.row().getReviewId()).toList();
        when(reviews.holdingContent(anyLong(), any())).thenReturn(ids);
        Map<SubmittedVersions.Ref, SubmittedVersions.State> states =
                Arrays.stream(ended).collect(Collectors.toMap(Ended::ref, ignored -> SubmittedVersions.State.ENDED));
        when(versions.states(anyLong(), any())).thenReturn(states);
    }

    private EndedVersionResultSweeper sweeper() {
        return sweeper(Clock.systemUTC());
    }

    private EndedVersionResultSweeper sweeper(Clock clock) {
        return new EndedVersionResultSweeper(
                reviews,
                mock(ResultRepository.class),
                eraser,
                context,
                items,
                versions,
                runtime,
                mock(ReviewJobOutputs.class),
                new PrivacyJobMetrics(registry),
                mock(PlatformTransactionManager.class),
                clock);
    }

    private double runs(String outcome) {
        return registry.get(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .tag("job", "team_result_cleanup")
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
