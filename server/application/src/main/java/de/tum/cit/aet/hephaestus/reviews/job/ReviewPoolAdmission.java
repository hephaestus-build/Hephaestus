package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.RunAdmission;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewHoldReason;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reserves session slots for the next measuring review. The review can use the pool's free slots even when its open
 * practices need several waves. While the pool is busy, congestion and the newest start can also hold admission.
 *
 * <p>The dispatch asks this in the claim's order, so the workspace with the fewest leased runs goes first, and a held
 * review gets no sandbox. The claim asks it again under the pool's lock, so two servers never admit past the rule.
 *
 * <p>A review without an open practice only seals. It makes no measuring call, so no pool holds it and it takes no
 * pool's place.
 */
@Component
@ConditionalOnAgentRuntime
public class ReviewPoolAdmission implements RunAdmission {
    private static final Logger log = LoggerFactory.getLogger(ReviewPoolAdmission.class);

    static final String SESSION_LIMIT = "reviewSessionLimit";

    private final ReviewJobRepository jobs;
    private final RunModelPools pools;
    private final RunModelAdmission models;
    private final ReviewAssignmentProgress progress;
    private final ReviewJobAssignments assignments;
    private final AgentRuns runs;
    private final Workspaces workspaces;
    private final ReviewSourceHold sourceHold;
    private final MeterRegistry meters;
    private final Map<Held, AtomicLong> held = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> startingAge = new ConcurrentHashMap<>();

    /** A held count's series: the pool's label and the reason. */
    private record Held(String pool, ReviewHoldReason reason) {}

    /** A pool that a pass asked, by its id, and why it held a review. */
    private record PoolRefusal(long pool, ReviewHoldReason reason) {}

    public ReviewPoolAdmission(
            ReviewJobRepository jobs,
            RunModelPools pools,
            RunModelAdmission models,
            ReviewAssignmentProgress progress,
            ReviewJobAssignments assignments,
            AgentRuns runs,
            Workspaces workspaces,
            ReviewSourceHold sourceHold,
            MeterRegistry meters) {
        this.jobs = jobs;
        this.pools = pools;
        this.models = models;
        this.progress = progress;
        this.assignments = assignments;
        this.runs = runs;
        this.workspaces = workspaces;
        this.sourceHold = sourceHold;
        this.meters = meters;
    }

    @Override
    public Pass pass(Set<AgentRunKind> kinds) {
        return new ReviewPass(kinds);
    }

    /** One dispatch pass: what it has read, and the place it gave or held for each pool. */
    private final class ReviewPass implements Pass {
        private final Set<AgentRunKind> kinds;
        /** Each pool that this pass asked, and why it refuses, or empty while it can still admit one. */
        private final Map<Long, Optional<ReviewHoldReason>> decided = new HashMap<>();

        private final Map<PoolRefusal, Long> holding = new HashMap<>();
        private final Map<Long, Long> reservedSeconds = new HashMap<>();
        private final Map<UUID, @Nullable Long> poolOfRun = new HashMap<>();
        private final Set<UUID> onlySeals = new HashSet<>();
        private final Map<ModelTarget, Long> poolOfModel = new HashMap<>();

        ReviewPass(Set<AgentRunKind> kinds) {
            this.kinds = kinds;
            if (!kinds.contains(AgentRunKind.REVIEW)) return;
            // A review whose sandbox started but has not claimed its run yet already took its pool's place.
            for (var model : measuring(jobs.findStartingModels())) {
                Long pool = poolOf(model);
                if (pool == null) continue;
                decided.put(pool, Optional.of(ReviewHoldReason.STARTING));
                reservedSeconds.merge(pool, model.getReservedSeconds(), Math::max);
            }
        }

        @Override
        public void read(List<AgentRuns.DueRun> page) {
            List<UUID> unread = page.stream()
                    .filter(due -> due.kind() == AgentRunKind.REVIEW)
                    .map(due -> due.run().id())
                    .filter(run -> !poolOfRun.containsKey(run))
                    .toList();
            if (unread.isEmpty()) return;
            unread.forEach(run -> poolOfRun.put(run, null));
            var queued = jobs.findQueuedModels(unread);
            queued.forEach(model -> onlySeals.add(model.getRunId()));
            for (var model : measuring(queued)) {
                onlySeals.remove(model.getRunId());
                poolOfRun.put(model.getRunId(), poolOf(model));
            }
        }

        @Override
        public boolean admits(AgentRuns.DueRun due) {
            if (due.kind() == AgentRunKind.REVIEW_COMPOSE) return !heldForSource(due);
            if (due.kind() != AgentRunKind.REVIEW) return true;
            if (!poolOfRun.containsKey(due.run().id())) read(List.of(due));
            if (onlySeals.contains(due.run().id())) return !heldForSource(due);
            Long pool = poolOfRun.get(due.run().id());
            // Programs need no pool. The claim itself refuses an unreadable snapshot.
            if (pool == null) return !heldForSource(due);
            // One admission for each pool in a pass: the next one waits until the first shows its load.
            var refusal =
                    decided.computeIfAbsent(pool, key -> Optional.ofNullable(ReviewPoolAdmission.this.refusal(key)));
            if (refusal.isEmpty()) {
                // Asked last, so a review that the pool refuses asks no tool.
                if (heldForSource(due)) return false;
                decided.put(pool, Optional.of(ReviewHoldReason.ADMITTED));
                return true;
            }
            holding.merge(new PoolRefusal(pool, refusal.get()), 1L, Long::sum);
            return false;
        }

        /** A review whose source cannot be asked gets its sandbox: its claim decides with its own reason. */
        private boolean heldForSource(AgentRuns.DueRun due) {
            try {
                return sourceHold.hold(due.run());
            } catch (RuntimeException failure) {
                log.warn(
                        "The source of a due review could not be asked: runId={}, workspaceId={}, errorType={}",
                        due.run().id(),
                        due.run().workspaceId(),
                        failure.getClass().getName());
                return false;
            }
        }

        @Override
        public void ended() {
            if (!kinds.contains(AgentRunKind.REVIEW)) return;
            // The pools of workspace models share one label, so their counts add up and their oldest age counts.
            Map<Long, String> labels = new HashMap<>();
            Map<Held, Long> counts = new HashMap<>();
            holding.forEach((key, count) -> counts.merge(
                    new Held(labels.computeIfAbsent(key.pool(), pools::poolLabel), key.reason()), count, Long::sum));
            held.forEach((key, gauge) -> gauge.set(counts.getOrDefault(key, 0L)));
            counts.forEach((key, count) -> heldGauge(key).set(count));
            Map<String, Long> ages = new HashMap<>();
            reservedSeconds.forEach(
                    (pool, age) -> ages.merge(labels.computeIfAbsent(pool, pools::poolLabel), age, Math::max));
            startingAge.forEach((label, gauge) -> gauge.set(ages.getOrDefault(label, 0L)));
            ages.forEach((label, age) -> ageGauge(label).set(age));
        }

        private @Nullable Long poolOf(ReviewJobRepository.QueuedModel frozen) {
            return frozenPool(frozen, poolOfModel);
        }
    }

    /** The queued reviews whose next attempt measures: each of them has an open practice. */
    private <T extends ReviewJobRepository.QueuedModel> List<T> measuring(List<T> queued) {
        if (queued.isEmpty()) return queued;
        var ended = progress.endedPracticeCounts(
                queued.stream().map(ReviewJobRepository.QueuedModel::getJobId).toList());
        return queued.stream()
                .filter(model -> !nothingOpen(model, ended.getOrDefault(model.getJobId(), 0)))
                .toList();
    }

    /** What the claim asks {@link ReviewJobAssignments#nothingOpen} again; only a capture that needs it is read here. */
    private boolean nothingOpen(ReviewJobRepository.QueuedModel model, int ended) {
        if (remaining(model.getPractices(), ended) == 0) return true;
        if (!model.getInapplicable()) return false;
        try {
            return jobs.findById(model.getJobId())
                    .map(job -> assignments.nothingOpen(job, assignments.load(job)))
                    .orElse(false);
        } catch (RuntimeException failure) {
            // The claim refuses unreadable assignments with its own reason, once the pool has room.
            log.warn(
                    "The open practices of a queued review could not be read: jobId={}, errorType={}",
                    model.getJobId(),
                    failure.getClass().getName());
            return false;
        }
    }

    /** The pool of the model that a job froze, or null when the snapshot cannot name one. */
    private @Nullable Long frozenPool(ReviewJobRepository.QueuedModel frozen, Map<ModelTarget, Long> poolOfModel) {
        if (!Objects.equals(frozen.getSchemaVersion(), models.schemaVersion())) return null;
        try {
            String scope = frozen.getConnectionScope();
            var model = new ModelTarget(
                    scope == null ? null : UsageFundingSource.valueOf(scope),
                    frozen.getConnectionId(),
                    frozen.getModelId(),
                    frozen.getWorkspaceId());
            Long known = poolOfModel.get(model);
            if (known != null) return known;
            long pool = pools.poolFor(model);
            poolOfModel.put(model, pool);
            return pool;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /** {@link ReviewDispatchHoldsAdapter#heldByReason}. */
    Map<ReviewHoldReason, Long> heldByReason(long workspaceId) {
        return Map.copyOf(holds(workspaceId).held());
    }

    /** {@link ReviewDispatchHoldsAdapter#oldestStartingHold}. */
    Optional<Duration> oldestStartingHold(long workspaceId) {
        Long seconds = holds(workspaceId).oldestStartingSeconds();
        return seconds == null ? Optional.empty() : Optional.of(Duration.ofSeconds(seconds));
    }

    private record WorkspaceHolds(
            Map<ReviewHoldReason, Long> held, @Nullable Long oldestStartingSeconds) {}

    /**
     * A dispatch pass's rule for one workspace's due reviews, read from the rows now, without the pass's order. A pool
     * that would admit a review takes one in each pass, so its reviews count as {@code ADMITTED}: they wait for their
     * turn. A review whose own sandbox started is not held, and a snapshot without a pool is the claim's to refuse. No
     * pool holds a review that only seals.
     */
    private WorkspaceHolds holds(long workspaceId) {
        Map<ReviewHoldReason, Long> held = new EnumMap<>(ReviewHoldReason.class);
        // The dispatch serves active workspaces only; the workspace module owns that state.
        if (workspaces.find(workspaceId).filter(WorkspaceFacts::active).isEmpty())
            return new WorkspaceHolds(held, null);
        var due = measuring(jobs.findDueModels(workspaceId));
        if (due.isEmpty()) return new WorkspaceHolds(held, null);
        Map<ModelTarget, Long> poolOfModel = new HashMap<>();
        Map<Long, Long> starting = new HashMap<>();
        for (var model : measuring(jobs.findStartingModels())) {
            Long pool = frozenPool(model, poolOfModel);
            if (pool != null) starting.merge(pool, model.getReservedSeconds(), Math::max);
        }
        Map<Long, PoolState> states = new HashMap<>();
        Long oldest = null;
        for (var model : due) {
            Long pool = frozenPool(model, poolOfModel);
            if (pool == null) continue;
            Long reserved = starting.get(pool);
            ReviewHoldReason reason;
            if (reserved != null) {
                reason = ReviewHoldReason.STARTING;
                oldest = oldest == null ? reserved : Math.max(oldest, reserved);
            } else {
                var state = states.computeIfAbsent(pool, this::poolState);
                var refusal = refusal(pool, state.load(), state.free());
                reason = refusal == null ? ReviewHoldReason.ADMITTED : refusal;
            }
            held.merge(reason, 1L, Long::sum);
        }
        return new WorkspaceHolds(held, oldest);
    }

    /** A pool's running measurements and the sessions they leave free. */
    private record PoolState(List<ReviewJobRepository.PoolLoad> load, long free) {}

    private PoolState poolState(long poolId) {
        var load = jobs.poolLoad(poolId);
        var ended = progress.endedPracticeCounts(runningIds(load));
        return new PoolState(load, room(load) - reserved(load, ended));
    }

    record Claim(long poolId, int sessionLimit) {
        boolean admitted() {
            return sessionLimit > 0;
        }
    }

    /** Rechecks dispatch's decision for a job with an open practice while holding the pool's admission lock. */
    Claim claim(ModelTarget model, ReviewJob job, AgentRunFence fence) {
        long poolId = pools.poolFor(model);
        pools.lockAdmission(poolId);
        var load = jobs.poolLoad(poolId);
        var jobIds = new ArrayList<>(runningIds(load));
        jobIds.add(job.getId());
        var ended = progress.endedPracticeCounts(jobIds);
        int practices = remaining(originalWidth(job), ended.getOrDefault(job.getId(), 0));
        long free = room(load) - reserved(load, ended);
        int limit = refusal(poolId, load, free) == null ? sessionLimit(practices, free) : 0;
        if (job.getAdmittedAt() != null && limit > 0 && limit >= free && hasEarlierFirstMeasurement(poolId, fence)) {
            // Keep room for the earlier first measurement even if its sandbox has not started.
            limit = free > 1 ? sessionLimit(practices, free - 1) : 0;
        }
        return new Claim(poolId, limit);
    }

    private boolean hasEarlierFirstMeasurement(long poolId, AgentRunFence fence) {
        var active = workspaces.active().stream().map(WorkspaceFacts::id).toList();
        return !active.isEmpty()
                && jobs.hasEarlierFirstMeasurement(
                        fence.runId(),
                        fence.workspaceId(),
                        poolId,
                        models.schemaVersion(),
                        runs.capacity().bandAging().toSeconds(),
                        active);
    }

    String poolLabel(long poolId) {
        return pools.poolLabel(poolId);
    }

    /** The same rule serves dispatch and the claim that holds the pool lock: null when the pool admits the review. */
    private @Nullable ReviewHoldReason refusal(long poolId) {
        var state = poolState(poolId);
        return refusal(poolId, state.load(), state.free());
    }

    private @Nullable ReviewHoldReason refusal(long poolId, List<ReviewJobRepository.PoolLoad> load, long free) {
        if (load.isEmpty() || load.getFirst().getJobId() == null) return null;
        if (free <= 0) return ReviewHoldReason.FULL;
        if (pools.congested(poolId)) return ReviewHoldReason.CONGESTED;
        Instant startAllowedBy = Instant.now().minus(pools.admissionSpacing());
        for (var measurement : load) {
            Instant started = measurement.getStartedAt();
            if (started != null && !started.isBefore(startAllowedBy)) return ReviewHoldReason.SPACING;
        }
        return null;
    }

    private static int remaining(int practices, int ended) {
        return Math.max(0, practices - ended);
    }

    private static int originalWidth(ReviewJob job) {
        return Math.max(1, job.getInput().assignments().size());
    }

    private static List<UUID> runningIds(List<ReviewJobRepository.PoolLoad> load) {
        return load.stream()
                .map(ReviewJobRepository.PoolLoad::getJobId)
                .filter(Objects::nonNull)
                .toList();
    }

    private static long reserved(List<ReviewJobRepository.PoolLoad> load, Map<UUID, Integer> ended) {
        long slots = 0;
        for (var measurement : load) {
            UUID id = measurement.getJobId();
            if (id == null) continue;
            int open = remaining(measurement.getPractices(), ended.getOrDefault(id, 0));
            Integer limit = measurement.getSessionLimit();
            slots += limit == null ? open : Math.min(open, limit);
        }
        return slots;
    }

    /**
     * The calls that measurements may hold in the pool now: its learned limit, capped by its maximum, less the calls kept
     * for interactive work. A pool that is gone holds nothing back: the claim refuses the review with its own reason.
     */
    private int room(List<ReviewJobRepository.PoolLoad> load) {
        if (load.isEmpty()) return Integer.MAX_VALUE;
        var pool = load.getFirst();
        return pools.measurementRoom(pool.getLearnedLimit(), pool.getMaxConcurrentCalls());
    }

    static int sessionLimit(int practices, long free) {
        return (int) Math.max(1, Math.min(practices, free));
    }

    private AtomicLong heldGauge(Held key) {
        return held.computeIfAbsent(key, ignored -> {
            var count = new AtomicLong();
            meters.gauge(
                    AgentMetrics.AGENT_REVIEW_POOL_HELD,
                    List.of(
                            Tag.of("pool", key.pool()),
                            Tag.of("reason", key.reason().name().toLowerCase(Locale.ROOT))),
                    count);
            return count;
        });
    }

    private AtomicLong ageGauge(String label) {
        return startingAge.computeIfAbsent(label, key -> {
            var age = new AtomicLong();
            meters.gauge(AgentMetrics.AGENT_REVIEW_POOL_STARTING_AGE_SECONDS, List.of(Tag.of("pool", key)), age);
            return age;
        });
    }
}
