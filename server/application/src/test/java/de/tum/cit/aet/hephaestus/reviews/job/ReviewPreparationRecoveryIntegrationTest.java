package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxTestLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.answers.Answer;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswers;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedCopies;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.DefaultReviewExecutionHandler;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures.PracticeAnswer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewPreparationRecoveryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AttemptInputs inputs;

    @Autowired
    private PracticeVersionService versions;

    @TempDir
    Path root;

    @BeforeEach
    void cleanRows() {
        databaseTestUtils.cleanDatabase();
    }

    /** The server died after its capture published the copy, before the attempt recorded its provenance. */
    @Test
    void shouldKeepAPublishedCopyForTheFreshEpochWhenItsAttemptDied() throws Exception {
        var job = running("abandoned-inputs");
        var abandoned = RuntimeJobTestData.fence(jdbc, job);
        Path source = Files.writeString(root.resolve("INDEX.json"), "Original frozen snapshot");
        UUID copy = CapturedCopies.publish(
                context.getBean(EvidenceCaptures.class), inputs, job, Map.of("INDEX.json", source));

        var resumed = requeuedAndClaimedAgain(job, abandoned);

        assertThat(resumed.getEvidenceCopyId()).isEqualTo(copy);
        assertThat(context.getBean(JobEvidenceFiles.class).preparation(resumed))
                .as("the new attempt decides anew whether it goes on with the copy")
                .isEqualTo(JobEvidenceFiles.Preparation.NEW);
        assertThat(inputs.list(resumed))
                .singleElement()
                .satisfies(file -> assertThat(file.path()).isEqualTo("INDEX.json"));
        assertThat(inputs.content(resumed, "INDEX.json")).isEqualTo(Files.readAllBytes(source));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStageAnUnreadIssueAfterLosingTheAttemptThatCapturedIt(boolean journalFull) {
        var d = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                new PracticeReads(List.of(new PracticeReadSource(LinkedWorkItemContentSource.KIND, ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance());
        var scenario = context.getBean(ReviewIntegrationData.class).scenario(definition);
        String slug = scenario.practice().getSlug();
        var pending = context.getBean(ReviewAdmissionData.class)
                .pending(scenario, Instant.now(), scenario.account().getId());
        var job = jobs.findById(pending.jobId()).orElseThrow();
        job.setConfigSnapshot(snapshot().toJson(new JsonMapper()));
        jobs.saveAndFlush(job);
        var files = context.getBean(JobEvidenceFiles.class);
        var mapper = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, LinkedWorkItemContentSource.KIND.value(), null);
        String path = SandboxLayout.CONTEXT_PREFIX + "linked_work_items.json";
        var links = """
                {"workItems":[],"otherRepositories":[{"reference":"org/docs#7","closing":true}]}
                """.getBytes(StandardCharsets.UTF_8);
        EvidenceSnapshotFixtures.file(capture, source, path, ProvenanceDigest.sha256Hex(links))
                .put("bytes", links.length);
        var evidence = new PreparedEvidence(
                Map.of(path, links, SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(capture.path("manifest"))),
                null);
        var report = RuntimeJobTestData.readyReport("scm.pull_request", Instant.now(), slug);
        var captured = new CapturedInputs(
                null,
                Map.of(),
                Instant.now(),
                report,
                List.of(new UnreadIssue("org/docs#7", UnreadIssue.Reason.NO_ACCESS)));
        files.beginPersonCapture(job);
        files.prepare(job, evidence, report, new JobEvidenceFiles.Captured(captured, Set.of()), null)
                .close();

        // The server died before the provenance stamp. Only the kept copy has the decision.
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var kept = context.getBean(EvidenceReceipts.class).currentCopy(next).orElseThrow();
        context.getBean(ReviewAdmissionData.class).captured(next, Objects.requireNonNull(next.getEvidenceCopyId()));
        var copy = inputs.captured(next).orElseThrow();
        try (var reused = files.reuse(next, kept, Map.of(), copy.unreadIssues(), copy.readiness(), null)
                .orElseThrow()) {
            new AttemptProvenance(jobs, transactions, new JsonMapper(), mock(ReviewInputFiles.class))
                    .recordUnmeasured(next, RuntimeJobTestData.fence(jdbc, next), reused);
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    next.getId(), next.getWorkspaceId(), next.getAttempt(), next.getRunId());
            if (journalFull) {
                ReviewStepFixtures.fillJournal(next);
                assertThatThrownBy(() -> ReviewStepFixtures.beginWorkflow(context, next, slug))
                        .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                            assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                            assertThat(failure.getReason()).isEqualTo("LIMIT");
                        });
                var end = new Answer.End(null, null, null, FailureReason.NO_ACCESS);
                workflowAnswers.save(identity, slug, end, () -> {});
                workflowAnswers.save(identity, slug, end, () -> {});
                assertThat(jdbc.queryForObject("""
                    SELECT reason FROM review_item WHERE workspace_id=? AND job_id=?
                    AND failed_step_id IS NULL AND attempted_at IS NOT NULL
                    """, String.class, next.getWorkspaceId(), next.getId()))
                        .isEqualTo("LINKED_WORK_NOT_ACCESSIBLE");
                return;
            }
            saveAnswers(
                    identity,
                    ReviewAnswerFixtures.answers(
                            List.of(),
                            List.of(ReviewAnswerFixtures.failure(
                                    identity, slug, ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE))));
        }
    }

    /** The server died while it captured, so no row and no current copy exists. */
    @Test
    void shouldStartANewCopyOnAFreshEpochWhenTheCaptureWasNotPublished() throws Exception {
        var job = running("unpublished-inputs");
        var abandoned = RuntimeJobTestData.fence(jdbc, job);
        jdbc.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                VALUES(gen_random_uuid(),?,?,'CAPTURING',jsonb_build_object('attempt',0,'identities','[]'::jsonb,
                    'repositories','[]'::jsonb,'dependencies','COMPLETE'))
                """, job.getWorkspaceId(), job.getId());

        var resumed = requeuedAndClaimedAgain(job, abandoned);

        assertThat(resumed.getEvidenceCopyId()).isNull();
        assertThat(context.getBean(EvidenceReceipts.class).currentCopy(resumed)).isEmpty();
        assertThat(inputs.list(resumed)).isEmpty();
        Path source = Files.writeString(root.resolve("INDEX.json"), "Next epoch snapshot");
        UUID copy = CapturedCopies.publish(
                context.getBean(EvidenceCaptures.class), inputs, resumed, Map.of("INDEX.json", source));
        assertThat(jobs.findById(job.getId()).orElseThrow().getEvidenceCopyId()).isEqualTo(copy);
        assertThat(inputs.content(resumed, "INDEX.json")).isEqualTo(Files.readAllBytes(source));
    }

    /** Asks for the context of an attempt whose capture was interrupted, which requeues it, and claims it again. */
    private ReviewJob requeuedAndClaimedAgain(ReviewJob job, AgentRunFence abandoned) {
        var handler = mock(DefaultReviewExecutionHandler.class);
        var replacement = replacement(handler, mock(ResultAdmissionService.class));
        String subject = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concurrency_key FROM agent_run WHERE id=? AND workspace_id=?",
                String.class,
                job.getRunId(),
                job.getWorkspaceId()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), job.getWorkspaceId(), subject, AgentSandboxKind.REVIEW);
        assertThatThrownBy(() -> replacement.session(new SandboxRun(sandbox, abandoned, AgentRunKind.REVIEW, 0)))
                .isInstanceOf(StaleRunException.class);
        verify(handler, never()).prepareInputs(any());
        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, queued)).isEqualTo(1);
        // Another server may clean up while the job waits.
        inputs.removeEnded();

        // Advance only the backoff clock; the normal run claim still assigns the next epoch.
        jdbc.update(
                "UPDATE agent_run SET available_at=clock_timestamp()-interval '1 second' WHERE id=?", job.getRunId());
        var next = Objects.requireNonNull(transactions.execute(tx -> {
            var claimed = runs.claimSubject(job.getWorkspaceId(), subject, Set.of(AgentRunKind.REVIEW))
                    .orElseThrow();
            // This storage test omits model admission; keep the job in the state of that real run claim.
            jdbc.update(
                    "UPDATE review_job SET status='RUNNING',started_at=clock_timestamp() WHERE id=? AND workspace_id=?",
                    job.getId(),
                    job.getWorkspaceId());
            RuntimeJobTestData.claimed(jdbc, job);
            return claimed;
        }));
        assertThat(next.fence().epoch()).isEqualTo(abandoned.epoch() + 1);
        return jobs.findById(job.getId()).orElseThrow();
    }

    /** The claim found the practice inapplicable and asked no pool. Then a new copy of the work made it apply. */
    @Test
    void shouldQueueAnAttemptWithoutAReservedSessionAgainForFreeWhenItsPracticeOpens() {
        var job = running("opened-after-claim");
        var assignments = context.getBean(ReviewJobAssignments.class);
        var models = context.getBean(RunModelAdmission.class);
        job.setConfigSnapshot(models.withSessionLimit(job.getConfigSnapshot(), 0));
        jdbc.update(
                "UPDATE review_item SET job_id=? WHERE workspace_id=? AND review_id=?",
                job.getId(),
                job.getWorkspaceId(),
                job.getReviewId());
        job.setCapture(applicability(true));
        job = jobs.saveAndFlush(job);
        assertThat(assignments.nothingOpen(job, assignments.load(job))).isTrue();
        job.setCapture(applicability(false));
        job = jobs.saveAndFlush(job);
        var handler = mock(DefaultReviewExecutionHandler.class);
        when(handler.endedEveryPractice(any())).thenAnswer(call -> {
            ReviewJob current = call.getArgument(0);
            return assignments.nothingOpen(current, assignments.load(current));
        });
        var replacement = replacement(handler, mock(ResultAdmissionService.class));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(),
                job.getWorkspaceId(),
                ReviewRunKind.subject(job.getReviewId()),
                AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, RuntimeJobTestData.fence(jdbc, job), AgentRunKind.REVIEW, 0);

        assertThatThrownBy(() -> replacement.session(run)).isInstanceOf(StaleRunException.class);

        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(queued.getExecutionStartedAt())
                .as("the proxy serves no call before the execution starts")
                .isNull();
        assertThat(RuntimeJobTestData.runState(jdbc, queued)).isEqualTo("QUEUED");
        assertThat(RuntimeJobTestData.spent(jdbc, queued)).isZero();
        verify(handler, never()).prepareInputs(any());
    }

    private static JsonNode applicability(boolean absent) {
        return new JsonMapper()
                .readTree("{\"readiness\":{\"applicability\":{\"practice\":{\"absent\":" + absent + "}}}}");
    }

    @Test
    void shouldKeepProgressAndTheOriginalDeadlineWhenAColdReplicaReceivesTheHandOff() {
        var job = running("progressed-result");
        Instant started = Instant.now().minusSeconds(20);
        job.setExecutionStartedAt(started);
        job.setCapture(new JsonMapper()
                .createObjectNode()
                .put("attempt", job.getAttempt())
                .put("runId", job.getRunId().toString())
                .put("answerAttempt", job.getAttempt())
                .put("image", "agent:test"));
        jobs.saveAndFlush(job);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var admission = mock(ResultAdmissionService.class);
        var replacement = replacement(mock(DefaultReviewExecutionHandler.class), admission);
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(),
                job.getWorkspaceId(),
                ReviewRunKind.subject(job.getReviewId()),
                AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        // Every request of a review sandbox authenticates through this read; none of its statements selects the
        // capture.
        var attempt = statements.measure(() -> replacement.attempt(run));
        assertThat(attempt.sql()).isNotEmpty().noneMatch(sql -> sql.matches("(?s).*\\bcapture\\b.*"));
        assertThat(attempt.value().orElseThrow().workDeadline())
                .isEqualTo(ReviewAttemptPreparation.workDeadline(
                        Objects.requireNonNull(job.getExecutionStartedAt()),
                        context.getBean(RunModelAdmission.class).read(snapshot().toJson(new JsonMapper()))));

        transactions.executeWithoutResult(status -> replacement.end(run, SandboxRunKind.Outcome.HANDED_ON));

        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, queued))
                .as("the saved answer still proves progress")
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"intact", "missing", "changed", "missingAtUpgrade", "missingAtUpgradeWithoutRetries"})
    void shouldResumeAConvertedAttemptOnlyWithItsRecordedIndex(String state) throws Exception {
        var job = running("converted-capture");
        if (state.equals("missingAtUpgradeWithoutRetries"))
            for (int i = 0; i < runs.capacity().reviewRetries(); i++) RuntimeJobTestData.retry(jdbc, job);
        var mapper = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        EvidenceSnapshotFixtures.availableSource(capture, "scm.repository.tree", null)
                .withObject("state")
                .put("content", "EMPTY");
        capture.put("attempt", job.getAttempt()).put("runId", job.getRunId().toString());
        var bytes = mapper.writeValueAsBytes(capture.path("manifest"));
        var index = Files.write(root.resolve("INDEX.json"), bytes);
        var copy = CapturedCopies.publish(
                context.getBean(EvidenceCaptures.class), inputs, job, Map.of("INDEX.json", index));
        jdbc.update(
                "UPDATE review_job SET capture=CAST(? AS jsonb) WHERE workspace_id=? AND id=?",
                capture.toString(),
                job.getWorkspaceId(),
                job.getId());
        if (state.startsWith("missingAtUpgrade"))
            jdbc.update(
                    "DELETE FROM review_attempt_input WHERE workspace_id=? AND job_id=? AND copy_id=? AND path='INDEX.json'",
                    job.getWorkspaceId(),
                    job.getId(),
                    copy);
        jdbc.execute(PracticeMigrationFixture.statement("-fix-review-capture-row.xml", 1));
        var converted = jobs.findById(job.getId()).orElseThrow();
        var summary = Objects.requireNonNull(converted.getCapture());
        if (state.startsWith("missingAtUpgrade")) {
            assertThat(summary).isEqualTo(capture);
            assertThat(context.getBean(JobEvidenceFiles.class).preparation(converted))
                    .isEqualTo(JobEvidenceFiles.Preparation.UNAVAILABLE);
            if (state.equals("missingAtUpgrade")) {
                var next = requeuedAndClaimedAgain(converted, RuntimeJobTestData.fence(jdbc, converted));
                assertThat(inputs.list(next)).isEmpty();
                assertThat(context.getBean(JobEvidenceFiles.class).preparation(next))
                        .isEqualTo(JobEvidenceFiles.Preparation.NEW);
                var fresh = CapturedCopies.publish(
                        context.getBean(EvidenceCaptures.class),
                        inputs,
                        next,
                        Map.of("INDEX.json", Files.writeString(index, "New capture")));
                assertThat(fresh).isNotEqualTo(copy);
                assertThat(inputs.content(next, "INDEX.json")).isEqualTo(Files.readAllBytes(index));
                return;
            }
            var handler = mock(DefaultReviewExecutionHandler.class);
            var replica = replacement(handler, mock(ResultAdmissionService.class));
            var sandbox = new AgentSandboxes.LiveSandbox(
                    UUID.randomUUID(),
                    job.getWorkspaceId(),
                    ReviewRunKind.subject(job.getReviewId()),
                    AgentSandboxKind.REVIEW);
            var run = new SandboxRun(sandbox, RuntimeJobTestData.fence(jdbc, converted), AgentRunKind.REVIEW, 0);
            assertThatThrownBy(() -> replica.session(run)).isInstanceOf(StaleRunException.class);
            verify(handler, never()).prepareInputs(any());
            var ended = jobs.findById(job.getId()).orElseThrow();
            assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
            assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
            assertThat(Objects.requireNonNull(ended.getCapture())
                            .at("/preparationFailure/captureCode")
                            .asString())
                    .isEqualTo("CHECKOUT_UNVERIFIED");
            return;
        }
        assertThat(summary.has("manifest")).isFalse();
        assertThat(summary.at("/sourceSummary/capturedAt").asString()).isEqualTo(EvidenceSnapshotFixtures.CAPTURED_AT);
        var folders = context.getBean(JobEvidenceFiles.class);
        assertThat(folders.preparation(converted)).isEqualTo(JobEvidenceFiles.Preparation.PUBLISHED);
        if (state.equals("intact")) {
            try (var restored = folders.resume(converted, () -> {})) {
                assertThat(Files.readAllBytes(
                                Objects.requireNonNull(restored.filesOnDisk().get("INDEX.json"))))
                        .isEqualTo(bytes);
            }
        } else {
            jdbc.update(
                    state.equals("missing")
                            ? "DELETE FROM review_attempt_input WHERE workspace_id=? AND job_id=? AND copy_id=? AND path='INDEX.json'"
                            : "UPDATE review_attempt_input SET content='changed' WHERE workspace_id=? AND job_id=? AND copy_id=? AND path='INDEX.json'",
                    job.getWorkspaceId(),
                    job.getId(),
                    copy);
            assertThatThrownBy(() -> folders.resume(converted, () -> {}))
                    .isInstanceOf(CheckoutUnverifiedException.class);
        }
    }

    @Test
    void shouldRefuseRestorationIfErasureRevokesTheReceiptAfterCheckpointClassification() throws Exception {
        var job = running("erased-before-restore");
        Path source = Files.writeString(root.resolve("INDEX.json"), "Frozen snapshot");
        UUID copy = CapturedCopies.publish(
                context.getBean(EvidenceCaptures.class), inputs, job, Map.of("INDEX.json", source));
        job.setCapture(new JsonMapper()
                .createObjectNode()
                .put("attempt", job.getAttempt())
                .put("runId", job.getRunId().toString()));
        jobs.saveAndFlush(job);
        var files = context.getBean(JobEvidenceFiles.class);
        assertThat(files.preparation(job)).isEqualTo(JobEvidenceFiles.Preparation.PUBLISHED);
        jdbc.update(
                "UPDATE person_evidence_copy SET state='ERASED',payload='{}'::jsonb WHERE id=? AND workspace_id=?",
                copy,
                job.getWorkspaceId());
        assertThatThrownBy(() -> files.resume(job, () -> {}))
                .isInstanceOf(EvidenceReceipts.CopyUnavailableException.class);
    }

    private ReviewJob running(String slug) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(slug));
        var kind = new ItemKind("scm.pull_request");
        var definition = DefinitionTestFixtures.withAbout(
                DefinitionTestFixtures.definition(kind, "Practice", "Check.", null), null);
        var practice = versions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), "practice", kind, definition, null, 0, null));
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setStartedAt(Instant.now());
        job.setConfigSnapshot(context.getBean(RunModelAdmission.class)
                .withSessionLimit(snapshot().toJson(new JsonMapper()), 1));
        job.prePersist();
        return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job, List.of(practice)));
    }

    private ReviewAttemptPreparation preparation(
            DefaultReviewExecutionHandler handler,
            ResultAdmissionService admission,
            PracticePiAdapter agent,
            ReviewJobTelemetry telemetry) {
        var mapper = new JsonMapper();
        var files = context.getBean(JobEvidenceFiles.class);
        return new ReviewAttemptPreparation(
                jobs,
                handler,
                admission,
                agent,
                mock(AttemptTokenIssuer.class),
                SandboxTestLimits.REVIEW,
                new AttemptProvenance(jobs, transactions, mapper, mock(ReviewInputFiles.class)),
                telemetry,
                files,
                context.getBean(AgentRunAuthority.class),
                context.getBean(RunModelAdmission.class),
                mock(ReviewInputFiles.class));
    }

    private ReviewSandboxRuns replacement(DefaultReviewExecutionHandler handler, ResultAdmissionService admission) {
        var mapper = new JsonMapper();
        var files = context.getBean(JobEvidenceFiles.class);
        var agent = mock(PracticePiAdapter.class);
        var telemetry = new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP);
        var preparation = preparation(handler, admission, agent, telemetry);
        var reviewRuns = context.getBean(ReviewRunKind.class);
        var terminal = new ReviewJobTerminal(jobs, runs, context);
        var meters = new SimpleMeterRegistry();
        var results = new ReviewAttemptResults(
                jobs,
                admission,
                preparation,
                terminal,
                reviewRuns,
                context.getBean(ReviewEnd.class),
                context.getBean(ProviderOutages.class),
                transactions,
                mapper,
                meters,
                telemetry,
                mock(ReviewFeedbackHandoff.class));
        var attemptCustody = new ReviewAttemptCustody(runs);
        var gatewaySessions = new SandboxGatewaySessions();
        return new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                attemptCustody,
                jobs,
                results,
                reviewRuns,
                runs,
                context.getBean(AttemptCopyReceipts.class),
                new ReviewAttemptMeasurements(
                        preparation,
                        attemptCustody,
                        jobs,
                        mock(SandboxWorkspaceManager.class),
                        files,
                        gatewaySessions,
                        transactions,
                        context.getBean(RunModelAdmission.class),
                        results,
                        reviewRuns,
                        runs,
                        context.getBean(ClusterLock.class)),
                context.getBean(AgentRunAuthority.class),
                context.getBean(RunModelAdmission.class),
                mock(ReviewSandboxBinding.class));
    }

    private static ConfigSnapshot snapshot() {
        return new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        "https://model.invalid/v1",
                        "model",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false),
                null,
                null,
                600);
    }

    @Autowired
    private ReviewAnswers workflowAnswers;

    private void saveAnswers(ResultAdmissionService.AdmissionIdentity identity, List<PracticeAnswer> answers) {
        ReviewAnswerFixtures.save(workflowAnswers, identity, answers);
    }
}
