package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class ReviewMethodPersistenceIntegrationTest extends BaseIntegrationTest {
    private final long workspaceOfReview = Unique.id();
    private final long developer = Unique.id();
    private final long practice = Unique.id();
    private final long item = Unique.id();
    private final UUID review = UUID.randomUUID();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewJobAssignments assignments;

    @Autowired
    private ReviewAssignmentStore assignmentStore;

    @Autowired
    private ReviewWriteGuard guard;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private ReviewMethodVerifier methods;

    @Autowired
    private RunModelAdmission runModels;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ReviewSnapshotQuery snapshots;

    @Autowired
    private ReviewAssignmentQuery assignmentQuery;

    @Autowired
    private ScriptRunRepository scriptRuns;

    @Autowired
    private MeterRegistry meters;

    @Test
    void shouldLogAQueuedJobOnceItsTransactionCommits() {
        try (var logs = new LogCapture(ReviewJobService.class)) {
            var job = prepareReview().job();

            // Other tests log here too.
            assertThat(logs.events("agent.job.queued"))
                    .filteredOn(fields -> job.getReviewId().toString().equals(fields.get("review.id")))
                    .singleElement()
                    .satisfies(fields -> {
                        assertThat(fields).containsEntry("job.id", job.getId().toString());
                        assertThat(fields).containsEntry("job.outcome", "queued");
                    });
        }
    }

    @Test
    void shouldEnqueueTheUnchangedMethodAfterDatabaseJsonPersistence() {
        var prepared = prepareReview();
        var jobId = prepared.job().getId();
        var workspaceId = prepared.job().getWorkspaceId();
        var reviewId = prepared.job().getReviewId();
        var queue = prepared.queue();
        assertThat(jobs.findByIdAndWorkspaceId(jobId, workspaceId))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getReviewId)
                .containsExactly(ReviewJobStatus.QUEUED, reviewId);
        assertThat(jdbc.queryForObject(
                        "SELECT job_id FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND"
                                + " item_id=?",
                        UUID.class,
                        workspaceId,
                        reviewId,
                        practice,
                        item))
                .isEqualTo(jobId);
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET"
                        + " status='CANCELLED',completed_at=now(),cancellation_reason='CANCELLED_BY_REQUESTER' WHERE id=?"
                        + " AND workspace_id=?",
                jobId,
                workspaceId);
        jdbc.update("""
            WITH changed AS (
                SELECT workspace_id, review_id, practice_id,
                       jsonb_set(method,'{models,0,model,options,directModelTokensPerAttempt}','200001'::jsonb) AS method
                FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?
            )
            UPDATE review_practice rp
            SET method=jsonb_set(changed.method,'{modelDigest}',to_jsonb(review_model_digest(changed.method->'models')))
            FROM changed WHERE rp.workspace_id=changed.workspace_id AND rp.review_id=changed.review_id
                         AND rp.practice_id=changed.practice_id
            """, workspaceId, reviewId, practice);
        assertThatThrownBy(() -> transactions.execute(status -> {
                    var snapshot = snapshots.find(workspaceId, reviewId).orElseThrow();
                    return queue.enqueue(snapshot, item, List.of(new ReviewAssignmentId(reviewId, practice, item)));
                }))
                .isInstanceOf(ReviewJobStateConflictException.class);
        assertThat(jobs.findByIdAndWorkspaceId(jobId, workspaceId))
                .get()
                .extracting(ReviewJob::getStatus)
                .isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_job WHERE workspace_id=? AND review_id=?",
                        Long.class,
                        workspaceId,
                        reviewId))
                .isEqualTo(1L);
    }

    @Test
    void shouldRecordScriptRunAndUsageAfterAssignmentIsWithheld() {
        var prepared = prepareReview();
        var job = prepared.job();
        long workspaceId = job.getWorkspaceId();
        var id = job.getInput().assignments().getFirst();
        var pinned = assignments.load(job).getFirst();
        String practiceStatus =
                "SELECT status FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?";
        var before = jdbc.queryForObject(practiceStatus, String.class, workspaceId, job.getReviewId(), id.practiceId());
        assignmentStore.withhold(
                workspaceId, id, CandidateRefusal.QUOTE_UNVERIFIED, "The quote could not be verified.");

        assertThat(assignmentQuery.executable(workspaceId, job.getReviewId(), id.itemId()))
                .isEmpty();
        assertThatThrownBy(() -> assignmentStore.bind(workspaceId, job.getReviewId(), UUID.randomUUID(), List.of(id)))
                .isInstanceOf(IllegalStateException.class);
        byte[] report = """
            {"schemaVersion":3,"truncated":false,"practices":[
             {"practiceSlug":"native-practice","program":{"kind":"builtin","digest":null},"status":"withheld","stopReason":"refused",
              "calls":{"review":1},"coverageReached":{"reads":1,"truncatedReads":0,"failedReads":0},
              "startedAgoMs":60000,"durationMs":1}]}
            """.getBytes(StandardCharsets.UTF_8);
        var recorder = new PracticeScriptRunRecorder(
                new PiResultParser(mapper, meters), scriptRuns, meters, mapper, assignments);
        Instant receivedAt = Instant.parse("2026-12-24T10:05:00Z");
        job.setExecutionStartedAt(receivedAt.minusSeconds(300));
        transactions.executeWithoutResult(status -> {
            recorder.record(job, report, receivedAt, Instant.now());
        });
        assertThat(assignments.load(job)).containsExactly(pinned);
        assertThat(snapshots.find(workspaceId, job.getReviewId()).orElseThrow().practices())
                .containsExactly(pinned.practice());
        assertThat(scriptRuns.findByWorkspaceIdAndJobIdAndAttempt(workspaceId, job.getId(), job.getAttempt()))
                .singleElement()
                .satisfies(run -> {
                    assertThat(run.getId().getPracticeId()).isEqualTo(id.practiceId());
                    assertThat(run.getPracticeVersionId())
                            .isEqualTo(pinned.practice().practiceVersionId());
                    assertThat(run.getStatus()).isEqualTo(ScriptRunStatus.WITHHELD);
                    assertThat(run.getStartedAt()).isEqualTo(receivedAt.minusSeconds(60));
                });
        // The membership is withheld. Its practice stays as it was: closure decides it from its members.
        assertThat(jdbc.queryForObject(practiceStatus, String.class, workspaceId, job.getReviewId(), id.practiceId()))
                .isEqualTo(before);
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND"
                                + " item_id=?",
                        String.class,
                        workspaceId,
                        job.getReviewId(),
                        id.practiceId(),
                        id.itemId()))
                .isEqualTo("WITHHELD");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM result WHERE workspace_id=? AND review_id=?",
                        Long.class,
                        workspaceId,
                        job.getReviewId()))
                .isZero();
    }

    /** The rows of the shared script, with ids and addresses of this test alone in place of the fixed ones. */
    private String reviewOfThisTest() {
        Map<String, String> own = Map.of(
                "00000000-0000-0000-0000-000000978011", review.toString(),
                "native-results", Unique.slug("native-results"),
                "foreign-results", Unique.slug("foreign-results"),
                "978001", Long.toString(workspaceOfReview),
                "978002", Long.toString(Unique.id()),
                "978003", Long.toString(developer),
                "978004", Long.toString(practice),
                "978005", Long.toString(Unique.id()),
                "978006", Long.toString(item));
        try {
            String script = new ClassPathResource("db/practice-native/result-parent.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            return Pattern.compile(String.join("|", own.keySet()))
                    .matcher(script)
                    .replaceAll(fixed -> Objects.requireNonNull(own.get(fixed.group())));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private PreparedReview prepareReview() {
        new ResourceDatabasePopulator(new ByteArrayResource(reviewOfThisTest().getBytes(StandardCharsets.UTF_8)))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
        jdbc.update("""
            UPDATE review_item SET detail=jsonb_build_object('developerId',CAST(? AS bigint))
            WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?
            """, developer, workspaceOfReview, review, practice, item);
        var workspace = workspaces.findById(workspaceOfReview).orElseThrow();
        var slug = "method-" + UUID.randomUUID();
        var connection = connections.saveAndFlush(LlmCatalogTestFixtures.connection(slug));
        var model = models.saveAndFlush(LlmCatalogTestFixtures.model(connection, slug, slug));
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("No charge for the declared test model.");
        price.setEffectiveFrom(Instant.now());
        prices.saveAndFlush(price);
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setDataHandlingTier(DataHandlingTier.UNDECLARED);
        binding.setInstanceModel(model);
        binding.setEnabled(true);
        var savedBinding = bindings.saveAndFlush(binding);
        var frozen = transactions.execute(status -> methods.freeze(
                RunModelPortFixtures.route(Objects.requireNonNull(workspace.getId()), savedBinding, resolver)));
        var slots = List.of(
                new BoundModelSlot("review", ModelKind.CHAT, frozen),
                new BoundModelSlot("chat", ModelKind.CHAT, null),
                new BoundModelSlot("decision", ModelKind.DECISION, null),
                new BoundModelSlot("embedding", ModelKind.EMBEDDING, null),
                new BoundModelSlot("reranking", ModelKind.RERANKING, null));
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(CAST(? AS jsonb))", String.class, mapper.writeValueAsString(slots)));
        var method = new ReviewMethod(1, digest, slots);
        jdbc.update(
                "UPDATE review_practice SET method=CAST(? AS jsonb) WHERE workspace_id=? AND review_id=? AND"
                        + " practice_id=?",
                mapper.writeValueAsString(method),
                workspace.getId(),
                review,
                practice);
        var stored = mapper.readValue(
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT method::text FROM review_practice WHERE workspace_id=? AND review_id=? AND"
                                + " practice_id=?",
                        String.class,
                        workspace.getId(),
                        review,
                        practice)),
                ReviewMethod.class);
        assertThat(stored).isEqualTo(method);
        var policy = mock(ReviewMemberAiPolicy.class);
        when(policy.route(any()))
                .thenReturn(Optional.of(
                        RunModelPortFixtures.route(Objects.requireNonNull(workspace.getId()), savedBinding, resolver)));
        var queue =
                new ReviewJobService(jobs, guard, assignments, assignmentStore, policy, runModels, methods, agentRuns);
        UUID jobId = Objects.requireNonNull(transactions.execute(status -> {
            var snapshot = snapshots.find(workspace.getId(), review).orElseThrow();
            return queue.enqueue(snapshot, item, List.of(new ReviewAssignmentId(review, practice, item)));
        }));
        return new PreparedReview(
                jobs.findByIdAndWorkspaceId(jobId, workspace.getId()).orElseThrow(), queue);
    }

    private record PreparedReview(ReviewJob job, ReviewJobService queue) {}
}
