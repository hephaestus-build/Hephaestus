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
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxTestLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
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
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures.PracticeAnswer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewPreparationRecoveryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RunModelUsage modelUsage;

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

    @Test
    void shouldStageAnUnreadIssueAfterLosingTheAttemptThatCapturedIt() {
        var d = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                new PracticeReads(
                        "3.2.0", List.of(new PracticeReadSource(LinkedWorkItemContentSource.KIND, ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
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
        var copy = inputs.captured(next).orElseThrow();
        try (var reused = files.reuse(next, kept, Map.of(), copy.unreadIssues(), copy.readiness(), null)
                .orElseThrow()) {
            var admission = context.getBean(ResultAdmissionService.class);
            var preparation = preparation(
                    mock(DefaultReviewExecutionHandler.class),
                    admission,
                    mock(PracticePiAdapter.class),
                    new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP));
            preparation.persistPreparedEvidence(
                    next.getId(),
                    RuntimeJobTestData.fence(jdbc, next),
                    next.getWorkspaceId(),
                    next.getAttempt(),
                    reused);
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    next.getId(), next.getWorkspaceId(), next.getAttempt(), next.getRunId());
            saveAnswers(
                    identity,
                    ReviewAnswerFixtures.answers(
                            List.of(),
                            List.of(ReviewAnswerFixtures.failure(slug, ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE))));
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
        var replacement = replacement(handler, mock(ResultAdmissionService.class), new AgentResult(false, Map.of()));
        String subject = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concurrency_key FROM agent_run WHERE id=? AND workspace_id=?",
                String.class,
                job.getRunId(),
                job.getWorkspaceId()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(), job.getWorkspaceId(), subject, AgentSandboxKind.REVIEW);
        assertThatThrownBy(() -> replacement.context(new SandboxRun(sandbox, abandoned, AgentRunKind.REVIEW, 0)))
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
        var replacement = replacement(handler, mock(ResultAdmissionService.class), new AgentResult(false, Map.of()));
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(),
                job.getWorkspaceId(),
                ReviewRunKind.subject(job.getReviewId()),
                AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, RuntimeJobTestData.fence(jdbc, job), AgentRunKind.REVIEW, 0);

        assertThatThrownBy(() -> replacement.context(run)).isInstanceOf(StaleRunException.class);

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
    void shouldKeepProgressAndTheOriginalDeadlineWhenAColdReplicaReceivesTheResult() {
        var job = running("progressed-result");
        Instant started = Instant.now().minusSeconds(20);
        job.setExecutionStartedAt(started);
        job.setCapture(new JsonMapper()
                .createObjectNode()
                .put("attempt", job.getAttempt())
                .put("runId", job.getRunId().toString())
                .put("endedBefore", 2)
                .put("image", "agent:test"));
        jobs.saveAndFlush(job);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var admission = mock(ResultAdmissionService.class);
        when(admission.hasSavedResults(any())).thenReturn(true);
        when(admission.endedPractices(any())).thenReturn(3);
        var replacement =
                replacement(mock(DefaultReviewExecutionHandler.class), admission, new AgentResult(false, Map.of()));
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

        replacement.measured(run, new SandboxResult(1, Map.of(), "", false, Duration.ZERO), Instant.now());

        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, queued))
                .as("the original baseline still proves progress")
                .isZero();
        assertThat(Objects.requireNonNull(queued.getCapture())
                        .path("endedBefore")
                        .asInt())
                .isEqualTo(2);
    }

    /** Only the server sets the outcome and the measurement's end: a report that carries such keys sets neither. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReceiveAMeasurementOnAColdReplicaWithoutPreparingItsInputs(boolean timedOut) throws Exception {
        var job = running(timedOut ? "cold-timed-out-result" : "cold-completed-result");
        job.dropReport(RefusalOutcome.WORKSPACE_REFUSED);
        job.setExecutionStartedAt(Instant.now());
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("a".repeat(64));
        job.setCapture(new JsonMapper()
                .createObjectNode()
                .put("attempt", job.getAttempt())
                .put("runId", job.getRunId().toString())
                .put("endedBefore", 0)
                .put("image", "agent:test"));
        jobs.saveAndFlush(job);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var sandbox = new AgentSandboxes.LiveSandbox(
                UUID.randomUUID(),
                job.getWorkspaceId(),
                ReviewRunKind.subject(job.getReviewId()),
                AgentSandboxKind.REVIEW);
        var run = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
        var replacement = replacement(
                mock(DefaultReviewExecutionHandler.class),
                mock(ResultAdmissionService.class),
                new AgentResult(
                        true,
                        Map.of(
                                "runnerFinished",
                                true,
                                "outcome",
                                RefusalOutcome.PROVIDER_UNAVAILABLE.name(),
                                "measured",
                                Map.of("status", "FAILED", "error", "The runner's own words."))));
        byte[] body = resultArchive();
        String digest = "sha-256=:"
                + Base64.getEncoder()
                        .encodeToString(MessageDigest.getInstance("SHA-256").digest(body)) + ":";
        var received = replacement.receive(run, new ByteArrayInputStream(body), digest);
        replacement.measured(
                run, new SandboxResult(0, received.files(), "", timedOut, Duration.ZERO), received.receivedAt());
        var composing = jobs.findById(job.getId()).orElseThrow();
        assertThat(composing.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(composing.getRunId()).isNotEqualTo(fence.runId());
        assertThat(jdbc.queryForObject(
                        "SELECT kind FROM agent_run WHERE id=? AND workspace_id=?",
                        String.class,
                        composing.getRunId(),
                        job.getWorkspaceId()))
                .isEqualTo("REVIEW_COMPOSE");
        assertThat(Objects.requireNonNull(composing.getOutput())
                        .path("runnerFinished")
                        .asBoolean())
                .isTrue();
        assertThat(composing.getOutcome())
                .as("the earlier outcome goes with the output")
                .isNull();
        assertThat(composing.getMeasuredStatus()).isEqualTo(timedOut ? MeasuredStatus.TIMED_OUT : null);
        assertThat(composing.getMeasuredError()).isEqualTo(timedOut ? "The container timed out." : null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_attempt_input WHERE job_id=?", Integer.class, job.getId()))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRetainColdReplicaTranscriptsOnlyWhileTheReceiptIsLive(boolean erased) throws Exception {
        var job = running("cold-transcript");
        jdbc.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                VALUES(gen_random_uuid(),?,?,?,jsonb_build_object('attempt',0,'identities','[]'::jsonb,
                    'repositories','[]'::jsonb,'dependencies','COMPLETE'))
                """, job.getWorkspaceId(), job.getId(), erased ? "ERASED" : "READY");
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.systemUTC(),
                context.getBean(EvidenceFolderPersonDataCatalog.class),
                context.getBean(EvidenceReceipts.class),
                context.getBean(EvidenceCaptures.class),
                inputs);
        @SuppressWarnings("unchecked")
        ObjectProvider<SandboxResultListener> listeners = mock(ObjectProvider.class);
        when(listeners.orderedStream()).thenAnswer(invocation -> Stream.of(files));
        var sessions = new SandboxGatewaySessions(listeners);
        byte[] body = resultArchive(Map.of("traces/0001.jsonl", "{\"type\":\"session\"}\n"));
        String digest = "sha-256=:"
                + Base64.getEncoder()
                        .encodeToString(MessageDigest.getInstance("SHA-256").digest(body)) + ":";
        sessions.receiveAttempt(job.getId(), job.getAttempt(), "agent:test", new ByteArrayInputStream(body), digest);
        Path jobRoot = layout.jobsRoot()
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        if (erased) {
            assertThat(jobRoot).doesNotExist();
        } else {
            try (var paths = Files.walk(jobRoot)) {
                assertThat(paths.filter(path -> path.getFileName().toString().equals("0001.jsonl")))
                        .singleElement()
                        .satisfies(path -> assertThat(path).hasContent("{\"type\":\"session\"}\n"));
            }
            assertThat(sessions.jobIds()).isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM review_attempt_input WHERE job_id=?", Integer.class, job.getId()))
                    .isZero();
        }
    }

    private static byte[] resultArchive() throws Exception {
        return resultArchive(Map.of("observations.json", "{}"));
    }

    private static byte[] resultArchive(Map<String, String> files) throws Exception {
        var buffer = new ByteArrayOutputStream();
        try (var output = new TarArchiveOutputStream(buffer)) {
            for (var file : files.entrySet()) {
                byte[] bytes = file.getValue().getBytes(StandardCharsets.UTF_8);
                var entry = new TarArchiveEntry("out/" + file.getKey());
                entry.setSize(bytes.length);
                output.putArchiveEntry(entry);
                output.write(bytes);
                output.closeArchiveEntry();
            }
        }
        return buffer.toByteArray();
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
                transactions,
                mapper,
                telemetry,
                files,
                context.getBean(AgentRunAuthority.class),
                context.getBean(RunModelAdmission.class),
                mock(ReviewInputFiles.class));
    }

    private ReviewSandboxRuns replacement(
            DefaultReviewExecutionHandler handler, ResultAdmissionService admission, AgentResult parsedResult) {
        var mapper = new JsonMapper();
        var files = context.getBean(JobEvidenceFiles.class);
        var agent = mock(PracticePiAdapter.class);
        when(agent.parseResult(any())).thenReturn(parsedResult);
        var telemetry = new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP);
        var preparation = preparation(handler, admission, agent, telemetry);
        var reviewRuns = context.getBean(ReviewRunKind.class);
        var terminal = new ReviewJobTerminal(jobs, runs, mock(KeptCompositionInputs.class), context);
        var meters = new SimpleMeterRegistry();
        var results = new ReviewAttemptResults(
                jobs,
                admission,
                agent,
                preparation,
                terminal,
                reviewRuns,
                context.getBean(ProviderOutages.class),
                new ReviewAttemptOutputs(jobs, terminal, reviewRuns, transactions, mapper, meters, modelUsage),
                transactions,
                mapper,
                meters,
                telemetry);
        var attemptCustody = new ReviewAttemptCustody(runs);
        var gatewaySessions = new SandboxGatewaySessions();
        return new ReviewSandboxRuns(
                mock(ReviewJobClaimService.class),
                attemptCustody,
                jobs,
                gatewaySessions,
                mapper,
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
                context.getBean(RunModelAdmission.class));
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
