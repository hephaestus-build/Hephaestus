package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptInputRepository;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ReviewJobTerminalStorageIntegrationTest extends BaseIntegrationTest {

    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ReviewAttemptInputRepository inputs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** A terminal write ends its run in the same transaction, as the executor's does. */
    private int ended(int updated, ReviewJob job) {
        RuntimeJobTestData.agree(jdbc, job.getId());
        return updated;
    }

    private ReviewJob running(String slug) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(slug));
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());
        job.setConfigSnapshot(new JsonMapper().createObjectNode());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setStartedAt(Instant.now());
        job.prePersist();
        return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
    }

    @ParameterizedTest
    @CsvSource({"COMPLETED,COMPLETED", "FAILED,FAILED", "TIMED_OUT,DEADLINE", "CANCELLED,CANCELLED"})
    void shouldEndTheRunWithItsReviewsTerminalOutcome(ReviewJobStatus status, AgentRunStopReason reason) {
        var job = running(
                "runtime-outcome-" + status.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var terminal = new ReviewJobTerminal(jobs, runs, mock(KeptCompositionInputs.class), event -> {});

        assertThat(transactions.<Integer>execute(
                        tx -> terminal.transition(job.getId(), fence, status, Instant.now(), null)))
                .isEqualTo(1);
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(status);
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM agent_run WHERE id=? AND workspace_id=?",
                        String.class,
                        job.getRunId(),
                        job.getWorkspaceId()))
                .isEqualTo(reason.name());
        assertThat(transactions.<AgentRuns.EndOutcome>execute(tx -> runs.end(fence, reason)))
                .isEqualTo(AgentRuns.EndOutcome.ALREADY_ENDED);
    }

    @Test
    void shouldPreserveARefusalAndEndItsRunAsFailed() {
        var job = running("runtime-refused");
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var terminal = new ReviewJobTerminal(jobs, runs, mock(KeptCompositionInputs.class), event -> {});

        assertThat(transactions.<Integer>execute(
                        tx -> terminal.refuse(job.getId(), fence, RefusalOutcome.PROVIDER_UNAVAILABLE, null)))
                .isEqualTo(1);
        var stored = jobs.findById(job.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(stored.getOutcome()).isEqualTo(RefusalOutcome.PROVIDER_UNAVAILABLE);
        assertThat(stored.getOutput()).isNull();
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id=?", String.class, job.getRunId()))
                .isEqualTo("FAILED");
    }

    @Test
    void shouldRollbackTheReviewEndWhenItsRunFenceIsLost() {
        var job = running("runtime-outcome-stale");
        var stale = mock(AgentRuns.class);
        when(stale.end(any(), any())).thenReturn(AgentRuns.EndOutcome.STALE);
        var terminal = new ReviewJobTerminal(jobs, stale, mock(KeptCompositionInputs.class), event -> {});
        var fence = RuntimeJobTestData.fence(jdbc, job);

        assertThatThrownBy(() -> transactions.execute(tx ->
                        terminal.transition(job.getId(), fence, ReviewJobStatus.FAILED, Instant.now(), "failure")))
                .isInstanceOf(StaleRunException.class);
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(jdbc.queryForObject("SELECT state FROM agent_run WHERE id=?", String.class, job.getRunId()))
                .isEqualTo("LEASED");
    }

    @Test
    void shouldRecordAFailedRunWhenItsCapturedInputsCannotBeRestored() {
        var job = running("runtime-capture-failed");
        var failure =
                new CheckoutUnverifiedException(CheckoutUnverifiedException.Reason.UNAVAILABLE, "No captured checkout");
        var failures = new AttemptCaptureFailures(
                jobs,
                runs,
                mock(ReviewRunKind.class),
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                new JsonMapper(),
                transactionManager);
        var identity = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());

        assertThat(failures.fail(identity, failure)).isTrue();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id=?", String.class, job.getRunId()))
                .isEqualTo("FAILED");
    }

    @Test
    void shouldHoldARunWhoseCapturedInputsCannotBeReadWhileTheProviderPausesTheTool() {
        var job = running("runtime-capture-paused");
        var paused = mock(ReviewRunKind.class, delegatesTo(reviewRuns));
        doReturn(true).when(paused).toolPaused(any());
        var failures = new AttemptCaptureFailures(
                jobs,
                runs,
                paused,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                new JsonMapper(),
                transactionManager);
        var identity = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());

        assertThat(failures.fail(
                        identity,
                        new CheckoutUnverifiedException(
                                CheckoutUnverifiedException.Reason.UNAVAILABLE, "No captured checkout")))
                .isTrue();
        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, waiting)).isEqualTo(AgentRunHold.SOURCE_PAUSED.name());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
    }

    @Test
    void shouldRefuseACompletedRunWhenTheReviewFailed() {
        var job = running("runtime-outcome-agreement");
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
                    jobs.transitionStatusOwnedBy(
                            job.getId(), ReviewJobStatus.FAILED, Instant.now(), null, job.getRunId(), job.getAttempt());
                    jdbc.update(
                            "UPDATE agent_run SET state='ENDED', leased_until=NULL, stop_reason='COMPLETED', ended_at=clock_timestamp() WHERE id=?",
                            job.getRunId());
                }))
                .hasStackTraceContaining("a review that did not complete cannot have a completed run");
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @Test
    void shouldKeepTheReviewAndPinnedInputWhenRecordingTheTerminalState() {
        var job = running("runtime-terminal-owner");
        var input = job.getInput();
        assertThat(transactions.<Integer>execute(status -> ended(
                        jobs.transitionStatusOwnedBy(
                                job.getId(),
                                ReviewJobStatus.COMPLETED,
                                Instant.now(),
                                null,
                                job.getRunId(),
                                job.getAttempt()),
                        job)))
                .isEqualTo(1);
        var stored =
                jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        assertThat(stored.getReviewId()).isEqualTo(job.getReviewId());
        assertThat(stored.getInput()).isEqualTo(input);
        assertThat(stored.getCompletedAt()).isNotNull();
    }

    @Test
    void shouldRefuseATerminalWriteFromAnotherWorker() {
        var job = running("runtime-terminal-foreign");
        assertThat(transactions.<Integer>execute(status -> jobs.transitionStatusOwnedBy(
                        job.getId(), ReviewJobStatus.FAILED, Instant.now(), "failed", OTHER, job.getAttempt())))
                .isZero();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    /** Each write that an attempt makes while it holds the job, by the run and the number of its claim. */
    enum HolderWrite {
        END {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.transitionStatusOwnedBy(
                        held.getId(), ReviewJobStatus.FAILED, AT, "failed", held.getRunId(), held.getAttempt());
            }
        },
        REFUSE {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.transitionToRefused(
                        held.getId(),
                        held.getRunId(),
                        held.getAttempt(),
                        AT,
                        RefusalOutcome.PROVIDER_UNAVAILABLE,
                        null);
            }
        },
        END_UNCONFIRMED {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.failCompositionUnconfirmed(
                        held.getId(),
                        held.getRunId(),
                        held.getAttempt(),
                        ReviewJobStatus.RUNNING,
                        AT,
                        RefusalOutcome.PROVIDER_UNAVAILABLE);
            }
        },
        START_EXECUTION {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.markExecutionStarted(held.getId(), held.getRunId(), held.getAttempt(), AT);
            }
        },
        REQUEUE {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.requeueRunning(held.getId(), held.getRunId(), held.getAttempt());
            }
        },
        CONTINUE {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.queueOnNextRun(held.getId(), held.getRunId(), held.getAttempt(), next);
            }
        },
        HAND_OFF {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.handOffToRun(held.getId(), held.getRunId(), held.getAttempt(), next);
            }
        },
        CAPTURE {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.updateCapture(
                        held.getId(),
                        held.getWorkspaceId(),
                        held.getRunId(),
                        held.getAttempt(),
                        new JsonMapper().createObjectNode().put("image", "late"));
            }
        },
        COMPOSITION_CLAIM {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.saveCompositionClaim(
                        held.getId(), held.getWorkspaceId(), held.getRunId(), held.getAttempt(), "{}");
            }
        },
        DIAGNOSIS {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.recordDiagnosis(
                        held.getId(),
                        held.getWorkspaceId(),
                        held.getAttempt(),
                        held.getRunId(),
                        RunnerEnd.PROGRAM_FAILURE_KEY,
                        "{}");
            }
        },
        CORRECTION {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return jobs.recordCorrection(
                        held.getId(), held.getWorkspaceId(), held.getAttempt(), held.getRunId(), "{}");
            }
        },
        INPUT_FILE {
            @Override
            int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next) {
                return inputs.record(
                        held.getWorkspaceId(),
                        held.getId(),
                        held.getAttempt(),
                        new AttemptInputs.RecordedFile("context/late.md", "a".repeat(64), "644"),
                        new byte[] {1});
            }
        };

        private static final Instant AT = Instant.parse("2026-12-01T00:00:00Z");

        /**
         * @param held the job as its attempt loaded it
         * @param next the run that a continued job goes on in
         * @return the rows written
         */
        abstract int write(ReviewJobRepository jobs, ReviewAttemptInputRepository inputs, ReviewJob held, UUID next);
    }

    @ParameterizedTest
    @EnumSource
    void shouldWriteForTheAttemptThatHoldsTheJobAndNothingForOneThatLostIt(HolderWrite write) {
        var held =
                admitted("holder-write-" + write.name().toLowerCase(Locale.ROOT).replace("_", "-"));
        UUID next = RuntimeJobTestData.insertRun(jdbc, held.getWorkspaceId(), held.getReviewId(), "QUEUED", 1);
        transactions.executeWithoutResult(status -> {
            assertThat(write.write(jobs, inputs, held, next)).isEqualTo(1);
            status.setRollbackOnly();
        });

        RuntimeJobTestData.updateJobs(
                jdbc, "UPDATE review_job SET status='QUEUED', started_at=NULL WHERE id=?", held.getId());
        assertThat(jobs.findById(held.getId()).orElseThrow().getAttempt())
                .as("the waiting job keeps the number of the attempt that lost it")
                .isEqualTo(held.getAttempt());
        assertWritesNothing(write, held, next);

        RuntimeJobTestData.updateJobs(
                jdbc, "UPDATE review_job SET status='RUNNING', started_at=now() WHERE id=?", held.getId());
        assertThat(jobs.findById(held.getId()).orElseThrow().getAttempt()).isEqualTo(held.getAttempt() + 1);
        assertWritesNothing(write, held, next);
    }

    private void assertWritesNothing(HolderWrite write, ReviewJob held, UUID next) {
        var before = stored(held);
        assertThat(transactions.<Integer>execute(status -> write.write(jobs, inputs, held, next)))
                .isZero();
        assertThat(stored(held)).isEqualTo(before);
    }

    /** The write waits for the row that the claim holds, then decides on what the claim left there. */
    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "INPUT_FILE") // An insert waits for no row.
    void shouldWriteNothingWhenANewClaimTakesTheJobAtTheSameMoment(HolderWrite write) throws Exception {
        var held =
                admitted("holder-race-" + write.name().toLowerCase(Locale.ROOT).replace("_", "-"));
        UUID next = RuntimeJobTestData.insertRun(jdbc, held.getWorkspaceId(), held.getReviewId(), "QUEUED", 1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var late = transactions.execute(claim -> {
                RuntimeJobTestData.reclaim(jdbc, jobs.findById(held.getId()).orElseThrow());
                var writing = executor.submit(
                        () -> transactions.<Integer>execute(status -> write.write(jobs, inputs, held, next)));
                awaitBlockedByThisTransaction();
                return writing;
            });

            assertThat(late.get(30, TimeUnit.SECONDS)).isZero();
        }
        var stored = jobs.findById(held.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(stored.getRunId()).isEqualTo(held.getRunId());
        assertThat(stored.getAttempt()).isEqualTo(held.getAttempt() + 1);
        assertThat(stored.getCapture()).isNull();
        assertThat(stored.getExecutionStartedAt()).isNull();
    }

    /** The captured files go only once no attempt reads them, also when a claim takes the job before the write. */
    @Test
    void shouldKeepTheListOfCapturedFilesWhileAnAttemptRuns() {
        var held = admitted("holder-inventory");
        jdbc.update("""
                UPDATE review_job SET capture='{"manifest":{"files":["a"],"citableTexts":["b"]}}'::jsonb WHERE id=?
                """, held.getId());

        assertThat(jobs.expireCaptureInventory(held.getId(), held.getWorkspaceId(), held.getAttempt(), held.getRunId()))
                .isZero();

        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='CANCELLED', completed_at=now(), cancellation_reason='REPLACED' WHERE id=?",
                held.getId());
        assertThat(jobs.expireCaptureInventory(held.getId(), held.getWorkspaceId(), held.getAttempt(), held.getRunId()))
                .isEqualTo(1);
    }

    private ReviewJob admitted(String slug) {
        var job = running(slug);
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest("a".repeat(64));
        return jobs.saveAndFlush(job);
    }

    /** The job's row and its recorded input files. */
    private List<@Nullable String> stored(ReviewJob job) {
        return jdbc.query(
                "SELECT to_jsonb(j)::text FROM review_job j WHERE j.id=?"
                        + " UNION ALL SELECT path FROM review_attempt_input WHERE job_id=?",
                (row, index) -> row.getString(1),
                job.getId(),
                job.getId());
    }

    private void awaitBlockedByThisTransaction() {
        Integer holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        Awaitility.await().pollInSameThread().atMost(30, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE CAST(? AS integer) ="
                            + " ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    holder));
        });
    }

    @Test
    void shouldPreserveAdmissionFactsWhenALostWriterEnds() {
        var job = running("runtime-terminal-admitted");
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("a".repeat(64));
        jobs.saveAndFlush(job);
        assertThat(transactions.<Integer>execute(status -> ended(
                        jobs.transitionStatusOwnedBy(
                                job.getId(), ReviewJobStatus.FAILED, Instant.now(), "lost", job.getRunId(), 0),
                        job)))
                .isEqualTo(1);
        var stored = jobs.findById(job.getId()).orElseThrow();
        assertThat(stored.getAdmissionAttempt()).isZero();
        assertThat(stored.getAdmissionDigest()).isEqualTo("a".repeat(64));
        assertThat(stored.getAttempt()).isZero();
        assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
    }
}
