package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopesFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

class ReviewBatchDriverIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitoredWork;

    @Autowired
    PracticeService practices;

    @Autowired
    ReviewBatchSubmitter reviewSubmitter;

    @Autowired
    ReviewBatchRepository batches;

    @Autowired
    ReviewBatchTargetRepository targets;

    @Autowired
    ReviewBatchScopeQuery scope;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    ReviewBudget budget;

    @Autowired
    ReviewBatchProperties properties;

    @Autowired
    Clock clock;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    ReviewBatchSpend spend;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LlmConnectionRepository llmConnections;

    @Autowired
    LlmModelRepository llmModels;

    @Autowired
    LlmModelResolver llmModelResolver;

    @Autowired
    WorkspaceModelAssignmentRepository modelAssignments;

    @Autowired
    ObjectMapper mapper;

    final RunModelRoutes models = mock(RunModelRoutes.class);
    final ReviewBatchSubmitter submitter = mock(ReviewBatchSubmitter.class);

    Scenario scenario;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        // The driver and the submitter ask separately for a ready model, and only the driver's answer is a mock.
        AdmittedReviewJobFixtures.snapshot(
                scenario.workspace(), llmConnections, llmModels, modelAssignments, llmModelResolver, mapper);
    }

    @ParameterizedTest
    @CsvSource({"REVIEW_MODEL_UNBOUND,BACKFILL", "WORKSPACE_UNAVAILABLE,SCHEDULE"})
    void shouldRevisitAPrerequisitePauseWithoutBeingStarvedByAdministrativePauses(
            ReviewBatchPauseReason reason, ReviewBatchOrigin origin) {
        // One tick takes the five longest unchanged pauses of the instance. These are older than those of other tests.
        var now = Instant.EPOCH.plusSeconds(3600);
        var adminPauses = new ArrayList<ReviewBatch>();
        for (int i = 0; i < 5; i++) {
            adminPauses.add(
                    paused(ReviewBatchPauseReason.PAUSED_BY_ADMIN, ReviewBatchOrigin.BACKFILL, now.minusSeconds(60)));
        }
        var batch = paused(reason, origin, now);
        long workspaceId = scenario.workspace().getId();
        long itemId = scenario.item().getId();
        targets.saveAndFlush(new ReviewBatchTarget(batch.getId(), itemId, workspaceId));
        when(models.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        when(submitter.offer(any(), eq(itemId), isNull()))
                .thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());

        driver(submitter, properties).tick();

        var continued = batches.findById(batch.getId()).orElseThrow();
        assertThat(continued.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(continued.getPauseReason()).isNull();
        assertThat(continued.getSubmittedCount()).isOne();
        assertThat(continued.getCursorItemId()).isEqualTo(itemId);
        for (var paused : adminPauses) {
            var stored = batches.findById(paused.getId()).orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
            assertThat(stored.getPauseReason()).isEqualTo(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
        }
    }

    @Test
    void shouldRecordNoActivePracticeWhenTheOnlyPracticeWasRemoved() {
        var work = monitoredWork.of(scenario);
        long itemId = work.item().getId();
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(itemId));
        practices.deletePractice(
                WorkspaceContext.fromWorkspace(scenario.workspace(), null, null),
                scenario.practice().getSlug());

        driver(reviewSubmitter, properties).advance(batch);

        var stored = assertStoredSkips(batch, itemId, Map.of(ReviewBatchSkipReason.NO_ACTIVE_PRACTICE, 1));
        assertThat(stored.getSkippedCount()).isOne();
    }

    @Test
    void shouldRecordScopeRefusalWhenTheFrozenTargetFallsOutsideTheScope() {
        var work = monitoredWork.of(scenario);
        long itemId = work.item().getId();
        var batch = running(ReviewBatchOrigin.SCHEDULE, List.of(itemId));
        var workspace = workspaces.findById(batch.getWorkspaceId()).orElseThrow();
        workspace.getReviewSettings().setReviewScopePeople(ReviewScopeMode.SELECTED);
        workspaces.saveAndFlush(workspace);

        driver(reviewSubmitter, properties).advance(batch);

        var stored = assertStoredSkips(batch, itemId, Map.of(ReviewBatchSkipReason.OUT_OF_REVIEW_SCOPE, 1));
        assertThat(stored.getSkippedCount()).isOne();
    }

    @Test
    void shouldKeepSkipCountsWhenANewDriverResumesFromTheStoredCursor() {
        long first = scenario.item().getId();
        long second = data.onOtherWork(scenario).item().getId();
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(first, second));
        var onePerTick = new ReviewBatchProperties(
                1, properties.maxWindow(), properties.maxItems(), properties.costHistoryWindow());
        var missingPractice = ReviewBatchSkipReason.NO_ACTIVE_PRACTICE;
        when(submitter.offer(any(), eq(first), isNull()))
                .thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(missingPractice));
        when(submitter.offer(any(), eq(second), isNull()))
                .thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(missingPractice));

        driver(submitter, onePerTick).advance(batch);
        var beforeRestart = assertStoredSkips(batch, first, Map.of(missingPractice, 1));
        assertThat(beforeRestart.getSkippedCount()).isOne();

        var restarted = driver(submitter, onePerTick);
        restarted.advance(beforeRestart);
        var afterRestart = assertStoredSkips(batch, second, Map.of(missingPractice, 2));
        assertThat(afterRestart.getSkippedCount()).isEqualTo(2);

        restarted.advance(afterRestart);
        var completed = assertStoredSkips(batch, second, Map.of(missingPractice, 2));
        assertThat(completed.getStatus()).isEqualTo(ReviewBatchStatus.COMPLETED);
        assertThat(completed.getSkippedCount()).isEqualTo(2);
        verify(submitter).offer(any(), eq(first), isNull());
        verify(submitter).offer(any(), eq(second), isNull());
    }

    @Test
    void shouldStoreEveryBatchSkipReason() {
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(scenario.item().getId()));
        for (var reason : ReviewBatchSkipReason.values()) {
            batch.recordSkip(reason);
        }
        batches.saveAndFlush(batch);

        assertThat(batches.findById(batch.getId())
                        .orElseThrow()
                        .getSkipReasonCounts()
                        .keySet())
                .containsExactlyInAnyOrder(ReviewBatchSkipReason.values());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"UNKNOWN_REASON\": 1}",
                "{\"NO_ACTIVE_PRACTICE\": \"1\"}",
                "{\"NO_ACTIVE_PRACTICE\": 1.5}",
                "{\"NO_ACTIVE_PRACTICE\": 0}",
                "{\"NO_ACTIVE_PRACTICE\": 2147483648}",
                "[]"
            })
    void shouldRejectInvalidSkipReasonCountsInTheDatabase(String counts) {
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(scenario.item().getId()));

        assertThatThrownBy(() -> jdbc.sql("""
            UPDATE review_batch SET skip_reason_counts = CAST(:counts AS jsonb)
            WHERE id = :id AND workspace_id = :workspace
            """)
                        .param("counts", counts)
                        .param("id", batch.getId())
                        .param("workspace", batch.getWorkspaceId())
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(SQLException.class, violation -> {
                    assertThat(violation.getSQLState()).isEqualTo("23514");
                    assertThat(violation.getMessage()).contains("ck_review_batch_skip_reason_counts");
                });
        assertThat(batches.findById(batch.getId()).orElseThrow().getSkipReasonCounts())
                .isEmpty();
    }

    private ReviewBatch assertStoredSkips(ReviewBatch batch, long cursor, Map<ReviewBatchSkipReason, Integer> counts) {
        var stored = batches.findById(batch.getId()).orElseThrow();
        assertThat(stored.getCursorItemId()).isEqualTo(cursor);
        assertThat(stored.getSkipReasonCounts()).isEqualTo(counts);
        assertThat(stored.getSubmittedCount()).isZero();
        assertThat(stored.getFailedCount()).isZero();
        assertThat(reviews.findByWorkspaceIdAndBatchIdOrderByCreatedAtAsc(batch.getWorkspaceId(), batch.getId()))
                .isEmpty();
        return stored;
    }

    private ReviewBatch running(ReviewBatchOrigin origin, List<Long> itemIds) {
        var now = Instant.now();
        long workspaceId = scenario.workspace().getId();
        var batch = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .kind("scm.pull_request")
                .origin(origin)
                .fromAt(now.minusSeconds(60))
                .toAt(now)
                .status(ReviewBatchStatus.RUNNING)
                .startedAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build());
        targets.saveAllAndFlush(itemIds.stream()
                .map(itemId -> new ReviewBatchTarget(batch.getId(), itemId, workspaceId))
                .toList());
        when(models.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        return batch;
    }

    private ReviewBatchDriver driver(ReviewBatchSubmitter batchSubmitter, ReviewBatchProperties limits) {
        return new ReviewBatchDriver(
                ownBatches(),
                scope,
                batchSubmitter,
                WorkspacePortFixtures.queries(workspaces),
                budget,
                models,
                limits,
                clock,
                reviews,
                spend,
                ScanScopesFixtures.repositories());
    }

    /** The batches of the scenario's workspace. The driver of the instance takes the oldest ones of every test. */
    private ReviewBatchRepository ownBatches() {
        long workspaceId = scenario.workspace().getId();
        var own = mock(ReviewBatchRepository.class, delegatesTo(batches));
        doAnswer(call -> firstOf(
                        workspaceId,
                        batches.findByStatusOrderByUpdatedAtAscIdAsc(call.getArgument(0), Pageable.unpaged()),
                        call.getArgument(1)))
                .when(own)
                .findByStatusOrderByUpdatedAtAscIdAsc(any(), any());
        doAnswer(call -> firstOf(
                        workspaceId,
                        batches.findByStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(
                                call.getArgument(0), call.getArgument(1), Pageable.unpaged()),
                        call.getArgument(2)))
                .when(own)
                .findByStatusAndPauseReasonNotOrderByUpdatedAtAscIdAsc(any(), any(), any());
        return own;
    }

    private static List<ReviewBatch> firstOf(long workspaceId, List<ReviewBatch> batches, Pageable page) {
        return batches.stream()
                .filter(batch -> batch.getWorkspaceId() == workspaceId)
                .limit(page.getPageSize())
                .toList();
    }

    private ReviewBatch paused(ReviewBatchPauseReason reason, ReviewBatchOrigin origin, Instant at) {
        return batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .kind("scm.pull_request")
                .origin(origin)
                .fromAt(at.minusSeconds(60))
                .toAt(at)
                .status(ReviewBatchStatus.PAUSED)
                .pauseReason(reason)
                .startedAt(at)
                .createdAt(at)
                .updatedAt(at)
                .build());
    }
}
