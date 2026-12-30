package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

// Real transactions must roll back the state change when ledger append fails and satisfy MANDATORY propagation.
@DisplayName("Lost review attempts over PostgreSQL Integration")
class ReviewJobPersistenceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ReviewJobLifecycleService lifecycleService;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private LlmConnectionRepository connectionRepository;

    @Autowired
    private LlmModelRepository modelRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private Workspace workspace;
    private LlmModel instanceModel;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspace = workspaceRepository.save(TestEntities.activeWorkspace("stale-reap-ws"));
        LlmConnection connection = connectionRepository.save(LlmCatalogTestFixtures.connection("stale-reap"));
        instanceModel =
                modelRepository.save(LlmCatalogTestFixtures.model(connection, "stale-reap-model", "test-model"));
    }

    @Test
    void captureWritesRequireTheWorkspaceWorkerAndCurrentRunningAttempt() {
        UUID id = staleRunningJob(readableSnapshot());
        var job = jobRepository.findById(id).orElseThrow();
        var stamp = objectMapper.createObjectNode().put("inputsDigest", "a".repeat(64));
        var other = workspaceRepository.save(TestEntities.activeWorkspace("other-capture-ws"));
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(jobRepository.updateCapture(id, other.getId(), job.getRunId(), job.getAttempt(), stamp))
                    .isZero();
            assertThat(jobRepository.updateCapture(id, workspace.getId(), UUID.randomUUID(), job.getAttempt(), stamp))
                    .isZero();
            assertThat(jobRepository.updateCapture(id, workspace.getId(), job.getRunId(), job.getAttempt() + 1, stamp))
                    .isZero();
            assertThat(jobRepository.updateCapture(id, workspace.getId(), job.getRunId(), job.getAttempt(), stamp))
                    .isEqualTo(1);
        });
        assertThat(jobRepository.findById(id).orElseThrow().getCapture()).isEqualTo(stamp);
    }

    @Test
    @DisplayName("the call fields of a run's job read without its capture, in its workspace only")
    void shouldReadTheCallFieldsOfARunsJobInItsWorkspaceOnly() {
        UUID id = staleRunningJob(readableSnapshot());
        var job = jobRepository.findById(id).orElseThrow();
        var capture = objectMapper.createObjectNode();
        capture.putObject("program").putObject("files").put("review.json", "A".repeat(8 * 1024 * 1024));
        transactionTemplate.executeWithoutResult(status -> assertThat(
                        jobRepository.updateCapture(id, workspace.getId(), job.getRunId(), job.getAttempt(), capture))
                .isEqualTo(1));
        var other = workspaceRepository.save(TestEntities.activeWorkspace("other-attempt-ws"));
        var attempt = jobRepository.findCallByRun(job.getRunId(), workspace.getId());

        assertThat(attempt).hasValueSatisfying(read -> {
            assertThat(read.id()).isEqualTo(id);
            assertThat(read.attempt()).isEqualTo(job.getAttempt());
            assertThat(read.configSnapshot()).isEqualTo(job.getConfigSnapshot());
        });
        assertThat(jobRepository.findCallByRun(job.getRunId(), other.getId())).isEmpty();
    }

    @Test
    @DisplayName("cancelling a running job settles every call its run left open")
    void shouldSettleTheOpenCallsWhenARunningJobIsCancelled() {
        UUID jobId = staleRunningJob(readableSnapshot());
        UUID open = openCall(jobId, epochOf(jobId));

        lifecycleService.cancel(workspace.getId(), jobId);

        assertThat(callState(open)).isEqualTo("SETTLED:UNVERIFIABLE:UNPRICED");
        assertThat(jobRepository.findById(jobId))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.CANCELLED_BY_REQUESTER);
    }

    private int epochOf(UUID jobId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.lease_epoch FROM agent_run r JOIN review_job j ON j.run_id = r.id WHERE j.id = ?",
                Integer.class,
                jobId));
    }

    /** A model call of the job that is still at its provider, under claim {@code epoch} of the job's run. */
    private UUID openCall(UUID jobId, int epoch) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type, source_type,
                    source_id, source_attempt, review_id, model_kind, pricing_state, funding_source, cost_usd,
                    started_at, occurred_at)
                SELECT ?, j.workspace_id, j.run_id, ?, 'OPEN', 'PRACTICE_REVIEW', 'REVIEW_JOB', j.id, ? - 1,
                    j.review_id, 'CHAT', 'NO_CHARGE', 'INSTANCE', 0, now(), now()
                FROM review_job j WHERE j.id = ?
                """, id, epoch, epoch, jobId);
        return id;
    }

    private String callState(UUID call) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT call_state || ':' || measurement_verification || ':' || pricing_state FROM llm_usage_event"
                        + " WHERE id = ?",
                String.class,
                call));
    }

    @Test
    void shouldCancelAQueuedJob() {
        UUID queuedId = staleRunningJob(snapshot().toJson(objectMapper));
        transactionTemplate.executeWithoutResult(transaction -> {
            var queued = jobRepository.findById(queuedId).orElseThrow();
            ReviewJobFixtures.withStatus(queued, ReviewJobStatus.QUEUED);
            queued.setStartedAt(null);
            queued.setExecutionStartedAt(null);
            jobRepository.saveAndFlush(queued);
            RuntimeJobTestData.persistRun(jdbc, queued);
        });
        lifecycleService.cancel(workspace.getId(), queuedId);
        assertThat(jobRepository.findById(queuedId))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.CANCELLED_BY_REQUESTER);
    }

    @Test
    void shouldKeepACompletedJobWhenCancellationLosesTheTransition() {
        UUID completedId = staleRunningJob(snapshot().toJson(objectMapper));
        transactionTemplate.executeWithoutResult(transaction -> {
            var completed = jobRepository.findById(completedId).orElseThrow();
            ReviewJobFixtures.withStatus(completed, ReviewJobStatus.COMPLETED);
            completed.setCompletedAt(Instant.now());
            jobRepository.saveAndFlush(completed);
            RuntimeJobTestData.persistRun(jdbc, completed);
        });
        Integer updated = transactionTemplate.execute(transaction -> jobRepository.transitionToCancelled(
                completedId,
                Instant.now(),
                null,
                ReviewJobCancellationReason.CANCELLED_BY_REQUESTER,
                Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING)));
        assertThat(updated).isZero();
        assertThat(jobRepository.findById(completedId))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.COMPLETED, null);
    }

    @Test
    void shouldCompleteThePublicationWhenTheJobFinishedAfterDiscovery() throws Exception {
        UUID jobId = staleRunningJob(readableSnapshot());
        var discovered = jobRepository.findById(jobId).orElseThrow();
        publishDuringJobChange(discovered, () -> {
            var completed = jobRepository.findById(jobId).orElseThrow();
            ReviewJobFixtures.withStatus(completed, ReviewJobStatus.COMPLETED);
            completed.setCompletedAt(Instant.now());
            jobRepository.saveAndFlush(completed);
            RuntimeJobTestData.persistRun(jdbc, completed);
        });

        assertThat(jobRepository.findByIdAndWorkspaceId(jobId, workspace.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.COMPLETED, null);
    }

    @Test
    void shouldCompleteThePublicationWhenTheJobDisappearedAfterDiscovery() throws Exception {
        UUID jobId = staleRunningJob(readableSnapshot());
        var discovered = jobRepository.findById(jobId).orElseThrow();
        publishDuringJobChange(discovered, () -> {
            jobRepository.deleteById(jobId);
            jobRepository.flush();
        });

        assertThat(jobRepository.findByIdAndWorkspaceId(jobId, workspace.getId()))
                .isEmpty();
    }

    @Test
    void shouldCompleteThePublicationAndKeepTheReasonWhenTheJobIsStillActive() {
        UUID jobId = staleRunningJob(readableSnapshot());
        var job = jobRepository.findById(jobId).orElseThrow();
        UUID open = openCall(jobId, epochOf(jobId));

        publishCancellation(job);

        assertThat(jobRepository.findByIdAndWorkspaceId(jobId, workspace.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.REPLACED);
        assertThat(callState(open)).isEqualTo("SETTLED:UNVERIFIABLE:UNPRICED");
    }

    private void publishDuringJobChange(ReviewJob job, Runnable change) throws Exception {
        // Discovery sees the running job. Cancellation waits for the concurrent change to commit.
        var changing = HeldTransaction.holdIn(transactionTemplate, jdbc, change);
        var cancellation = CompletableFuture.runAsync(() -> publishCancellation(job));
        changing.commitAfter(cancellation, () -> assertThat(cancellation).isNotDone());
        cancellation.get(20, TimeUnit.SECONDS);
    }

    private void publishCancellation(ReviewJob job) {
        var publication = transactionTemplate.execute(transaction -> {
            events.publishEvent(
                    new ReviewCancellationRequested(job.getReviewId(), workspace.getId(), ReviewStopReason.REPLACED));
            return jdbc.queryForObject(
                    """
                    SELECT id FROM event_publication
                    WHERE event_type = ? AND serialized_event::jsonb->>'reviewId' = ?
                    """,
                    UUID.class,
                    ReviewCancellationRequested.class.getName(),
                    job.getReviewId().toString());
        });
        assertThat(publication).isNotNull();
        // The registry deletes the exact publication on successful completion.
        assertThat(jdbc.queryForList("SELECT id FROM event_publication WHERE id = ?", UUID.class, publication))
                .isEmpty();
    }

    private JsonNode readableSnapshot() {
        return snapshot().toJson(objectMapper);
    }

    private ConfigSnapshot snapshot() {
        return new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://api.openai.com/v1",
                                "test-model",
                                UsageFundingSource.INSTANCE,
                                instanceModel.getConnection().getId(),
                                instanceModel.getId(),
                                workspace.getId(),
                                null,
                                null,
                                null,
                                false),
                        null,
                        null,
                        600)
                .withPriceSnapshot(new LlmPriceSnapshot(
                        UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, null, null, null, null, null, null));
    }

    private UUID staleRunningJob(JsonNode configSnapshot) {
        return staleRunningJob(configSnapshot, 0);
    }

    /** A running job whose run has spent {@code spent} retries, on its attempt of that number. */
    private UUID staleRunningJob(JsonNode configSnapshot, int spent) {
        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());
        RuntimeJobTestData.attempt(job, spent);

        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setConfigSnapshot(configSnapshot);
        job.setStartedAt(Instant.now().minus(Duration.ofMinutes(30)));
        // Non-null executionStartedAt is what makes this attempt billable: it got past preparation and
        // actually ran, so its spend has to be accounted for.
        job.setExecutionStartedAt(Instant.now().minus(Duration.ofMinutes(29)));
        return jobRepository
                .saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job, spent))
                .getId();
    }
}
