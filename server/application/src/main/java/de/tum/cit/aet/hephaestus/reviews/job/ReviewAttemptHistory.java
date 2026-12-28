package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads the retained metadata of review attempts. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "jobs", propagate = false)
public class ReviewAttemptHistory {
    /**
     * How long before the start of the window a job may have ended and its run still be offered in the window. A run's
     * {@code available_at} is written before its job ends, and lies at most the run's wait after that write. The longest
     * wait is an hour ({@link ReviewSourceHold#INTERVAL}); the rest of the day covers clocks that differ.
     */
    private static final Duration LONGEST_WAIT = Duration.ofDays(1);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;

    /**
     * The newest runs of the workspace since {@code since}, with only the columns a run's history shows. A board review's
     * run is nobody's own attempt, so it is left out here, before the page is cut: it cannot push out a person's run.
     */
    @Transactional(readOnly = true)
    public List<RetainedAttempt> recent(long workspaceId, Instant since, int limit) {
        // Agent Runs knows when a run was offered, so it applies the window. The set holds every run that can be in it.
        var candidates = jobs.findRunsNotEndedBefore(workspaceId, since.minus(LONGEST_WAIT));
        var newest = runs.newestAvailable(workspaceId, candidates, since, limit);
        if (newest.isEmpty()) return List.of();
        var byRun = jobs
                .findRetainedJobs(
                        workspaceId, newest.stream().map(AgentRunFacts::runId).toList())
                .stream()
                .collect(Collectors.toMap(RetainedJob::runId, Function.identity()));
        return newest.stream()
                .flatMap(run ->
                        Optional.ofNullable(byRun.get(run.runId())).stream().map(job -> job.attempt(run)))
                .toList();
    }

    /** What the job of a retained run stores, without what its run says. */
    record RetainedJob(
            UUID id,
            UUID runId,
            UUID reviewId,
            ReviewJobStatus status,
            ProcessingStatus processingStatus,
            @Nullable Instant startedAt,
            @Nullable Instant completedAt,
            ReviewJobInput input) {
        RetainedAttempt attempt(AgentRunFacts run) {
            return new RetainedAttempt(
                    id,
                    reviewId,
                    status,
                    run.reviewAttempt(),
                    processingStatus,
                    run.availableAt(),
                    startedAt,
                    completedAt,
                    input);
        }
    }

    /** A run as its history shows it, without the configuration, capture and output it stored. */
    @NamedInterface(name = "jobs", propagate = false)
    public record RetainedAttempt(
            UUID id,
            UUID reviewId,
            ReviewJobStatus status,
            int attempt,
            ProcessingStatus processingStatus,
            Instant availableAt,
            @Nullable Instant startedAt,
            @Nullable Instant completedAt,
            ReviewJobInput input) {}
}
