package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * What follows an attempt that did not measure its review: a retry, a wait for the provider, a seal of what is staged,
 * or the end. {@link ReviewJobPolicyIntegrationTest} shows one of each kind on the job's and the run's rows.
 */
class ReviewAttemptResultsTest extends BaseUnitTest {

    private static final Duration OUTAGE_WINDOW = Duration.ofHours(2);

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final PracticePiAdapter practiceAgent = mock(PracticePiAdapter.class);
    private final ReviewAttemptPreparation preparation = mock(ReviewAttemptPreparation.class);
    private final ReviewJobTerminal terminal = mock(ReviewJobTerminal.class);
    private final ReviewRunKind reviewRuns = mock(ReviewRunKind.class);
    private final RunModelUsage usage = mock(RunModelUsage.class, CALLS_REAL_METHODS);
    private final AgentCapacityProperties capacity = mock(AgentCapacityProperties.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewJob job = RuntimeReviewTestData.job();
    /** Why each seal of the attempt withheld the practices that were still open. */
    private final List<ReviewStopReason> seals = new ArrayList<>();

    private final AgentRunFence fence =
            new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt()));

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(preparation.owned(job.getId(), fence)).thenReturn(job);
        when(practiceAgent.parseResult(any())).thenReturn(new AgentResult(false, Map.of()));
        when(capacity.modelOutageWindow()).thenReturn(OUTAGE_WINDOW);
        when(reviewRuns.mayRetry(job)).thenReturn(true);
        when(reviewRuns.requeue(eq(job.getId()), eq(fence), any(), any(), any()))
                .thenAnswer(call -> queuedAgain(call.getArgument(2)));
        when(reviewRuns.retryComposition(eq(job.getId()), eq(fence), any(), any()))
                .thenAnswer(call -> queuedAgain(call.getArgument(2)));
        when(terminal.transition(eq(job.getId()), eq(fence), any(), any(), any()))
                .thenAnswer(call -> ended(call.getArgument(2)));
        when(terminal.refuse(eq(job.getId()), eq(fence), any(), any())).thenAnswer(call -> {
            job.dropReport(call.getArgument(2));
            return ended(ReviewJobStatus.FAILED);
        });
        doAnswer(call -> {
                    seals.add(call.getArgument(1));
                    return null;
                })
                .when(admission)
                .finishInterrupted(any(), any());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
    }

    /** The job as the run's requeue leaves it: queued, with one more spent attempt when it was charged. */
    private boolean queuedAgain(AgentRuns.Charge charge) {
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
        if (charge == AgentRuns.Charge.SPEND) RuntimeJobTestData.spent(job, job.spentAttempts() + 1);
        return true;
    }

    private int ended(ReviewJobStatus status) {
        ReviewJobFixtures.withStatus(job, status);
        return 1;
    }

    /**
     * A file kind that Hephaestus cannot read and an invalid stored record fail on every attempt, so neither spends a
     * retry. Only the invalid record counts as a refusal, because only a repair helps it.
     */
    @ParameterizedTest
    @CsvSource({"UNREADABLE_FILE_KIND, 0", "STORED_RECORD_INVALID, 1"})
    void shouldFailAnAttemptWhoseCaptureNoRetryCanPassWithoutARequeue(ItemCaptureCode code, double refusals) {
        unprepared(new ItemCaptureException(code, "unreadable: eventId=9"));

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(job.spentAttempts()).isZero();
        assertThat(requeuedForAnyCause()).isZero();
        var stored = ArgumentCaptor.forClass(String.class);
        verify(jobs)
                .recordPreparationFailure(
                        eq(job.getId()),
                        eq(job.getWorkspaceId()),
                        eq(job.getAttempt()),
                        eq(fence.runId()),
                        stored.capture());
        var diagnosis = new JsonMapper().readTree(stored.getValue());
        assertThat(diagnosis.path("reason").asString()).isEqualTo("REQUIRED_SOURCE_COLLECTION_FAILED");
        assertThat(diagnosis.path("captureCode").asString()).isEqualTo(code.name());
        assertThat(diagnosis.toString()).doesNotContain("eventId");
        assertThat(meters.counter(
                                CoreMetrics.PRACTICE_REVIEW_REFUSED,
                                "phase",
                                "execution",
                                "reason",
                                "STORED_RECORD_INVALID")
                        .count())
                .isEqualTo(refusals);
    }

    /**
     * An attempt that stops before it measures seals what earlier attempts staged, as the end of a sandbox does, and
     * withholds each open practice with a reason that the next edge carries when one applies: a version that is no
     * longer readable never ran the practice, and a workspace over its budget is more than a sandbox holds. Any other
     * stop keeps its own failure.
     */
    @ParameterizedTest
    @CsvSource({
        "VERSION_UNAVAILABLE, NOT_RUN",
        "SOURCE_TOO_LARGE, EVIDENCE_TOO_LARGE",
        "CONTRACT_INVALID, PREPARATION_FAILED",
        "UNREADABLE_FILE_KIND, READINESS_REFUSED",
        "STORED_RECORD_INVALID, PREPARATION_FAILED",
        "WORKSPACE_BUDGET, EVIDENCE_TOO_LARGE"
    })
    void shouldSealStagedWorkWithACarriedReasonWhenTheAttemptStopsBeforeItMeasures(
            String cause, ReviewStopReason expected) {
        when(admission.hasStaged(job)).thenReturn(true);

        unprepared(
                switch (cause) {
                    case "WORKSPACE_BUDGET" -> new WorkspaceBudgetExceededException(2048, 1024);
                    case "CONTRACT_INVALID" ->
                        new JobPreparationException(
                                JobPreparationException.Reason.INPUT_CONTRACT_INVALID, "a contract no attempt meets");
                    default -> new ItemCaptureException(ItemCaptureCode.valueOf(cause), "stopped");
                });

        assertThat(seals).containsExactly(expected);
        assertThat(job.getStatus())
                .as("a seal that admitted nothing leaves the job to its terminal path")
                .isEqualTo(ReviewJobStatus.FAILED);
    }

    @Test
    void shouldSealNothingWhenAnAttemptThatStagedNothingStopsBeforeItMeasures() {
        unprepared(new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "moved"));

        assertThat(seals).isEmpty();
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
    }

    /**
     * A sandbox reports "no reply" also for a call that the provider answered with an error, such as for a revoked key,
     * so the record of the newest failed call decides whether the attempt spends a retry. An unreachable server spends
     * one whatever the provider did.
     */
    @ParameterizedTest
    @CsvSource({
        "upstream_stalled,     , true,  0, provider_unreachable",
        "upstream_status,   429, true,  0, rate_limited",
        "upstream_status,   401, true,  1, provider_unreachable",
        "upstream_stalled,     , false, 1, server_unreachable"
    })
    void shouldRequeueAnUnansweredAttemptAndSpendARetryOnlyWhenTheProviderHadNoOutage(
            String failure, @Nullable Integer status, boolean serverReached, int spent, String cause) {
        latestFailure(new ModelCallFailure(failure, status));

        assertThat(measured(
                        serverReached
                                ? SandboxLayout.EXIT_PROVIDER_UNREACHABLE
                                : SandboxLayout.EXIT_SERVER_UNREACHABLE))
                .isNull();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(job.spentAttempts()).isEqualTo(spent);
        assertThat(requeued(cause)).isEqualTo(1);
        assertThat(requeuedForAnyCause()).isEqualTo(1);
    }

    @Test
    void shouldCountTheOutageWindowFromTheReviewsAdmissionNotFromItsSubmission() {
        // The review waited for its pool longer than the window, but its pool admitted it just now.
        ReflectionTestUtils.setField(
                job, "submittedAt", Instant.now().minus(OUTAGE_WINDOW).minusSeconds(60));
        job.setAdmittedAt(Instant.now());
        latestFailure(new ModelCallFailure("upstream_stalled", null));

        measured(SandboxLayout.EXIT_PROVIDER_UNREACHABLE);

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(job.spentAttempts()).as("an outage spends no retry").isZero();
    }

    @Test
    void shouldKeepStagedPracticesThroughAnOutageAndWithholdTheRestPastItsWindow() {
        when(admission.hasStaged(job)).thenReturn(true);
        latestFailure(new ModelCallFailure("upstream_stalled", null));
        job.setAdmittedAt(Instant.now());

        measured(SandboxLayout.EXIT_PROVIDER_UNREACHABLE);

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(job.spentAttempts()).isZero();
        assertThat(seals).isEmpty();

        job.setAdmittedAt(Instant.now().minus(OUTAGE_WINDOW).minusSeconds(60));
        measured(SandboxLayout.EXIT_PROVIDER_UNREACHABLE);

        assertThat(seals).containsExactly(ReviewStopReason.PROVIDER_UNAVAILABLE);
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
    }

    /**
     * A runner that staged what it could and left a practice open, such as one whose result check keeps failing on the
     * host, exits partial. An attempt that ended no practice that an earlier one left open spends a retry.
     */
    @Test
    void shouldSpendARetryOnAPartialAttemptThatMovedNothingOn() {
        when(admission.hasStaged(job)).thenReturn(true);

        assertThat(measured(SandboxLayout.EXIT_PARTIAL_REVIEW)).isNull();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(job.spentAttempts()).isEqualTo(1);
        assertThat(seals).isEmpty();
        assertThat(requeued("sandbox")).isEqualTo(1);
    }

    /**
     * A composition goes on without a spent retry only when the provider's outage stopped it. After a 503 that the loop
     * retried, a hand-on for its deadline is no outage.
     */
    @ParameterizedTest
    @CsvSource({"429, true, 0, 1", "503, false, 1, 0"})
    void shouldSpendARetryOnAHandedOnCompositionUnlessAnOutageStoppedIt(
            int status, boolean providerFailure, int spent, double requeues) {
        latestFailure(new ModelCallFailure("upstream_status", status));

        assertThat(outages().handOnComposition(job, fence, providerFailure)).isTrue();

        assertThat(job.spentAttempts()).isEqualTo(spent);
        assertThat(requeued("rate_limited")).isEqualTo(requeues);
        assertThat(requeuedForAnyCause()).isEqualTo(requeues);
    }

    private void latestFailure(ModelCallFailure failure) {
        when(usage.latestFailure(anyLong(), any(), anyInt())).thenReturn(failure);
    }

    private double requeued(String cause) {
        return meters.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", cause)
                .count();
    }

    private double requeuedForAnyCause() {
        return meters.find(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private void unprepared(RuntimeException failure) {
        results().unprepared(job, fence, PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure), failure);
    }

    private @Nullable ReviewJobStatus measured(int exitCode) {
        return results()
                .measured(
                        job.getId(),
                        job,
                        fence,
                        0,
                        new SandboxResult(exitCode, Map.of(), "", false, Duration.ZERO),
                        Instant.now());
    }

    private ProviderOutages outages() {
        return new ProviderOutages(reviewRuns, usage, capacity, meters);
    }

    private ReviewAttemptResults results() {
        return new ReviewAttemptResults(
                jobs,
                admission,
                practiceAgent,
                preparation,
                terminal,
                reviewRuns,
                outages(),
                mock(ReviewAttemptOutputs.class),
                new TransactionTemplate(transactionManager),
                new JsonMapper(),
                meters,
                new ReviewJobTelemetry(meters, Tracer.NOOP));
    }
}
