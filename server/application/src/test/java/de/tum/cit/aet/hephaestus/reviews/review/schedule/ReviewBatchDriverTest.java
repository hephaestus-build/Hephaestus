package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SavedCaseExpiryRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.reviews.review.CaseRetentionFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopesFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.slf4j.LoggerFactory;

class ReviewBatchDriverTest extends BaseUnitTest {
    final ReviewBatchRepository batches = mock(ReviewBatchRepository.class);
    final ReviewBatchScopeQuery scope = mock(ReviewBatchScopeQuery.class);
    final ReviewBatchSubmitter submitter = mock(ReviewBatchSubmitter.class);
    final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    final ReviewBudget budget = mock(ReviewBudget.class);
    final ReviewBatchSpend spend = mock(ReviewBatchSpend.class);
    final ReviewRepository reviews = mock(ReviewRepository.class);
    final RunModelRoutes models = mock(RunModelRoutes.class);
    final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    final RecordedExpiryRuns caseRuns = new RecordedExpiryRuns();
    final ReviewBatchDriver driver = new ReviewBatchDriver(
            batches,
            scope,
            submitter,
            WorkspacePortFixtures.queries(workspaces),
            budget,
            models,
            new ReviewBatchProperties(2, Duration.ofDays(400), 100, Duration.ofDays(90)),
            Clock.fixed(now, ZoneOffset.UTC),
            reviews,
            spend,
            ScanScopesFixtures.repositories(),
            CaseRetentionFixtures.withoutCases(caseRuns));
    ReviewBatch batch;
    Workspace workspace;

    @BeforeEach
    void setUp() {
        batch = ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .kind("scm.pull_request")
                .origin(ReviewBatchOrigin.BACKFILL)
                .status(ReviewBatchStatus.RUNNING)
                .createdAt(now)
                .updatedAt(now)
                .build();
        workspace = new Workspace();
        workspace.setId(1L);
        workspace.resume();
        lenient().when(spend.remaining(batch)).thenReturn(new ReviewBatchSpend.Snapshot(null, true));
        lenient().when(workspaces.findById(1L)).thenReturn(Optional.of(workspace));
        lenient().when(models.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        lenient().when(budget.canRequest(1, ReviewKind.ITEM, null)).thenReturn(true);
        lenient().when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of(1L));
    }

    @Test
    void shouldEndAScheduledRunWhenItsFixedCapIsSpent() {
        batch.setOrigin(ReviewBatchOrigin.SCHEDULE);
        batch.setKind("scm.repository");
        batch.setBudgetUsd(BigDecimal.ONE);
        when(spend.remaining(batch)).thenReturn(new ReviewBatchSpend.Snapshot(BigDecimal.ZERO, true));
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.BUDGET_EXHAUSTED);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getFinishedAt()).isEqualTo(now);
        assertThat(batch.getCursorItemId()).isNull();
        verifyNoInteractions(submitter);
    }

    @Test
    void shouldEndAnExistingScheduledBudgetPauseOnTheNextTick() {
        batch.setOrigin(ReviewBatchOrigin.SCHEDULE);
        batch.setKind("scm.repository");
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));
        batch.pause(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        batch.setBudgetUsd(BigDecimal.ONE);
        when(spend.remaining(batch)).thenReturn(new ReviewBatchSpend.Snapshot(BigDecimal.ZERO, true));

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.BUDGET_EXHAUSTED);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getFinishedAt()).isEqualTo(now);
    }

    @ParameterizedTest
    @EnumSource(ReviewBatchOrigin.class)
    void shouldCompleteAnEmptyScopeEvenWhenNoBudgetRemains(ReviewBatchOrigin origin) {
        batch.setOrigin(origin);
        batch.pause(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of());
        lenient().when(budget.canRequest(1, ReviewKind.ITEM, null)).thenReturn(false);

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.COMPLETED);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getFinishedAt()).isEqualTo(now);
        verifyNoInteractions(spend, budget, submitter);
    }

    @Test
    void shouldKeepUnpricedScheduledUsagePausedUntilItsCostIsKnown() {
        batch.setOrigin(ReviewBatchOrigin.SCHEDULE);
        batch.setKind("scm.repository");
        batch.setBudgetUsd(BigDecimal.ONE);
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));
        when(spend.remaining(batch)).thenReturn(new ReviewBatchSpend.Snapshot(null, false));

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        assertThat(batch.getFinishedAt()).isNull();
    }

    @Test
    void shouldKeepAScheduledRunPausedWhenOnlyWorkspaceFundingIsUnavailable() {
        batch.setOrigin(ReviewBatchOrigin.SCHEDULE);
        batch.setKind("scm.repository");
        batch.setBudgetUsd(BigDecimal.ONE);
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));
        when(spend.remaining(batch)).thenReturn(new ReviewBatchSpend.Snapshot(BigDecimal.ONE, true));
        when(budget.canRequest(1, ReviewKind.SCAN, BigDecimal.ONE)).thenReturn(false);

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        assertThat(batch.getFinishedAt()).isNull();
    }

    @Test
    void exhaustedBudgetPausesWithoutAdvancingCursor() {
        batch.setUpdatedAt(now.minusSeconds(3600));
        when(budget.canRequest(1, ReviewKind.ITEM, null)).thenReturn(false);
        driver.advance(batch);
        assertThat(batch.getUpdatedAt()).isEqualTo(now);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        assertThat(batch.getCursorItemId()).isNull();
        verifyNoInteractions(submitter);
    }

    @Test
    void resumedBudgetContinuesFromTheStoredCursor() {
        batch.pause(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
        batch.setCursorItemId(5L);
        when(scope.next(1, batch.getId(), 5L, 2)).thenReturn(List.of(6L));
        when(submitter.offer(batch, 6, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());
        driver.advance(batch);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getCursorItemId()).isEqualTo(6L);
        assertThat(batch.getSubmittedCount()).isOne();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewBatchPauseReason.class,
            names = {"REVIEW_MODEL_UNBOUND", "WORKSPACE_UNAVAILABLE"})
    void shouldContinueFromTheStoredCursorWhenAPrerequisiteRecovers(ReviewBatchPauseReason reason) {
        batch.setCursorItemId(5L);
        when(scope.next(1, batch.getId(), 5L, 2)).thenReturn(List.of(6L));
        if (reason == ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND) {
            when(models.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(false);
        } else {
            workspace.suspend();
        }
        driver.advance(batch);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(reason);
        assertThat(batch.getCursorItemId()).isEqualTo(5L);

        when(models.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        workspace.resume();
        when(submitter.offer(batch, 6, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getCursorItemId()).isEqualTo(6L);
        assertThat(batch.getSubmittedCount()).isOne();
    }

    @Test
    void shouldKeepItsPlaceAndOfferTheItemAgainWhenAnOfferIsDeferred() {
        batch.setCursorItemId(5L);
        batch.setUpdatedAt(now.minusSeconds(3600));
        when(scope.next(1, batch.getId(), 5L, 2)).thenReturn(List.of(6L));
        when(submitter.offer(batch, 6, null))
                .thenReturn(
                        new ReviewBatchSubmitter.SubmissionOutcome.Deferred(),
                        new ReviewBatchSubmitter.SubmissionOutcome.Submitted());

        driver.advance(batch);

        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(batch.getCursorItemId()).isEqualTo(5L);
        assertThat(batch.getFailedCount()).isZero();
        assertThat(batch.getSkippedCount()).isZero();
        // The driver takes the batches that waited longest, so a deferred batch goes behind the others.
        assertThat(batch.getUpdatedAt()).isEqualTo(now);

        driver.advance(batch);

        assertThat(batch.getCursorItemId()).isEqualTo(6L);
        assertThat(batch.getSubmittedCount()).isOne();
    }

    @Test
    void oneFailedItemDoesNotStopTheNextTarget() {
        when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of(1L, 2L));
        when(submitter.offer(batch, 1, null)).thenThrow(new IllegalStateException("unavailable"));
        when(submitter.offer(batch, 2, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());
        driver.advance(batch);
        assertThat(batch.getFailedCount()).isOne();
        assertThat(batch.getSubmittedCount()).isOne();
        assertThat(batch.getCursorItemId()).isEqualTo(2L);
    }

    /** The place that threw the refusal can tell a person's choice from a lost connection, so the line names neither. */
    @Test
    void shouldLogRefusedWorkLikeWorkWhoseConnectionIsGone() {
        when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of(1L, 2L));
        when(submitter.offer(batch, 1, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "consent"));
        when(submitter.offer(batch, 2, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "connection"));
        var logger = (Logger) LoggerFactory.getLogger(ReviewBatchDriver.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            driver.advance(batch);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(batch.getFailedCount()).isEqualTo(2);
        assertThat(appender.list)
                .hasSize(2)
                .allSatisfy(line -> assertThat(line.getThrowableProxy()).isNull());
        assertThat(appender.list.getFirst().getFormattedMessage().replace("item 1", "item 2"))
                .isEqualTo(appender.list.get(1).getFormattedMessage());
    }

    @Test
    void shouldPassOverTheSavedCasesWhenNoBatchRuns() {
        driver.tick();

        assertThat(caseRuns.reports).containsExactly("ended: 0 deleted, complete");
    }

    @Test
    void shouldEndItsPassWhenTheSavedCasesFail() {
        caseRuns.refusesTheEnd = true;

        assertThatCode(driver::tick).doesNotThrowAnyException();
        assertThat(caseRuns.reports).containsExactly("failed: 0 deleted");
    }

    private static final class RecordedExpiryRuns implements SavedCaseExpiryRuns {
        final List<String> reports = new ArrayList<>();
        boolean refusesTheEnd;

        @Override
        public void savedCaseExpiryEnded(long deleted, boolean complete) {
            if (refusesTheEnd) throw new IllegalStateException("cases");
            reports.add("ended: %d deleted, %s".formatted(deleted, complete ? "complete" : "incomplete"));
        }

        @Override
        public void savedCaseExpiryFailed(long deleted) {
            reports.add("failed: %d deleted".formatted(deleted));
        }
    }

    @Test
    void emptyFrozenScopeCompletesBatch() {
        when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of());
        driver.advance(batch);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.COMPLETED);
        assertThat(batch.getFinishedAt()).isEqualTo(now);
    }

    @Test
    void cancelledBatchDoesNotOfferMoreWork() {
        batch.cancel(Instant.EPOCH);
        driver.advance(batch);
        verifyNoInteractions(submitter, scope);
    }

    @Test
    void missingModelHasItsOwnPauseReason() {
        when(models.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(false);
        driver.advance(batch);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND);
    }

    @Test
    void missingWorkspaceHasItsOwnPauseReason() {
        when(workspaces.findById(1L)).thenReturn(Optional.empty());
        driver.advance(batch);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.WORKSPACE_UNAVAILABLE);
    }

    @Test
    void competingScanKeepsTheTargetAndDoesNotRecordAFailure() {
        batch.setKind("scm.repository");
        when(budget.canRequest(1, ReviewKind.SCAN, null)).thenReturn(true);
        when(reviews.existsByWorkspaceIdAndKindAndStatusIn(
                        ArgumentMatchers.eq(1L),
                        ArgumentMatchers.eq(ReviewKind.SCAN),
                        ArgumentMatchers.anyCollection()))
                .thenReturn(false);
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));
        when(submitter.offer(batch, 6, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Deferred());
        driver.advance(batch);
        assertThat(batch.getCursorItemId()).isNull();
        assertThat(batch.getFailedCount()).isZero();
        assertThat(batch.getSubmittedCount()).isZero();
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(batch.getPauseReason()).isNull();
    }

    @Test
    void shouldRetainTheNextItemWhenBudgetIsExhaustedPartwayThroughATick() {
        when(scope.next(1, batch.getId(), null, 2)).thenReturn(List.of(1L, 2L));
        when(submitter.offer(batch, 1, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());
        when(submitter.offer(batch, 2, null))
                .thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Paused(ReviewBatchPauseReason.BUDGET_EXHAUSTED));
        driver.advance(batch);
        assertThat(batch.getCursorItemId()).isEqualTo(1L);
        assertThat(batch.getSubmittedCount()).isOne();
        assertThat(batch.getFailedCount()).isZero();
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
    }

    @Test
    void shouldMoveAWaitingScanBehindOtherRunningBatches() {
        batch.setKind("scm.repository");
        batch.setUpdatedAt(now.minusSeconds(3600));
        when(reviews.existsByWorkspaceIdAndKindAndStatusIn(
                        ArgumentMatchers.eq(1L),
                        ArgumentMatchers.eq(ReviewKind.SCAN),
                        ArgumentMatchers.anyCollection()))
                .thenReturn(true);
        driver.advance(batch);
        assertThat(batch.getUpdatedAt()).isEqualTo(now);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(batch.getCursorItemId()).isNull();
        verifyNoInteractions(submitter, scope);
    }

    @Test
    void shouldKeepAnAdministrativePauseWhenBudgetReturns() {
        batch.pause(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
        driver.advance(batch);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
        assertThat(batch.getPauseReason()).isEqualTo(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
        verifyNoInteractions(submitter, scope);
    }

    @Test
    void shouldAdvancePastAnUnavailableRepository() {
        batch.setKind("scm.repository");
        when(budget.canRequest(1, ReviewKind.SCAN, null)).thenReturn(true);
        when(scope.next(1, batch.getId(), null, 1)).thenReturn(List.of(6L));
        var reason = ReviewBatchSkipReason.SOURCE_UNAVAILABLE;
        when(submitter.offer(batch, 6, null)).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(reason));
        driver.advance(batch);
        assertThat(batch.getCursorItemId()).isEqualTo(6L);
        assertThat(batch.getSkippedCount()).isOne();
        assertThat(batch.getSkipReasonCounts()).containsOnlyKeys(reason).containsEntry(reason, 1);
        assertThat(batch.getFailedCount()).isZero();
        when(scope.next(1, batch.getId(), 6L, 1)).thenReturn(List.of());
        driver.advance(batch);
        assertThat(batch.getStatus()).isEqualTo(ReviewBatchStatus.COMPLETED);
    }
}
