package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseRetention;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

class ReviewBatchDriverIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitoredWork;

    @Autowired
    LearningEntryService learning;

    @Autowired
    PublishedCriteria published;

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
    Workspaces directory;

    @Autowired
    ReviewBudget budget;

    @Autowired
    ReviewBatchProperties properties;

    @Autowired
    Clock clock;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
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
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        // The driver and the submitter ask separately for a ready model, and only the driver's answer is a mock.
        AdmittedReviewJobFixtures.snapshot(
                scenario.workspace(), llmConnections, llmModels, modelAssignments, llmModelResolver, mapper);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"REVIEW_MODEL_UNBOUND,BACKFILL", "WORKSPACE_UNAVAILABLE,SCHEDULE"})
    void shouldRevisitAPrerequisitePauseWithoutBeingStarvedByAdministrativePauses(
            ReviewBatchPauseReason reason, ReviewBatchOrigin origin) {
        var now = Instant.now();
        var adminPauses = new ArrayList<ReviewBatch>();
        for (int i = 0; i < 5; i++) {
            adminPauses.add(
                    paused(ReviewBatchPauseReason.PAUSED_BY_ADMIN, ReviewBatchOrigin.BACKFILL, now.minusSeconds(60)));
        }
        var batch = paused(reason, origin, now);
        long workspaceId = scenario.workspace().getId();
        long itemId = scenario.item().getId();
        inItsWorkspace(() -> targets.saveAndFlush(new ReviewBatchTarget(batch.getId(), itemId, workspaceId)));
        when(models.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        when(submitter.offer(any(), eq(itemId))).thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Submitted());

        TwoOrganizations.visitedBy(driver(submitter, properties), fixtureSql.first())
                .tick();

        var continued = stored(batch);
        assertThat(continued.getStatus()).isEqualTo(ReviewBatchStatus.RUNNING);
        assertThat(continued.getPauseReason()).isNull();
        assertThat(continued.getSubmittedCount()).isOne();
        assertThat(continued.getCursorItemId()).isEqualTo(itemId);
        for (var paused : adminPauses) {
            var stored = stored(paused);
            assertThat(stored.getStatus()).isEqualTo(ReviewBatchStatus.PAUSED);
            assertThat(stored.getPauseReason()).isEqualTo(ReviewBatchPauseReason.PAUSED_BY_ADMIN);
        }
    }

    @Test
    void shouldRecordNoActivePracticeWhenTheOnlyPracticeWasArchived() {
        var work = monitoredWork.of(scenario);
        long itemId = work.item().getId();
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(itemId));
        var ctx = WorkspaceContext.fromWorkspace(scenario.workspace(), null, null);
        published.use(
                ctx.id(),
                PublishedCriteria.InUse.builder()
                        .workflow("one-question")
                        .item("pull_request")
                        .basis(scenario.practice().key())
                        .build());
        learning.setState(ctx, scenario.practice().key(), LearningState.ARCHIVED);

        driver(reviewSubmitter, properties).advance(batch);

        var stored = assertStoredSkips(batch, itemId, Map.of(ReviewBatchSkipReason.NO_ACTIVE_PRACTICE, 1));
        assertThat(stored.getSkippedCount()).isOne();
    }

    @Test
    void shouldRecordScopeRefusalWhenTheFrozenTargetFallsOutsideTheScope() {
        var work = monitoredWork.of(scenario);
        long itemId = work.item().getId();
        var batch = running(ReviewBatchOrigin.SCHEDULE, List.of(itemId));
        data.turnOnAWorkflow(batch.getWorkspaceId());
        ReviewSettingsFixtures.select(batch.getWorkspaceId(), ReviewScopeMode.ALL, ReviewScopeMode.SELECTED);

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
        when(submitter.offer(any(), eq(first)))
                .thenReturn(new ReviewBatchSubmitter.SubmissionOutcome.Skipped(missingPractice));
        when(submitter.offer(any(), eq(second)))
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
        verify(submitter).offer(any(), eq(first));
        verify(submitter).offer(any(), eq(second));
    }

    @Test
    void shouldStoreEveryBatchSkipReason() {
        var batch = running(ReviewBatchOrigin.BACKFILL, List.of(scenario.item().getId()));
        for (var reason : ReviewBatchSkipReason.values()) {
            batch.recordSkip(reason);
        }
        fixtureSql.asWorkspaceCaller(batches).saveAndFlush(batch);

        assertThat(stored(batch).getSkipReasonCounts().keySet())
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
        assertThat(stored(batch).getSkipReasonCounts()).isEmpty();
    }

    private ReviewBatch assertStoredSkips(ReviewBatch batch, long cursor, Map<ReviewBatchSkipReason, Integer> counts) {
        var stored = stored(batch);
        assertThat(stored.getCursorItemId()).isEqualTo(cursor);
        assertThat(stored.getSkipReasonCounts()).isEqualTo(counts);
        assertThat(stored.getSubmittedCount()).isZero();
        assertThat(stored.getFailedCount()).isZero();
        assertThat(fixtureSql
                        .asWorkspaceCaller(reviews)
                        .findByWorkspaceIdAndBatchIdOrderByCreatedAtAsc(batch.getWorkspaceId(), batch.getId()))
                .isEmpty();
        return stored;
    }

    private ReviewBatch running(ReviewBatchOrigin origin, List<Long> itemIds) {
        var now = Instant.now();
        long workspaceId = scenario.workspace().getId();
        var batch = WorkFixtures.inWorkspace(
                workspaceId,
                () -> batches.saveAndFlush(ReviewBatch.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspaceId)
                        .kind("github.pull_request")
                        .origin(origin)
                        .fromAt(now.minusSeconds(60))
                        .toAt(now)
                        .status(ReviewBatchStatus.RUNNING)
                        .startedAt(now)
                        .createdAt(now)
                        .updatedAt(now)
                        .build()));
        WorkFixtures.inWorkspace(
                workspaceId,
                () -> targets.saveAllAndFlush(itemIds.stream()
                        .map(itemId -> new ReviewBatchTarget(batch.getId(), itemId, workspaceId))
                        .toList()));
        when(models.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);
        return batch;
    }

    private ReviewBatchDriver driver(ReviewBatchSubmitter batchSubmitter, ReviewBatchProperties limits) {
        return new ReviewBatchDriver(
                batches,
                scope,
                batchSubmitter,
                WorkspacePortFixtures.queries(workspaces),
                budget,
                models,
                limits,
                clock,
                mock(CaseRetention.class),
                directory);
    }

    /** The setup of a test whose entry point starts without an organization. */
    private <T> T inItsWorkspace(Supplier<T> step) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> WorkFixtures.inWorkspace(scenario.workspace().getId(), step));
    }

    private ReviewBatch stored(ReviewBatch batch) {
        return inItsWorkspace(() -> batches.findById(batch.getId()).orElseThrow());
    }

    private ReviewBatch paused(ReviewBatchPauseReason reason, ReviewBatchOrigin origin, Instant at) {
        return inItsWorkspace(() -> batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .kind("github.pull_request")
                .origin(origin)
                .fromAt(at.minusSeconds(60))
                .toAt(at)
                .status(ReviewBatchStatus.PAUSED)
                .pauseReason(reason)
                .startedAt(at)
                .createdAt(at)
                .updatedAt(at)
                .build()));
    }
}
