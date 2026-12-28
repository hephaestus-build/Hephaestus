package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanReuse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class ScanDriverTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
    private final ReviewScanStore scans = mock(ReviewScanStore.class);
    private final ReviewScanReuse reuse = mock(ReviewScanReuse.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final ScanService inventory = mock(ScanService.class);
    private final ScanBudget budget = mock(ScanBudget.class);
    private final ReviewQueue queue = mock(ReviewQueue.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobLifecycleService lifecycle = mock(ReviewJobLifecycleService.class);
    private final ReviewStart starts = mock(ReviewStart.class);
    private final ReviewAssignmentSnapshot assignment = RuntimeReviewTestData.assignment(null, null);
    private final ReviewSnapshot review = RuntimeReviewTestData.review(ReviewKind.SCAN, assignment);
    private final ScanDriver driver = new ScanDriver(
            scans,
            reuse,
            reviews,
            starts,
            inventory,
            budget,
            queue,
            jobs,
            lifecycle,
            mock(TransactionTemplate.class),
            new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(1)),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setup() {
        when(jobs.findActiveId(any(), anyLong(), any())).thenReturn(Optional.empty());
        lenient().when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of(assignment));
    }

    private void givenActive(ScanExecutionSnapshot... states) {
        when(scans.active(anyInt()))
                .thenAnswer(call -> Stream.of(states)
                        .limit(call.<Integer>getArgument(0))
                        .map(state -> new ReviewScanStore.ActiveScan(
                                state.review().workspaceId(), state.review().id()))
                        .toList());
        for (var state : states)
            when(scans.lock(state.review().workspaceId(), state.review().id())).thenReturn(state);
    }

    private ScanExecutionSnapshot state(long listed, long judged, long reused, long withheld, boolean cancel) {
        return new ScanExecutionSnapshot(
                review,
                ReviewStatus.RUNNING,
                BigDecimal.TEN,
                NOW.minusSeconds(30),
                cancel,
                false,
                true,
                true,
                Set.of(31L),
                listed,
                judged,
                reused,
                withheld);
    }

    @Test
    void waitsForTheActiveInvocation() {
        when(jobs.findActiveId(any(), anyLong(), any()))
                .thenReturn(Optional.of(RuntimeReviewTestData.job().getId()));
        driver.advance(state(1, 0, 0, 0, false));
        verifyNoInteractions(budget, queue, scans, reviews);
    }

    @Test
    void waitsForTerminalProcessingBeforeReusingOrClosing() {
        when(jobs.hasUnsettledInvocation(1, review.id())).thenReturn(true);
        driver.advance(state(1, 0, 0, 0, false));
        verifyNoInteractions(budget, queue, scans, reviews);
    }

    @Test
    void closesWithBudgetReasonWithoutStartingAFile() {
        driver.advance(state(1, 0, 0, 0, false));
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.BUDGET);
        verifyNoInteractions(queue);
    }

    @Test
    void shouldWaitWithoutClosingUntilSomeoneChoosesTheMonthlyBudget() {
        var state = state(1, 0, 0, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ScanBudgetNotChosenException("Nobody has chosen a monthly budget."))
                .thenReturn(true);

        driver.advance(state);
        verify(starts).requeue(1, review.id());
        verifyNoInteractions(queue, reviews);

        driver.advance(state);
        verify(queue).enqueue(review, assignment.item().itemId(), List.of(assignment.id()));
        verifyNoInteractions(reviews);
    }

    @Test
    void queuesOnlyOneFileThroughTheExistingQueue() {
        var state = state(1, 0, 0, 0, false);
        when(budget.permits(state, List.of(assignment))).thenReturn(true);
        driver.advance(state);
        verify(queue).enqueue(review, assignment.item().itemId(), List.of(assignment.id()));
        verifyNoInteractions(reviews);
    }

    @Test
    void aWithheldMemberCannotCloseAsComplete() {
        var state = state(1, 0, 0, 1, false);
        when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of());
        when(scans.lock(1, review.id())).thenReturn(state);
        driver.advance(state);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.RESULT_WITHHELD);
    }

    @Test
    void aFullyReusedScanClosesWithoutCallingAModel() {
        var state = state(1, 0, 1, 0, false);
        when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of());
        when(scans.lock(1, review.id())).thenReturn(state);
        driver.advance(state);
        assertCompletion(ReviewStatus.COMPLETE, null);
        verifyNoInteractions(budget, queue);
    }

    @Test
    void shouldCompleteWhenEveryInventoriedFileIsAnExplicitExclusion() {
        var state = state(0, 0, 0, 0, false);
        when(scans.pending(anyLong(), any(), anyInt())).thenReturn(List.of());
        when(scans.lock(1, review.id())).thenReturn(state);
        driver.advance(state);
        assertCompletion(ReviewStatus.COMPLETE, null);
        verifyNoInteractions(budget, queue);
    }

    @Test
    void cancellationWaitsForItsRunningJob() {
        var job = RuntimeReviewTestData.job();
        when(jobs.findActiveId(any(), anyLong(), any())).thenReturn(Optional.of(job.getId()));
        driver.advance(state(1, 0, 0, 0, true));
        verify(lifecycle).cancel(1L, job.getId());
        verifyNoInteractions(reviews, queue);
    }

    @Test
    void cancellationWithoutAnInvocationClosesImmediately() {
        driver.advance(state(1, 0, 0, 0, true));
        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
    }

    private void assertCompletion(ReviewStatus status, @Nullable ReviewStopReason reason) {
        var capture = ArgumentCaptor.forClass(ReviewCompletion.class);
        verify(reviews).complete(ArgumentMatchers.eq(1L), ArgumentMatchers.eq(review.id()), capture.capture());
        assertThat(capture.getValue().status()).isEqualTo(status);
        assertThat(capture.getValue().reason()).isEqualTo(reason);
    }

    @Test
    void expiredScansStopBeforeStartingAnotherFile() {
        var expired = new ScanExecutionSnapshot(
                review,
                ReviewStatus.RUNNING,
                BigDecimal.TEN,
                NOW.minusSeconds(3600),
                false,
                false,
                true,
                true,
                Set.of(31L),
                1,
                0,
                0,
                0);
        driver.advance(expired);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.DEADLINE);
        verifyNoInteractions(budget, queue);
    }

    @Test
    void changedJudgmentOptionsCannotRunUnderTheOldMethodDigest() {
        var state = state(1, 0, 0, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ReviewJobStateConflictException("The judgment options changed"));
        driver.advance(state);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.MODEL_CHANGED);
        verifyNoInteractions(queue);
    }

    @Test
    void shouldCloseWhenTheTeamRuleChangesAfterReuse() {
        var state = state(2, 0, 1, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ScanBudget.PermissionLost(ReviewStopReason.TEAM_AI_NOT_PERMITTED));
        driver.advance(state);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(queue);
    }

    @ParameterizedTest
    @CsvSource({"0, 0, CANCELLED", "1, 0, PARTIAL", "0, 1, PARTIAL"})
    void shouldKeepMeasuredFilesWhenPermissionIsLost(long judged, long reused, ReviewStatus expected) {
        var state = state(judged + reused + 1, judged, reused, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ScanBudget.PermissionLost(ReviewStopReason.AUTHORITY_CHANGED));
        driver.advance(state);
        assertCompletion(expected, ReviewStopReason.AUTHORITY_CHANGED);
        verifyNoInteractions(queue);
    }

    @Test
    void shouldStopAnUnavailableModelWithItsOwnReason() {
        var state = state(2, 1, 0, 0, false);
        when(budget.permits(state, List.of(assignment))).thenThrow(new ScanModelUnavailableException("Unavailable"));
        driver.advance(state);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.MODEL_UNAVAILABLE);
        verifyNoInteractions(queue);
    }

    /** Nothing was erased and the model is not at fault: a file whose source no owner attributes closes the scan. */
    @Test
    void shouldStopAScanWhoseNextFileHasAnUnattributedSourceWithThatReason() {
        var state = state(1, 0, 0, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ScanAttributionUnknownException(new ReviewMemberAiPolicy.SourceAttributionUnknown()));
        driver.advance(state);
        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN);
        verifyNoInteractions(queue);
    }

    @ParameterizedTest
    @CsvSource({"0, 1, CANCELLED", "1, 0, PARTIAL"})
    void shouldCloseWithUnknownAttributionWhenAJobRecordsThatCancellation(
            long judged, long withheld, ReviewStatus expectedStatus) {
        var state = state(judged + 1, judged, 0, withheld, false);
        givenActive(state);
        when(jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                        review.id(), 1L, ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN))
                .thenReturn(true);

        running().tick();

        assertCompletion(expectedStatus, ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN);
        verify(scans, never()).pending(anyLong(), any(), anyInt());
        verifyNoInteractions(reuse, budget, queue);
    }

    @Test
    void shouldCloseTheScanAsPartialWhenBudgetBindingFindsUnknownAttributionAfterAJudgedFile() {
        var state = state(2, 1, 0, 0, false);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ScanAttributionUnknownException(new ReviewMemberAiPolicy.SourceAttributionUnknown()));
        driver.advance(state);
        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    @Test
    void shouldNotMislabelAnUnexpectedFaultAsModelUnavailability() {
        var state = state(1, 0, 0, 0, false);
        when(budget.permits(state, List.of(assignment))).thenThrow(new IllegalStateException("Unexpected fault"));
        assertThatThrownBy(() -> driver.advance(state)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(reviews, queue);
    }

    @Test
    void shouldEnumerateOutsideTheLockedTransactionAndRecordAfterRelocking() {
        var inside = new AtomicBoolean();
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> {
            inside.set(true);
            return new SimpleTransactionStatus();
        });
        doAnswer(call -> {
                    inside.set(false);
                    return null;
                })
                .when(manager)
                .commit(any());
        var recorded = state(1, 0, 0, 0, false);
        var initial = new ScanExecutionSnapshot(
                review,
                ReviewStatus.QUEUED,
                BigDecimal.TEN,
                recorded.createdAt(),
                false,
                false,
                false,
                false,
                Set.of(),
                0,
                0,
                0,
                0);
        givenActive(initial);
        when(scans.lock(1, review.id())).thenReturn(initial, initial, initial, recorded);
        when(reviews.start(1, review.id())).thenReturn(true);
        var prepared = new ScanService.PreparedInventory(List.of(), Map.of(), List.of());
        when(inventory.prepare(review)).thenAnswer(call -> {
            assertThat(inside).isFalse();
            return prepared;
        });
        doAnswer(call -> {
                    assertThat(inside).isFalse();
                    return null;
                })
                .when(reuse)
                .reuseListed(1, review.id(), recorded.createdAt().plus(Duration.ofHours(1)));
        doAnswer(call -> {
                    assertThat(inside).isTrue();
                    return null;
                })
                .when(inventory)
                .record(review, prepared);
        new ScanDriver(
                        scans,
                        reuse,
                        reviews,
                        mock(ReviewStart.class),
                        inventory,
                        budget,
                        queue,
                        jobs,
                        lifecycle,
                        new TransactionTemplate(manager),
                        new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(1)),
                        Clock.fixed(NOW, ZoneOffset.UTC))
                .tick();
        verify(inventory).record(review, prepared);
        assertThat(inside).isFalse();
    }

    /** The driver in transactions that run their work. */
    private ScanDriver running() {
        var manager = mock(PlatformTransactionManager.class);
        lenient().when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new ScanDriver(
                scans,
                reuse,
                reviews,
                starts,
                inventory,
                budget,
                queue,
                jobs,
                lifecycle,
                new TransactionTemplate(manager),
                new ScanProperties(100, 10000, Duration.ofMinutes(1), Duration.ofHours(1)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** #5527 row 4: a refused team scan reuses nothing, spends no budget, queues no file and says why it closed. */
    @Test
    void shouldCloseATeamScanThatNoTeamAiRulePermitsBeforeReuseOrBudget() {
        var state = state(3, 0, 0, 0, false);
        givenActive(state);
        when(budget.refusesTeamWork(state)).thenReturn(true);

        running().tick();

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(reuse, queue);
        verify(budget, never()).permits(any(), any());
    }

    /** #5527 row 4: what the scan measured before stays, and it closes as partial. */
    @Test
    void shouldKeepWhatARefusedTeamScanMeasuredBefore() {
        var state = state(3, 1, 1, 0, false);
        givenActive(state);
        when(budget.refusesTeamWork(state)).thenReturn(true);

        running().tick();

        assertCompletion(ReviewStatus.PARTIAL, ReviewStopReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(reuse, queue);
    }

    /** #5527 row 4: after a claim cancelled a file for the team AI rule, the scan queues no further file. */
    @Test
    void shouldCloseAfterATeamClaimCancelWithoutQueueingTheNextFile() {
        when(jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                        review.id(), 1L, ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED))
                .thenReturn(true);

        driver.advance(state(3, 0, 0, 0, false));

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(budget, queue);
    }

    @Test
    void shouldSkipReuseAfterATeamClaimCancelEvenWhenTheRuleNowPermitsWork() {
        var state = state(3, 0, 0, 1, false);
        givenActive(state);
        when(jobs.existsByReviewIdAndWorkspaceIdAndCancellationReason(
                        review.id(), 1L, ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED))
                .thenReturn(true);

        running().tick();

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(reuse, queue);
    }

    @Test
    void shouldNotCancelAQueuedFileAsRequesterWhenTheTeamRuleRefusesIt() {
        var state = state(3, 0, 0, 0, false);
        var job = RuntimeReviewTestData.job();
        givenActive(state);
        when(budget.refusesTeamWork(state)).thenReturn(true);
        when(jobs.findActiveId(any(), anyLong(), any())).thenReturn(Optional.of(job.getId()));

        running().tick();

        verify(lifecycle, never()).cancel(1L, job.getId());
        verify(lifecycle).cancel(1L, job.getId(), ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(reuse, queue);
    }

    @Test
    void shouldLeaveTheScanOpenWhenTheTeamRuleFailsDuringBudgetBinding() {
        var state = state(3, 0, 0, 0, false);
        givenActive(state);
        when(budget.permits(state, List.of(assignment)))
                .thenThrow(new ReviewMemberAiPolicy.TeamAiRuleUnreadable(
                        new DataAccessResourceFailureException("Rule read failed")));

        running().tick();

        verifyNoInteractions(reviews, queue);
    }

    /** #5527 row 12: a team AI rule that cannot be read leaves the scan open, never closed as an error. */
    @Test
    void shouldLeaveTheScanOpenWhenTheTeamAiRuleCannotBeRead() {
        var state = state(3, 0, 0, 0, false);
        givenActive(state);
        when(budget.refusesTeamWork(state)).thenThrow(new IllegalStateException("The rule cannot be read"));

        running().tick();

        verifyNoInteractions(reviews, reuse, queue);
        verify(budget, never()).permits(any(), any());
    }

    private ScanExecutionSnapshot scan(
            ReviewSnapshot scanned,
            ReviewStatus status,
            Instant createdAt,
            boolean cancel,
            boolean itemRemoved,
            boolean recorded) {
        return new ScanExecutionSnapshot(
                scanned,
                status,
                BigDecimal.TEN,
                createdAt,
                cancel,
                itemRemoved,
                recorded,
                recorded,
                recorded ? Set.of(31L) : Set.of(),
                recorded ? 1 : 0,
                0,
                0,
                0);
    }

    /** The scan's item is gone and its files are listed. */
    private ScanExecutionSnapshot removed(boolean cancel, Instant createdAt) {
        return scan(review, ReviewStatus.RUNNING, createdAt, cancel, true, true);
    }

    private ReviewSnapshot inAnotherWorkspace() {
        return inWorkspace(2);
    }

    private ReviewSnapshot inWorkspace(long workspaceId) {
        return new ReviewSnapshot(
                UUID.randomUUID(),
                workspaceId,
                new ItemRef(workspaceId, 3, review.item().kind(), 21L, null, null),
                ReviewKind.SCAN,
                review.version(),
                ReviewOrigin.REQUEST,
                1,
                review.practices());
    }

    @Test
    void shouldEndAQueuedScanOfARemovedItemAndListAnotherWorkspacesFilesInTheSameTick() {
        var gone = scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, true, false);
        var other = scan(inAnotherWorkspace(), ReviewStatus.QUEUED, NOW.minusSeconds(20), false, false, false);
        givenActive(gone, other);
        when(reviews.start(2, other.review().id())).thenReturn(true);
        var prepared = new ScanService.PreparedInventory(List.of(), Map.of(), List.of());
        when(inventory.prepare(other.review())).thenReturn(prepared);

        try (var log = new LogCapture(ScanDriver.class)) {
            running().tick();

            assertThat(log.events("practice_review.item_removed"))
                    .containsExactly(Map.of(
                            "event.name",
                            "practice_review.item_removed",
                            "review.id",
                            review.id().toString(),
                            "workspace.id",
                            "1"));
        }

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
        verify(inventory).record(other.review(), prepared);
        verify(inventory, never()).prepare(review);
        verify(budget, never()).refusesTeamWork(gone);
        verify(reuse, never()).reuseListed(eq(1L), any(), any());
    }

    @Test
    void shouldCancelTheRunningFileOfARemovedItemAndCloseAfterItSettles() {
        var gone = removed(false, NOW.minusSeconds(30));
        var job = RuntimeReviewTestData.job().getId();
        givenActive(gone);
        when(jobs.findActiveId(any(), anyLong(), any()))
                .thenReturn(Optional.of(job))
                .thenReturn(Optional.empty());
        when(jobs.hasUnsettledInvocation(1, review.id())).thenReturn(true, false);
        var driver = running();

        driver.tick();
        verify(lifecycle).cancel(1L, job, ReviewJobCancellationReason.REVIEW_ENDED);
        driver.tick();
        verifyNoInteractions(reviews);

        driver.tick();
        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
        verifyNoInteractions(budget, reuse, queue);
    }

    /** The store ends the scan of another engine when the driver locks it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveAScanThatEndedWhenItWasLocked(boolean recorded) {
        var ended = scan(review, ReviewStatus.CANCELLED, NOW.minusSeconds(30), false, false, recorded);
        var stopping = scan(inAnotherWorkspace(), ReviewStatus.RUNNING, NOW.minusSeconds(20), true, false, true);
        givenActive(ended, stopping);

        running().tick();

        var completed = ArgumentCaptor.forClass(UUID.class);
        verify(reviews).complete(anyLong(), completed.capture(), any());
        assertThat(completed.getAllValues()).containsExactly(stopping.review().id());
        verify(reuse, never()).reuseListed(eq(1L), any(), any());
        verifyNoInteractions(inventory, queue);
    }

    @Test
    void shouldAdvanceAnotherWorkspacesScanWhenAScanCannotBeLoaded() {
        var other = scan(inAnotherWorkspace(), ReviewStatus.RUNNING, NOW.minusSeconds(20), false, false, true);
        givenActive(state(1, 0, 0, 0, false), other);
        when(scans.lock(1, review.id())).thenThrow(new NoSuchElementException("The workspace was purged"));
        when(budget.permits(other, List.of(assignment))).thenReturn(true);

        try (var log = new LogCapture(ScanDriver.class)) {
            running().tick();

            assertThat(log.events("practice_review.scan_load_failed"))
                    .singleElement(InstanceOfAssertFactories.map(String.class, String.class))
                    .containsEntry("review.id", review.id().toString())
                    .containsEntry("workspace.id", "1");
        }

        verify(queue).enqueue(other.review(), assignment.item().itemId(), List.of(assignment.id()));
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldAdvanceAnotherWorkspacesScanWhenAFailedScanCannotClose() {
        var failing = state(1, 0, 0, 0, false);
        var other = scan(inAnotherWorkspace(), ReviewStatus.RUNNING, NOW.minusSeconds(20), false, false, true);
        givenActive(failing, other);
        when(budget.permits(failing, List.of(assignment))).thenThrow(new IllegalStateException("Unexpected fault"));
        when(budget.permits(other, List.of(assignment))).thenReturn(true);
        doThrow(new IllegalStateException("The review cannot close"))
                .when(reviews)
                .complete(eq(1L), eq(review.id()), any());

        running().tick();

        verify(queue).enqueue(other.review(), assignment.item().itemId(), List.of(assignment.id()));
    }

    /** A tick lists the files of one scan. One that can neither list nor close must not take that turn for ever. */
    @Test
    void shouldListAnotherWorkspacesFilesWhenAScanCanNeitherBeListedNorClose() {
        var failing = scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, false, false);
        var other = scan(inAnotherWorkspace(), ReviewStatus.QUEUED, NOW.minusSeconds(20), false, false, false);
        givenActive(failing, other);
        when(reviews.start(anyLong(), any())).thenReturn(true);
        when(inventory.prepare(review))
                .thenThrow(new ScanService.EnumerationFailure(ReviewStopReason.ENUMERATION_FAILED));
        doThrow(new IllegalStateException("The review cannot close"))
                .when(reviews)
                .complete(eq(1L), eq(review.id()), any());
        var prepared = new ScanService.PreparedInventory(List.of(), Map.of(), List.of());
        when(inventory.prepare(other.review())).thenReturn(prepared);
        var listed = listedFiles();

        running().tick();

        assertThat(listed).containsExactly(Map.entry(other.review().id(), prepared));
    }

    @Test
    void shouldListAnotherWorkspacesFilesWhileTheProviderPausesTheToolOfAScan() {
        var paused = scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, false, false);
        var other = scan(inAnotherWorkspace(), ReviewStatus.QUEUED, NOW.minusSeconds(20), false, false, false);
        givenActive(paused, other);
        when(starts.sourceWait(1, review.item().itemId())).thenReturn(ReviewStart.SourceWait.PAUSED);
        var statuses = statuses();
        var listed = listedFiles();
        var prepared = new ScanService.PreparedInventory(List.of(), Map.of(), List.of());
        when(inventory.prepare(other.review())).thenReturn(prepared);

        running().tick();

        assertThat(listed).containsExactly(Map.entry(other.review().id(), prepared));
        assertThat(statuses).containsExactly(Map.entry(other.review().id(), ReviewStatus.RUNNING));
    }

    /** A tick advances 20 scans. The older scans have their files or not, and only a paused one leaves its turn. */
    @ParameterizedTest
    @CsvSource({"false, true, true", "true, true, true", "true, false, false"})
    void shouldListTheScanBehindTwentyOlderOnesOnlyWhenTheProviderPausesTheirTool(
            boolean recorded, boolean paused, boolean listsLast) {
        var last = scan(inAnotherWorkspace(), ReviewStatus.QUEUED, NOW.minusSeconds(20), false, false, false);
        var older = Stream.generate(
                        () -> scan(inWorkspace(1), ReviewStatus.RUNNING, NOW.minusSeconds(30), false, false, recorded))
                .limit(20);
        givenActive(Stream.concat(older, Stream.of(last)).toArray(ScanExecutionSnapshot[]::new));
        when(starts.sourceWait(1, 3)).thenReturn(paused ? ReviewStart.SourceWait.PAUSED : null);
        when(jobs.findActiveId(any(), anyLong(), any())).thenReturn(Optional.of(UUID.randomUUID()));
        lenient().when(reviews.start(anyLong(), any())).thenReturn(true);
        lenient()
                .when(inventory.prepare(any()))
                .thenReturn(new ScanService.PreparedInventory(List.of(), Map.of(), List.of()));
        var listed = listedFiles();

        running().tick();

        assertThat(listed.keySet()).isEqualTo(listsLast ? Set.of(last.review().id()) : Set.of());
    }

    @Test
    void shouldListTheFilesAfterThePauseWhenItStartedDuringTheListing() {
        var waiting = scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, false, false);
        givenActive(waiting);
        when(starts.sourceWait(1, review.item().itemId())).thenReturn(null, ReviewStart.SourceWait.PAUSED, null);
        var statuses = statuses();
        var listed = listedFiles();
        var prepared = new ScanService.PreparedInventory(List.of(), Map.of(), List.of());
        when(inventory.prepare(review)).thenThrow(sourceNotReady()).thenReturn(prepared);
        var driver = running();

        driver.tick();

        assertThat(statuses).containsExactly(Map.entry(review.id(), ReviewStatus.QUEUED));
        assertThat(listed).isEmpty();

        driver.tick();

        assertThat(statuses).containsExactly(Map.entry(review.id(), ReviewStatus.RUNNING));
        assertThat(listed).containsExactly(Map.entry(review.id(), prepared));
    }

    /** The files that the driver records from now on, by the scan. */
    private Map<UUID, ScanService.PreparedInventory> listedFiles() {
        var listed = new HashMap<UUID, ScanService.PreparedInventory>();
        lenient()
                .doAnswer(call -> listed.put(call.<ReviewSnapshot>getArgument(0).id(), call.getArgument(1)))
                .when(inventory)
                .record(any(), any());
        return listed;
    }

    /** The status that the driver gives to each scan from now on. */
    private Map<UUID, ReviewStatus> statuses() {
        var statuses = new HashMap<UUID, ReviewStatus>();
        when(reviews.start(anyLong(), any())).thenAnswer(call -> {
            statuses.put(call.getArgument(1), ReviewStatus.RUNNING);
            return true;
        });
        lenient()
                .doAnswer(call -> statuses.put(call.getArgument(1), ReviewStatus.QUEUED))
                .when(starts)
                .requeue(anyLong(), any());
        lenient()
                .doAnswer(call -> statuses.put(
                        call.getArgument(1),
                        call.<ReviewCompletion>getArgument(2).status()))
                .when(reviews)
                .complete(anyLong(), any(), any());
        return statuses;
    }

    @Test
    void shouldFailAScanWhoseWorkIsNotReadyWithoutAPause() {
        givenActive(scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, false, false));
        when(reviews.start(1, review.id())).thenReturn(true);
        when(inventory.prepare(review)).thenThrow(sourceNotReady());

        running().tick();

        assertCompletion(ReviewStatus.FAILED, ReviewStopReason.ERROR);
        verify(starts, never()).requeue(anyLong(), any());
    }

    @ParameterizedTest
    @CsvSource({"true, 30, CANCELLED, CANCELLED", "false, 3600, PARTIAL, DEADLINE"})
    void shouldEndACancelledOrExpiredScanWhileTheProviderPausesItsTool(
            boolean cancel, long age, ReviewStatus status, ReviewStopReason reason) {
        givenActive(scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(age), cancel, false, false));
        lenient().when(starts.sourceWait(1, review.item().itemId())).thenReturn(ReviewStart.SourceWait.PAUSED);

        running().tick();

        assertCompletion(status, reason);
    }

    private static ItemCaptureException sourceNotReady() {
        return new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable");
    }

    @ParameterizedTest
    @CsvSource({"true, 30", "false, 3600", "true, 3600"})
    void shouldEndTheScanOfARemovedItemThatAPersonCancelledOrThatIsPastItsDeadline(boolean cancel, long age) {
        var gone = removed(cancel, NOW.minusSeconds(age));
        givenActive(gone);

        running().tick();

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
        verifyNoInteractions(budget, reuse, queue);
    }

    @Test
    void shouldKeepThePersonsCancellationOfAFileWhenItsItemIsAlsoRemoved() {
        var job = RuntimeReviewTestData.job().getId();
        when(jobs.findActiveId(any(), anyLong(), any())).thenReturn(Optional.of(job));

        driver.advance(removed(true, NOW.minusSeconds(30)));

        verify(lifecycle).cancel(1L, job);
        verifyNoInteractions(reviews);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordNoFilesAndNoFailureWhenTheItemIsRemovedWhileItsFilesAreListed(boolean listingFails) {
        var before = scan(review, ReviewStatus.QUEUED, NOW.minusSeconds(30), false, false, false);
        var after = scan(review, ReviewStatus.RUNNING, NOW.minusSeconds(30), false, true, false);
        givenActive(before);
        when(scans.lock(1, review.id())).thenReturn(before, before, after);
        when(reviews.start(1, review.id())).thenReturn(true);
        if (listingFails)
            when(inventory.prepare(review))
                    .thenThrow(new ScanService.EnumerationFailure(ReviewStopReason.ENUMERATION_FAILED));
        else
            when(inventory.prepare(review))
                    .thenReturn(new ScanService.PreparedInventory(List.of(), Map.of(), List.of()));

        running().tick();

        assertCompletion(ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);
        verify(inventory, never()).record(any(), any());
        verifyNoInteractions(queue);
    }
}
