package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCallUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository.JobRow;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository.RunOfJob;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageAttempt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewRuntimeQueryAdapter implements ReviewRuntimeQuery {
    /** PostgreSQL's order of UUIDs, which is the order of their text. {@link UUID#compareTo} compares signed halves. */
    private static final Comparator<UUID> UUID_ORDER = Comparator.comparing(UUID::toString);

    private static final Comparator<ReviewUsageAttempt> BY_JOB_AND_ATTEMPT =
            Comparator.comparing(ReviewUsageAttempt::jobId, UUID_ORDER).thenComparingInt(ReviewUsageAttempt::attempt);

    private final RunStatistics statistics;
    private final ReviewJobRepository jobs;

    private final ReviewRuntimeRepository runtime;
    private final AgentRuns runs;
    private final RunModelUsage modelUsage;
    private final ReviewTimingFactsQuery timingFacts;

    @Override
    public Optional<ReviewRuntimeSnapshot> runtime(long workspaceId, UUID reviewId) {
        var rows = withRuns(workspaceId, runtime.jobRows(workspaceId, reviewId), JobRow::runId, JobRow::id);
        return rows.isEmpty()
                ? Optional.empty()
                : Optional.of(new ReviewRuntimeSnapshot(
                        rows.stream().map(row -> snapshot(row.job(), row.run())).toList()));
    }

    private static ReviewJobSnapshot snapshot(JobRow job, AgentRunFacts run) {
        return new ReviewJobSnapshot(
                job.id(),
                job.status(),
                run.reviewAttempt(),
                job.processingStatus(),
                run.availableAt(),
                job.startedAt(),
                job.completedAt(),
                job.errorMessage(),
                job.traceId());
    }

    /** A job with what its run says. */
    private record JobWithRun<T>(T job, AgentRunFacts run) {}

    /**
     * The jobs with what their runs say, in the order in which a claim was offered them, then by job. The jobs and the
     * runs are read in two statements, each at its own moment. A job whose run was deleted in between is left out: the
     * job was deleted, for example by retention.
     */
    private <T> List<JobWithRun<T>> withRuns(
            long workspaceId, List<T> jobs, Function<T, UUID> runId, Function<T, UUID> id) {
        var facts = runs.facts(workspaceId, jobs.stream().map(runId).toList());
        return withRuns(jobs, facts, runId, id);
    }

    private static <T> List<JobWithRun<T>> withRuns(
            List<T> jobs, Map<UUID, AgentRunFacts> facts, Function<T, UUID> runId, Function<T, UUID> id) {
        return jobs.stream()
                .flatMap(job -> Optional.ofNullable(facts.get(runId.apply(job))).stream()
                        .map(run -> new JobWithRun<>(job, run)))
                .sorted(Comparator.comparing((JobWithRun<T> row) -> row.run().availableAt())
                        .thenComparing(row -> id.apply(row.job()), UUID_ORDER))
                .toList();
    }

    @Override
    public Map<UUID, Map<ReviewJobStatus, Long>> jobCounts(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        Map<UUID, Map<ReviewJobStatus, Long>> counts = new HashMap<>();
        runtime.jobCounts(workspaceId, reviewIds)
                .forEach(row -> counts.computeIfAbsent(row.reviewId(), ignored -> new EnumMap<>(ReviewJobStatus.class))
                        .put(row.status(), row.count()));
        for (var row : statistics.runCounts(workspaceId, reviewIds))
            counts.computeIfAbsent(row.review(), ignored -> new EnumMap<>(ReviewJobStatus.class))
                    .merge(ReviewJobStatus.valueOf(row.status()), row.total(), Long::sum);
        return counts;
    }

    @Override
    public Set<UUID> activeJobIds(long workspaceId, UUID reviewId) {
        var active = statistics.activeRunsOf(workspaceId, reviewId);
        if (!active.isEmpty()) return active;
        return jobs.findActiveId(reviewId, workspaceId, Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING))
                .map(Set::of)
                .orElseGet(Set::of);
    }

    @Override
    public Set<UUID> unsettledJobIds(long workspaceId, UUID reviewId) {
        return runtime.unsettledJobIds(workspaceId, reviewId);
    }

    @Override
    public ReviewUsageSnapshot usage(long workspaceId, UUID reviewId) {
        return summarizeUsage(attempts(workspaceId, Set.of(reviewId)).getOrDefault(reviewId, List.of()));
    }

    @Override
    public Map<UUID, ReviewUsageSnapshot> usageByReview(long workspaceId, Set<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        return attempts(workspaceId, reviewIds).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> summarizeUsage(entry.getValue())));
    }

    /**
     * Each review's attempts with their model calls, and its last claim even when it has no call. The
     * claims are read before the ledger: a call that commits between the two reads is then counted, and no attempt is
     * missing or listed twice. When a newer claim starts in between, the older one can stay as an attempt without calls.
     */
    private Map<UUID, List<ReviewUsageAttempt>> attempts(long workspaceId, Set<UUID> reviewIds) {
        var claims = currentClaims(workspaceId, reviewIds);
        var called = modelUsage.reviewUsage(workspaceId, reviewIds);
        var calledClaims = called.stream()
                .map(usage -> new ClaimedAttempt(usage.reviewId(), usage.sourceId(), usage.sourceAttempt()))
                .collect(Collectors.toSet());
        Map<UUID, List<ReviewUsageAttempt>> attempts = new HashMap<>();
        for (var usage : called)
            attempts.computeIfAbsent(usage.reviewId(), ignored -> new ArrayList<>())
                    .add(attempt(usage));
        for (var claim : claims) {
            if (calledClaims.contains(claim)) continue;
            attempts.computeIfAbsent(claim.reviewId(), ignored -> new ArrayList<>())
                    .add(withoutCalls(claim));
        }
        attempts.values().forEach(list -> list.sort(BY_JOB_AND_ATTEMPT));
        return attempts;
    }

    /**
     * The last claim of each review's current run, whether or not it called a model. Its attempt is numbered
     * as the ledger numbers a job's attempts.
     */
    private List<ClaimedAttempt> currentClaims(long workspaceId, Set<UUID> reviewIds) {
        var jobRuns = runtime.currentRuns(workspaceId, reviewIds.toArray(UUID[]::new));
        var facts =
                runs.facts(workspaceId, jobRuns.stream().map(RunOfJob::runId).toList());
        return jobRuns.stream()
                .flatMap(job -> Optional.ofNullable(facts.get(job.runId())).stream()
                        .filter(run ->
                                run.kind() == AgentRunKind.REVIEW && run.startedAt() != null && run.leaseEpoch() > 0)
                        .map(run -> new ClaimedAttempt(
                                job.reviewId(), job.jobId(), ReviewAttemptNumber.ofEpoch(run.leaseEpoch()))))
                .toList();
    }

    private record ClaimedAttempt(UUID reviewId, UUID jobId, int attempt) {}

    private static ReviewUsageAttempt attempt(ReviewCallUsage usage) {
        return new ReviewUsageAttempt(
                usage.sourceId(),
                usage.sourceAttempt(),
                usage.calls(),
                usage.inputTokens(),
                usage.outputTokens(),
                usage.reasoningTokens(),
                usage.cacheReadTokens(),
                usage.cacheWriteTokens(),
                usage.costUsd(),
                usage.pricingState(),
                usage.includesUpperBound());
    }

    private static final BigDecimal NO_COST = new BigDecimal("0.000000");

    private static ReviewUsageAttempt withoutCalls(ClaimedAttempt claim) {
        return new ReviewUsageAttempt(
                claim.jobId(), claim.attempt(), 0, 0, 0, 0, 0, 0, NO_COST, UsagePricingState.NO_CHARGE, false);
    }

    private static ReviewUsageSnapshot summarizeUsage(List<ReviewUsageAttempt> attempts) {
        boolean priced =
                attempts.stream().allMatch(a -> a.costUsd() != null && a.pricingState() != UsagePricingState.UNPRICED);
        BigDecimal cost = priced
                ? attempts.stream()
                        .map(a -> Objects.requireNonNull(a.costUsd()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                : null;
        return new ReviewUsageSnapshot(
                cost,
                priced,
                attempts.stream().mapToLong(ReviewUsageAttempt::calls).sum(),
                attempts.stream().mapToLong(ReviewUsageAttempt::inputTokens).sum(),
                attempts.stream().mapToLong(ReviewUsageAttempt::outputTokens).sum(),
                attempts);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The held runs and the jobs are read in two statements, each at its own moment. For a run that got or lost its
     * hold in between, one answer can count the job as waiting instead of held, or as held instead of waiting.
     */
    @Override
    public ReviewQueueSnapshot queue(long workspaceId, Instant asOf, int headLimit, Set<UUID> readableReviewIds) {
        if (headLimit < 0 || headLimit > 100) throw new IllegalArgumentException("Invalid queue head limit");
        var held = runs.queuedHeld(workspaceId, AgentRunHold.BUDGET);
        var totals = runtime.queueCounts(workspaceId, asOf, held);
        var readable = readableReviewIds.toArray(UUID[]::new);
        var active = statistics.activeRuns(workspaceId);
        long waiting = active.stream().filter(RunStatistics.Active::waiting).count();
        var visible = active.stream()
                .filter(r -> readableReviewIds.contains(r.review()))
                .toList();
        var oldest = visible.stream()
                .filter(RunStatistics.Active::waiting)
                .map(RunStatistics.Active::due)
                .filter(due -> !due.isAfter(asOf))
                .min(Comparator.naturalOrder())
                .orElse(null);
        var other = readable.length == 0 ? null : oldestWait(workspaceId, readable, held);
        if (other != null && (oldest == null || other.isBefore(oldest))) oldest = other;
        var head = headLimit == 0 || readable.length == 0
                ? List.<ReviewQueueJob>of()
                : head(workspaceId, readable, headLimit);
        var combined = Stream.concat(
                        head.stream(),
                        visible.stream()
                                .map(r -> new ReviewQueueJob(
                                        r.run(),
                                        r.review(),
                                        r.item(),
                                        r.waiting() ? ReviewJobStatus.QUEUED : ReviewJobStatus.RUNNING,
                                        false,
                                        r.since())))
                .sorted(Comparator.comparing(ReviewQueueJob::since).thenComparing(ReviewQueueJob::jobId, UUID_ORDER))
                .limit(headLimit)
                .toList();
        return new ReviewQueueSnapshot(
                asOf,
                totals.running() + active.size() - waiting,
                totals.waiting() + waiting,
                oldest,
                totals.held(),
                combined,
                totals.hour() + statistics.finishedRuns(workspaceId, asOf.minusSeconds(3600), asOf),
                totals.day() + statistics.finishedRuns(workspaceId, asOf.minusSeconds(86400), asOf));
    }

    /** When the longest waiting job of {@code reviewIds} became available. */
    private @Nullable Instant oldestWait(long workspaceId, UUID[] reviewIds, UUID[] held) {
        return runs.earliestAvailable(workspaceId, runtime.waitingRuns(workspaceId, reviewIds, held), 1).stream()
                .findFirst()
                .map(AgentRunFacts::availableAt)
                .orElse(null);
    }

    private List<ReviewQueueJob> head(long workspaceId, UUID[] reviewIds, int limit) {
        var first = runs.earliestAvailable(workspaceId, runtime.openRuns(workspaceId, reviewIds), limit).stream()
                .collect(Collectors.toMap(AgentRunFacts::runId, Function.identity()));
        if (first.isEmpty()) return List.of();
        return withRuns(
                        runtime.jobsOfRuns(workspaceId, first.keySet()),
                        first,
                        ReviewRuntimeRepository.QueuedJob::runId,
                        ReviewRuntimeRepository.QueuedJob::id)
                .stream()
                .limit(limit)
                .map(row -> new ReviewQueueJob(
                        row.job().id(),
                        row.job().reviewId(),
                        row.job().input().itemId(),
                        row.job().status(),
                        row.job().status() == ReviewJobStatus.QUEUED
                                && row.run().hold() == AgentRunHold.BUDGET,
                        row.run().availableAt()))
                .toList();
    }

    @Override
    public ReviewTimingSnapshot timing(long workspaceId, Instant from, Instant to, Instant longWaitThreshold) {
        if (!from.isBefore(to)) throw new IllegalArgumentException("The timing window is empty");
        var product = timingFacts;
        var timelines = product.window(workspaceId, from, to);
        var reviewIds = timelines.stream().map(fact -> fact.reviewId()).toList();
        var rows = withRuns(
                workspaceId,
                runtime.timingJobs(workspaceId, reviewIds),
                ReviewRuntimeRepository.TimingJob::runId,
                ReviewRuntimeRepository.TimingJob::id);
        var byReview = timelines.stream().collect(Collectors.toMap(fact -> fact.reviewId(), Function.identity()));
        var samples = new Samples();
        var total = new Parts();
        var finished = new Parts();
        long longWait = 0;
        boolean publicBreakdownKnown = true, finishedBreakdownKnown = true;
        for (var jobWithRun : rows) {
            var row = jobWithRun.job();
            var run = jobWithRun.run();
            if (row.status() == ReviewJobStatus.QUEUED
                    && run.hold() != AgentRunHold.BUDGET
                    && run.availableAt().isBefore(longWaitThreshold)) longWait++;
            var fact = Objects.requireNonNull(byReview.get(row.reviewId()));
            if (run.reviewAttempt() > 0) {
                // Requeue replaces these timestamps; the earlier intervals are not retained.
                if (fact.firstAutomaticPostedAt() != null && fact.publicCompletedAt() != null)
                    publicBreakdownKnown = false;
                if (fact.finished()) finishedBreakdownKnown = false;
                continue;
            }
            var start = row.startedAt();
            if (start == null) continue;
            var review = row.reviewId();
            samples.add("QUEUE", review, seconds(run.availableAt(), start));
            var publicAt = fact.publicCompletedAt();
            var end = row.completedAt();
            var execution = row.executionStartedAt();
            var measuredEnd = end == null ? publicAt : end;
            if (measuredEnd != null) {
                if (execution == null) samples.add("RUN_UNSPLIT", review, seconds(start, measuredEnd));
                else {
                    samples.add("PREPARATION", review, seconds(start, execution));
                    samples.add("MODEL", review, seconds(execution, measuredEnd));
                }
            }
            if (fact.firstAutomaticPostedAt() != null
                    && publicAt != null
                    && run.availableAt().isBefore(publicAt)) {
                total.add(Part.QUEUE, review, interval(run.availableAt(), start, publicAt));
                if (execution == null) total.add(Part.RUN_UNSPLIT, review, interval(start, end, publicAt));
                else {
                    total.add(Part.PREPARATION, review, interval(start, execution, publicAt));
                    total.add(Part.MODEL, review, interval(execution, end, publicAt));
                }
            }
            if (fact.finished() && end != null) {
                finished.add(Part.QUEUE, review, seconds(run.availableAt(), start));
                if (execution == null) finished.add(Part.RUN_UNSPLIT, review, seconds(start, end));
                else {
                    finished.add(Part.PREPARATION, review, seconds(start, execution));
                    finished.add(Part.MODEL, review, seconds(execution, end));
                }
            }
        }
        for (var row : statistics.runTimes(workspaceId, reviewIds)) {
            var waitingSince = row.waitingSince();
            if (waitingSince != null && waitingSince.isBefore(longWaitThreshold)) longWait++;
            var start = row.start();
            if (start == null) continue;
            var review = row.review();
            samples.add("QUEUE", review, seconds(row.queuedAt(), start));
            var model = row.modelMillis();
            if (model != null) samples.add("MODEL", review, model / 1000.0);
            // Parallel model calls can overlap. Their sum cannot partition wall time.
            var fact = Objects.requireNonNull(byReview.get(review));
            var published = fact.publicCompletedAt();
            if (fact.firstAutomaticPostedAt() != null
                    && published != null
                    && row.queuedAt().isBefore(published)) {
                total.add(Part.QUEUE, review, interval(row.queuedAt(), start, published));
                total.add(Part.RUN_UNSPLIT, review, interval(start, row.end(), published));
            }
            var end = row.end();
            if (fact.finished() && end != null) {
                finished.add(Part.QUEUE, review, seconds(row.queuedAt(), start));
                finished.add(Part.RUN_UNSPLIT, review, seconds(start, end));
            }
        }
        boolean posted = false, finishedPosted = false;
        for (var fact : timelines) {
            var review = fact.reviewId();
            Instant basis = fact.origin() == ReviewOrigin.EVENT ? fact.eventAt() : fact.createdAt();
            if (basis != null) {
                samples.add("ASKED", review, seconds(basis, fact.createdAt()));
                if (fact.firstAutomaticPostedAt() != null)
                    samples.add("TOTAL", review, seconds(basis, fact.firstAutomaticPostedAt()));
                if (fact.finished() && fact.completedAt() != null)
                    samples.add("FINISHED", review, seconds(basis, fact.completedAt()));
            }
            var publicAt = fact.publicCompletedAt();
            if (publicAt != null && fact.firstAutomaticPostedAt() != null) {
                double delay = seconds(publicAt, fact.firstAutomaticPostedAt());
                samples.add("POSTED", review, delay);
                total.add(Part.POSTED, review, delay);
                posted = true;
                if (fact.finished()) {
                    finished.add(Part.POSTED, review, delay);
                    finishedPosted = true;
                }
            }
            if (publicAt != null && fact.firstReadAt() != null)
                samples.add("READ", review, seconds(publicAt, fact.firstReadAt()));
        }
        var facts = product.facts(workspaceId, reviewIds, from, to);
        var afterMerge = facts.finishedAfterMerge();
        var startedByMerge = facts.finishedAfterMergeStartedByMerge();
        var cohorts = new ArrayList<>(samples.reviews.values());
        cohorts.add(afterMerge);
        cohorts.add(startedByMerge);
        long mergeRemainder = LongStream.of(
                        smallestRemainder(afterMerge, cohorts), smallestRemainder(startedByMerge, cohorts))
                .filter(count -> count > 0)
                .min()
                .orElse(0);
        var totalMeasured = samples.reviews("TOTAL");
        var finishedMeasured = samples.reviews("FINISHED");
        var totalAsked = facts.askedReviews();
        var finishedAsked = facts.finishedAskedReviews();
        var totalCohort = total.cohort(totalMeasured, totalAsked);
        var finishedCohort = finished.cohort(finishedMeasured, finishedAsked);
        // Compare the parts review by review. The same review has the same time until asked in both sets.
        long differingShareReviews = Stream.concat(totalCohort.stream(), finishedCohort.stream())
                .distinct()
                .filter(review -> !totalCohort.contains(review)
                        || !finishedCohort.contains(review)
                        || totalAsked.contains(review) != finishedAsked.contains(review)
                        || !total.durations(review).equals(finished.durations(review)))
                .count();
        return new ReviewTimingSnapshot(
                samples.stages(cohorts),
                publicBreakdownKnown ? total.sums(facts.asked(), totalAsked, posted, totalMeasured) : null,
                finishedBreakdownKnown
                        ? finished.sums(facts.finishedAsked(), finishedAsked, finishedPosted, finishedMeasured)
                        : null,
                differingShareReviews,
                longWait,
                afterMerge.size(),
                startedByMerge.size(),
                mergeRemainder,
                facts.feedbackWithheldAsMerged(),
                facts.feedbackWithheldAsMergedReviews());
    }

    /** The measurements of each stage and the reviews they come from. */
    private static final class Samples {
        private final Map<String, List<Double>> values = new HashMap<>();
        private final Map<String, Set<UUID>> reviews = new HashMap<>();

        void add(String stage, UUID review, double seconds) {
            values.computeIfAbsent(stage, key -> new ArrayList<>()).add(seconds);
            reviews.computeIfAbsent(stage, key -> new HashSet<>()).add(review);
        }

        Set<UUID> reviews(String stage) {
            return reviews.getOrDefault(stage, Set.of());
        }

        Map<String, ReviewTimingStage> stages(Collection<Set<UUID>> cohorts) {
            var stages = new HashMap<String, ReviewTimingStage>();
            for (var entry : values.entrySet()) {
                var sorted = entry.getValue().stream().sorted().toList();
                var cohort = reviews(entry.getKey());
                stages.put(
                        entry.getKey(),
                        new ReviewTimingStage(
                                sorted.size(),
                                cohort.size(),
                                smallestRemainder(cohort, cohorts),
                                quantile(sorted, 0.5),
                                quantile(sorted, 0.9)));
            }
            return stages;
        }
    }

    /** A difference describes a cohort only when every review of the smaller set belongs to the larger one. */
    private static long smallestRemainder(Set<UUID> total, Collection<Set<UUID>> parts) {
        return parts.stream()
                .filter(part -> !part.isEmpty() && part.size() < total.size() && total.containsAll(part))
                .mapToLong(part -> total.size() - part.size())
                .min()
                .orElse(0);
    }

    private enum Part {
        QUEUE,
        PREPARATION,
        MODEL,
        RUN_UNSPLIT,
        POSTED
    }

    /** The time of each part of a set of reviews, and the reviews that each part holds time of. */
    private static final class Parts {
        private final Map<UUID, Map<Part, Double>> byReview = new HashMap<>();

        void add(Part part, UUID review, double value) {
            var durations = byReview.computeIfAbsent(review, key -> new EnumMap<>(Part.class));
            if (value > 0) durations.merge(part, value, Double::sum);
        }

        Map<Part, Double> durations(UUID review) {
            return byReview.getOrDefault(review, Map.of());
        }

        Set<UUID> cohort(Set<UUID> measured, Set<UUID> asked) {
            var cohort = new HashSet<>(byReview.keySet());
            cohort.addAll(measured);
            cohort.addAll(asked);
            return cohort;
        }

        ReviewTimingSums sums(double asked, Set<UUID> askedReviews, boolean posted, Set<UUID> measured) {
            var seconds = new EnumMap<Part, Double>(Part.class);
            var reviews = new EnumMap<Part, Set<UUID>>(Part.class);
            byReview.forEach((review, durations) -> durations.forEach((part, value) -> {
                seconds.merge(part, value, Double::sum);
                reviews.computeIfAbsent(part, key -> new HashSet<>()).add(review);
            }));
            var parts = new ArrayList<>(reviews.values());
            if (!askedReviews.isEmpty()) parts.add(askedReviews);
            var all = new HashSet<UUID>();
            parts.forEach(all::addAll);
            var cohorts = new ArrayList<>(parts);
            cohorts.add(all);
            cohorts.add(measured);
            long fewest = LongStream.concat(
                            parts.stream().mapToLong(Set::size),
                            cohorts.stream().mapToLong(cohort -> smallestRemainder(cohort, cohorts)))
                    .filter(count -> count > 0)
                    .min()
                    .orElse(0);
            return new ReviewTimingSums(
                    asked,
                    seconds.getOrDefault(Part.QUEUE, 0d),
                    seconds.getOrDefault(Part.PREPARATION, 0d),
                    seconds.getOrDefault(Part.MODEL, 0d),
                    seconds.getOrDefault(Part.RUN_UNSPLIT, 0d),
                    posted ? seconds.getOrDefault(Part.POSTED, 0d) : null,
                    fewest);
        }
    }

    private static double interval(Instant start, @Nullable Instant end, Instant cutoff) {
        if (!start.isBefore(cutoff)) return 0;
        return seconds(start, end == null || end.isAfter(cutoff) ? cutoff : end);
    }

    private static double seconds(Instant from, Instant to) {
        var elapsed = Duration.between(from, to);
        return Math.max(0, elapsed.getSeconds() + elapsed.getNano() / 1_000_000_000d);
    }

    private static double quantile(List<Double> sorted, double p) {
        double index = (sorted.size() - 1) * p;
        int lower = (int) Math.floor(index);
        int upper = (int) Math.ceil(index);
        return sorted.get(lower) + (sorted.get(upper) - sorted.get(lower)) * (index - lower);
    }
}
