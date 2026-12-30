package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    void countStoppedAfterCommit(List<ReviewJobRepository.StoppedCallCount> counts) {
        if (!counts.isEmpty()) TransactionCallbacks.afterCommit(() -> count(counts));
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

    private final MeterRegistry registry;

    ReviewJobTelemetry(MeterRegistry registry) {
        this.registry = registry;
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

    void terminal(ReviewJob job, ReviewJobStatus status, Duration duration) {
        ResultOutcome outcome = ResultOutcome.terminal(status);
        transition(job, "agent.job.terminal", Phase.TOTAL, outcome, duration);
        Objects.requireNonNull(terminalCounters.get(outcome)).increment();
    }

    static Duration age(ReviewJob job) {
        Instant createdAt = job.getSubmittedAt();
        if (createdAt == null) return Duration.ZERO;
        Duration age = Duration.between(createdAt, Instant.now());
        return age.isNegative() ? Duration.ZERO : age;
    }
}
