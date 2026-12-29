package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.metrics.ReviewStageTelemetry;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
final class ReviewJobTelemetry {

    /** A review runs for minutes and can wait an hour in the queue; a percentile histogram stops at 30 seconds. */
    private static final Duration[] JOB_DURATION_BOUNDS = {
        Duration.ofSeconds(1),
        Duration.ofSeconds(5),
        Duration.ofSeconds(30),
        Duration.ofMinutes(1),
        Duration.ofMinutes(2),
        Duration.ofMinutes(5),
        Duration.ofMinutes(10),
        Duration.ofMinutes(15),
        Duration.ofMinutes(20),
        Duration.ofMinutes(30),
        Duration.ofHours(1),
        Duration.ofHours(2),
        Duration.ofHours(4)
    };

    record StoppedCalls(long workspaceId, List<ReviewJobRepository.StoppedCallCount> counts) {}

    void countStoppedAfterCommit(List<ReviewJobRepository.StoppedCallCount> counts) {
        if (!counts.isEmpty()) TransactionCallbacks.afterCommit(() -> count(counts));
    }

    @EventListener
    void countStopped(StoppedCalls stopped) {
        countStoppedAfterCommit(stopped.counts());
    }

    private void count(List<ReviewJobRepository.StoppedCallCount> counts) {
        for (var count : counts) {
            registry.counter(
                            PracticeMetrics.REVIEW_STEPS_ENDED,
                            "kind",
                            count.getKind().toLowerCase(Locale.ROOT),
                            "status",
                            "stopped",
                            "reason",
                            count.getReason().toLowerCase(Locale.ROOT))
                    .increment((double) count.getCalls());
        }
    }

    enum Phase {
        QUEUE("queue"),
        EXECUTION("execution"),
        TOTAL("total");

        private final String tag;

        Phase(String tag) {
            this.tag = tag;
        }
    }

    enum ResultOutcome {
        STARTED("started"),
        COMPLETED("completed"),
        FAILED("failed"),
        TIMED_OUT("timed_out"),
        CANCELLED("cancelled");

        private final String tag;

        ResultOutcome(String tag) {
            this.tag = tag;
        }

        static ResultOutcome terminal(ReviewJobStatus status) {
            return switch (status) {
                case COMPLETED -> COMPLETED;
                case FAILED -> FAILED;
                case TIMED_OUT -> TIMED_OUT;
                case CANCELLED -> CANCELLED;
                default -> throw new IllegalArgumentException("Not a terminal agent-job status: " + status);
            };
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ReviewJobTelemetry.class);
    private final Map<Phase, Timer> durations = new EnumMap<>(Phase.class);
    private final Map<ResultOutcome, Counter> terminalCounters = new EnumMap<>(ResultOutcome.class);

    private final Tracer tracer;
    private final MeterRegistry registry;
    private final ReviewStageTelemetry stages;
    // Both counters are registered at start, so an alert on a count that is still zero has a series to read.
    private final Counter compositionUnconfirmed;

    private final Counter occasionFailures;
    private final Counter settlementFailures;

    ReviewJobTelemetry(MeterRegistry registry, Tracer tracer) {
        this.tracer = tracer;
        this.registry = registry;
        stages = new ReviewStageTelemetry(registry, tracer);
        compositionUnconfirmed = Counter.builder(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED)
                .description("Admitted reviews whose runs ended before they confirmed each destination")
                .tag("cause", "retries_exhausted")
                .tag("outcome", "unrecorded")
                .register(registry);
        occasionFailures = Counter.builder(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                .description("Failed checks of pending review occasions")
                .register(registry);
        settlementFailures = Counter.builder(AgentMetrics.AGENT_REVIEW_SETTLEMENT_FAILURES)
                .description("Ended review jobs that a settlement pass could not settle")
                .register(registry);
        for (Phase phase : Phase.values()) {
            durations.put(
                    phase,
                    Timer.builder(AgentMetrics.AGENT_JOB_DURATION)
                            .description("Agent job lifecycle phase duration")
                            .tag("phase", phase.tag)
                            .serviceLevelObjectives(JOB_DURATION_BOUNDS)
                            .register(registry));
        }
        for (ResultOutcome outcome : new ResultOutcome[] {
            ResultOutcome.COMPLETED, ResultOutcome.FAILED, ResultOutcome.TIMED_OUT, ResultOutcome.CANCELLED
        }) {
            terminalCounters.put(
                    outcome,
                    Counter.builder(AgentMetrics.AGENT_JOB_TOTAL)
                            .description("Agent jobs reaching a terminal state")
                            .tag("outcome", outcome.tag)
                            .register(registry));
        }
    }

    /** Starts a stage of the attempt on this thread, as a child span of the execution. */
    ReviewStageTelemetry.Running stage(ReviewStageTelemetry.Stage stage) {
        return stages.start(stage);
    }

    void claimRefused(String reason) {
        ReviewRefusalRecorder.record(registry, "execution", reason);
    }

    void budgetHeld() {
        registry.counter(AgentMetrics.AGENT_JOB_BUDGET_HELD).increment();
    }

    void budgetRefused() {
        registry.counter(AgentMetrics.AGENT_JOB_BUDGET_REFUSED).increment();
    }

    void modelRefused() {
        registry.counter(AgentMetrics.AGENT_JOB_MODEL_REFUSED).increment();
    }

    Span startExecution(ReviewJob job, AgentRunFence run) {
        // A persisted job can run long after its submitting request, or on another server. Start
        // a real execution trace and retain the submission correlation separately, not a fake parent.
        return tracer.spanBuilder()
                .setNoParent()
                .name("practice_review.execute")
                .tag("hephaestus.job.id", job.getId().toString())
                .tag("hephaestus.workspace.id", Long.toString(job.getWorkspaceId()))
                .tag("hephaestus.job.attempt", job.getAttempt())
                .tag("hephaestus.job.submission_trace_id", job.getTraceId())
                .tag("hephaestus.run.id", run.runId().toString())
                .tag("hephaestus.run.epoch", run.epoch())
                .tag("hephaestus.subject.key", ReviewRunKind.subject(job.getReviewId()))
                .start();
    }

    Tracer.SpanInScope executionScope(Span span) {
        return tracer.withSpan(span);
    }

    void transition(ReviewJob job, String event, Phase phase, ResultOutcome outcome, Duration duration) {
        log.atInfo()
                .addKeyValue("event.name", event)
                .addKeyValue(StructuredLogKeys.JOB_ID, job.getId())
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, job.getWorkspaceId())
                .addKeyValue("review.id", job.getReviewId())
                .addKeyValue("job.phase", phase.tag)
                .addKeyValue("job.outcome", outcome.tag)
                .addKeyValue("duration.ms", duration.toMillis())
                .log("Agent job lifecycle transition");

        record(phase, duration);
    }

    void record(Phase phase, Duration duration) {
        Objects.requireNonNull(durations.get(phase)).record(duration);
    }

    void executed(ReviewJob job) {
        Instant start = job.getExecutionStartedAt();
        Instant end = Instant.now();
        if (start != null && !end.isBefore(start)) record(Phase.EXECUTION, Duration.between(start, end));
    }

    void terminal(ReviewJob job, ReviewJobStatus status, Duration duration) {
        ResultOutcome outcome = ResultOutcome.terminal(status);
        transition(job, "agent.job.terminal", Phase.TOTAL, outcome, duration);
        Objects.requireNonNull(terminalCounters.get(outcome)).increment();
    }

    void preparationFailed(ReviewJob job, PreparationFailure stored, String result) {
        var failure = stored.shownToStaff();
        var code = failure.captureCode();
        log.atWarn()
                .addKeyValue("event.name", "agent.job.preparation_failed")
                .addKeyValue(StructuredLogKeys.JOB_ID, job.getId())
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, job.getWorkspaceId())
                .addKeyValue("review.id", job.getReviewId())
                .addKeyValue("job.preparation.stage", failure.stage().tag())
                .addKeyValue("job.preparation.kind", failure.kind().tag())
                .addKeyValue("job.preparation.reason", failure.reasonTag())
                .addKeyValue(
                        "job.preparation.capture_code",
                        code == null ? "none" : code.name().toLowerCase(Locale.ROOT))
                .addKeyValue("exception.type", failure.exceptionTypes().getFirst())
                .addKeyValue(
                        "exception.cause.types",
                        failure.exceptionTypes()
                                .subList(1, failure.exceptionTypes().size()))
                .addKeyValue("job.result", result)
                .log("Agent job preparation failed");
        Span span = tracer.currentSpan();
        if (span != null) {
            span.tag("hephaestus.job.preparation.stage", failure.stage().tag());
            span.tag("hephaestus.job.preparation.kind", failure.kind().tag());
            span.tag("hephaestus.job.preparation.reason", failure.reasonTag());
        }
    }

    static Duration age(ReviewJob job) {
        Instant createdAt = job.getSubmittedAt();
        if (createdAt == null) return Duration.ZERO;
        Duration age = Duration.between(createdAt, Instant.now());
        return age.isNegative() ? Duration.ZERO : age;
    }

    /**
     * A composition whose review spent every attempt before it confirmed each destination: its results stay, and the
     * review closes as Partial with {@code COMPOSITION_UNCONFIRMED}.
     */
    void compositionUnconfirmed(ReviewJob job, AgentRunFence claim) {
        compositionUnconfirmed.increment();
        log.atWarn()
                .addKeyValue("event.name", "practice_review.composition.unconfirmed")
                .addKeyValue(StructuredLogKeys.REVIEW_ID, job.getReviewId())
                .addKeyValue(StructuredLogKeys.JOB_ID, job.getId())
                .addKeyValue(StructuredLogKeys.RUN_ID, claim.runId())
                .addKeyValue("composition.cause", "retries_exhausted")
                .log(
                        "A review's composition spent every attempt before it confirmed each destination; its results stay");
    }

    void occasionFailed() {
        occasionFailures.increment();
    }

    void settlementFailed() {
        settlementFailures.increment();
    }

    /** How long a measurement waited from its submission until its model pool first admitted it. */
    void poolAdmitted(String pool, Duration waited) {
        Timer.builder(AgentMetrics.AGENT_REVIEW_POOL_ADMISSION_WAIT)
                .description("From a measuring review's submission to its first admission by its model pool")
                .tag("pool", pool)
                .register(registry)
                .record(waited);
    }
}
