package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one lease model of agent work: enqueue, claim, renew, requeue, end and cancel. Every method joins the caller's
 * transaction, so the domain row and its run move together or not at all.
 */
@Service
@NamedInterface(name = "runs", propagate = false)
public class AgentRuns {

    @Transactional(readOnly = true)
    public boolean hasOverviewRuns(long workspaceId) {
        return runs.hasOverviewRuns(workspaceId);
    }

    @Transactional(readOnly = true)
    public MentoringActivityDTO mentoring(long workspaceId, Instant start, Instant end) {
        var active = runs.activeMentoring(workspaceId).stream()
                .map(row -> new MentoringActivityDTO.Active(
                        row.getOperation(),
                        row.getState(),
                        row.getSince(),
                        row.getHold(),
                        row.getAttempt(),
                        row.getModels(),
                        row.getTokens(),
                        row.getParticipant(),
                        row.getCost()))
                .toList();
        var days = runs.runDays(workspaceId, start, end).stream()
                .map(row -> new MentoringActivityDTO.RunDay(
                        row.getDay(),
                        row.getOperation(),
                        row.getOutcome(),
                        row.getState(),
                        row.getAmount(),
                        row.getRetried(),
                        row.getWaiting(),
                        row.getElapsed(),
                        row.getCompletionSeconds()))
                .toList();
        long turns = days.stream()
                .filter(day -> day.operation().equals("TURN"))
                .mapToLong(MentoringActivityDTO.RunDay::amount)
                .sum();
        var tests = runs.practiceTests(workspaceId, start, end);
        return new MentoringActivityDTO(
                runs.databaseClock(),
                turns,
                active,
                days,
                capacity.turns(),
                turns == 0 ? 0L : runs.knownParticipants(workspaceId, start, end),
                tests.stream()
                        .filter(row -> row.getDay() == null && row.getAmount() > 0)
                        .map(row -> new MentoringActivityDTO.Calibration(
                                row.getPractices(),
                                row.getVersions(),
                                row.getSavedCases(),
                                row.getComparisons(),
                                row.getQueued(),
                                row.getRunning(),
                                row.getComplete(),
                                row.getPartial(),
                                row.getFailed(),
                                row.getCancelled()))
                        .findFirst()
                        .orElse(null),
                tests.stream()
                        .filter(row -> row.getDay() != null)
                        .map(row -> new MentoringActivityDTO.TestDay(
                                row.getDay(),
                                row.getAmount(),
                                row.getQueued(),
                                row.getRunning(),
                                row.getComplete(),
                                row.getFailed(),
                                row.getCancelled(),
                                row.getPartial()))
                        .toList());
    }

    private static final Logger log = LoggerFactory.getLogger(AgentRuns.class);

    /**
     * How long no claim takes a deferred run ({@link #defer}). It does not grow: the runs that wait for one pool would
     * then try it at different rates, and the newest would take its room first.
     */
    static final Duration DEFER_WAIT = Duration.ofSeconds(5);

    /** The longest wait before a requeued run is offered again. */
    static final Duration BACKOFF_CAP = Duration.ofMinutes(15);

    private static final long BACKOFF_OFFSET_SECONDS = 15;
    private static final double BACKOFF_JITTER = 0.10;

    /** A claim waits for seconds when the fleet is idle and for an hour when it is behind; the default has no tail. */
    private static final Duration[] CLAIM_WAIT_BOUNDS = {
        Duration.ofSeconds(1),
        Duration.ofSeconds(5),
        Duration.ofSeconds(30),
        Duration.ofMinutes(1),
        Duration.ofMinutes(5),
        Duration.ofMinutes(15),
        Duration.ofHours(1)
    };

    private final AgentRunRepository runs;
    private final AgentCapacityProperties capacity;
    private final MeterRegistry meters;
    private final AuthorityGenerations generations;
    private final Members members;
    private final AgentRunTiming timing;
    private final List<AgentRunHandler> handlers;

    private @Nullable EvaluationObservations evaluation;

    private @Nullable AccountGenerations accounts;
    private @Nullable Removals removals;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    /** Only the server role has accounts. Without them, no run that carries an account stamp is claimed. */
    @Autowired(required = false)
    void readAccountGenerations(AccountGenerations generations, Removals removals) {
        accounts = generations;
        this.removals = removals;
    }

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * @param handlers resolved on first use, because each handler writes its runs through this bean; a write of a
     *     server run asks its handler whether the owner lock is held
     */
    AgentRuns(
            AgentRunRepository runs,
            AgentCapacityProperties capacity,
            MeterRegistry meters,
            AuthorityGenerations generations,
            Members members,
            AgentRunTiming timing,
            @Lazy List<AgentRunHandler> handlers) {
        this.runs = runs;
        this.capacity = capacity;
        this.meters = meters;
        this.generations = generations;
        this.members = members;
        this.timing = timing;
        this.handlers = handlers;
        // Registered at start, so a percentile over a band that has had no claim yet reads a series.
        for (AgentRunKind kind : AgentRunKind.values())
            for (AgentRunBand band : AgentRunBand.values()) claimWait(kind, tag(band));
        for (AgentRunKind kind : AgentRunKind.values())
            for (Deferral reason : Deferral.values()) deferred(tag(kind), reason);
    }

    /** The capacity numbers that leases and their kinds' attempt budgets follow. */
    public AgentCapacityProperties capacity() {
        return capacity;
    }

    /** The in-flight review work of the single server, including feedback composition. */
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Single-server shutdown counts leased reviews across workspaces")
    public int leasedReviews() {
        return runs.countLeased(AgentRunKind.REVIEW.name()) + runs.countLeased(AgentRunKind.REVIEW_COMPOSE.name());
    }

    /**
     * Queues an instance report draft with a deadline that bounds its queue wait and every claim. It belongs to no
     * workspace, so it carries no workspace authority: its stamp is generation 0, and no boundary rechecks it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef enqueueReportDraft(String subject, Duration executionWindow) {
        return insert(
                AgentRunRef.INSTANCE_SCOPE,
                AgentRunKind.DRAFT_REPORT,
                AgentRunBand.BACKGROUND,
                subject,
                new AuthorizationStamp(0),
                0,
                0,
                null,
                Duration.ZERO,
                executionWindow,
                null);
    }

    /**
     * Queues a new run of a subject. Claimers hear of it after the transaction commits. The run carries the workspace's
     * authorization generation as the caller's transaction reads it now ({@link AuthorityGenerations#stamp}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef enqueue(
            long workspaceId,
            AgentRunKind kind,
            AgentRunBand band,
            String concurrencyKey,
            @Nullable Duration startWithin) {
        return insert(
                workspaceId,
                kind,
                band,
                concurrencyKey,
                generations.stamp(workspaceId),
                0,
                0,
                startWithin,
                Duration.ZERO,
                null,
                null);
    }

    /**
     * Queues a run that the server holds: an answer or feedback. For an account answer the caller holds the
     * person's write fence ({@link Removals#holdForAccount}) before it locks its domain row. This method checks
     * the hold again before it writes. The owner calls {@link
     * #claimServer} for it when the run is next in the owner's order. Its deadline bounds the whole work, across every
     * claim and requeue. No sandbox is offered it, so no claimer is woken.
     *
     * <p>A workspace run carries the workspace's generation as the caller's transaction reads it now. An account run has
     * no workspace, and carries the account generation that the owner's admission read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef enqueueServer(
            RunScope scope, AgentRunKind kind, AgentRunBand band, String concurrencyKey, Instant deadline) {
        var run = switch (scope) {
            case RunScope.Workspace(long workspaceId) ->
                new AgentRun(
                        UUID.randomUUID(),
                        workspaceId,
                        null,
                        kind,
                        band,
                        concurrencyKey,
                        generations.stamp(workspaceId),
                        runs.databaseClock(),
                        deadline);
            case RunScope.Account account -> {
                if (kind != AgentRunKind.ANSWER)
                    throw new IllegalArgumentException("Only an answer runs for an account, not " + kind);
                if (removals == null || !removals.holdForAccount(account.accountId(), Removals.AccountWrite.RECORD))
                    throw new IllegalStateException("The account cannot accept a new answer");
                yield new AgentRun(
                        UUID.randomUUID(),
                        AgentRunRef.INSTANCE_SCOPE,
                        account.accountId(),
                        kind,
                        band,
                        concurrencyKey,
                        new AuthorizationStamp(null, account.accountGeneration()),
                        runs.databaseClock(),
                        deadline);
            }
        };
        runs.save(run);
        return run.ref();
    }

    /**
     * Leases exactly this server run, or none: it must be queued, due, not deferred, before its deadline, outside a
     * database migration, and no other run of its subject may be leased. The claim takes the next epoch. The lease
     * never passes the run's deadline.
     *
     * <p>The owner orders the runs of a subject: it holds the owner lock and claims only the head. A claim of a second
     * run while another of the subject leases in a concurrent transaction fails on the unique index of the leased
     * subject, and rolls the caller back.
     *
     * <p>No run in a workspace is leased unless {@link Members} lets its work go on now for the person whom it serves,
     * and no account run while its stamp names an account that left active or lost a link. The run stays queued for its
     * owner. The check takes no lock, and it comes before the claim locks the run, so it stays out of the
     * owner-then-run order. A change that commits after the check meets the run at its next boundary ({@link
     * AgentRunAuthority}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentRunLease> claimServer(AgentRunRef run) {
        if (runs.findServerStamp(run.id(), run.workspaceId())
                .filter(stamped -> authorityHolds(run, stamped))
                .isEmpty()) return Optional.empty();
        return runs.claimServer(
                        run.id(),
                        run.workspaceId(),
                        capacity.leaseTtl().toSeconds(),
                        capacity.turnLeaseTtl().toSeconds())
                .map(this::leased);
    }

    /** As {@link AgentRunAuthority} rechecks it, but a run whose workspace is paused or closing waits in the queue. */
    private boolean authorityHolds(AgentRunRef run, AgentRunRepository.ServerStamp stamped) {
        AgentRunHandler handler = handler(stamped.getKind());
        Long requested = stamped.getStamp().account();
        if (requested == null)
            return handler instanceof WorkspaceRunHandler owner
                    && owner.work(run)
                            .map(members::mayServe)
                            .filter(ServingAnswer.Go.class::isInstance)
                            .isPresent();
        Long account = stamped.getAccountId();
        OptionalLong current = account != null && accounts != null ? accounts.active(account) : OptionalLong.empty();
        return current.isPresent() && current.getAsLong() == requested;
    }

    /**
     * Queues the run that continues work whose earlier run ended. Its epochs go on from {@code lastEpoch}, so the
     * claims of a piece of work keep distinct numbers across its runs. A charged continuation spends one attempt more
     * than the ended run had spent: it is a retry of the same work, so the work's retry limit bounds how often it
     * continues. A free one continues work that a cause outside it stopped, such as a provider outage. Every
     * continuation keeps the ended run's authorization stamp: it is the same work, under the same authority.
     *
     * @param startWithin how long the successor may wait for its first claim; null keeps the ended run's bound
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef continueAfter(
            AgentRunRef ended,
            int lastEpoch,
            Charge charge,
            Duration delay,
            @Nullable Duration executionWindow,
            @Nullable Duration startWithin) {
        AgentRun previous = ended(ended);
        return insert(
                previous.getWorkspaceId(),
                previous.getKind(),
                previous.getBand(),
                previous.getConcurrencyKey(),
                previous.getAuthorizationStamp(),
                Math.max(lastEpoch, previous.getLeaseEpoch()),
                previous.getAttempt() + AgentRunLife.spent(charge),
                startWithin(previous, startWithin),
                delay,
                executionWindow,
                null);
    }

    /**
     * Queues the next step of work whose earlier run ended, as a run of another kind: a review's composition after its
     * measurement. Its epochs go on from {@code lastEpoch}, as a continuation's do. It is no retry, so it spends no
     * attempt: the work's attempts count across both steps.
     *
     * @param startWithin how long the run may wait for its first claim; null for no bound
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef continueAs(
            AgentRunRef ended,
            int lastEpoch,
            AgentRunKind kind,
            @Nullable Duration executionWindow,
            @Nullable Duration startWithin) {
        AgentRun previous = ended(ended);
        if (previous.getKind() == kind) throw new IllegalArgumentException("A run of the same kind continues it");
        return insert(
                previous.getWorkspaceId(),
                kind,
                previous.getBand(),
                previous.getConcurrencyKey(),
                previous.getAuthorizationStamp(),
                Math.max(lastEpoch, previous.getLeaseEpoch()),
                previous.getAttempt(),
                startWithin,
                Duration.ZERO,
                executionWindow,
                null);
    }

    /**
     * Queues completed work again because something asks for it now, such as the repair of a review's delivered
     * feedback. It continues the ended run's epochs as a continuation does, and spends an attempt when it resumes a run of
     * the same kind. Unlike a continuation it is new work: it carries the authorization stamp of now.
     *
     * @param startWithin how long the run may wait for its first claim; null keeps the bound of an ended run of the same
     *     kind, and sets none for another kind
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef resume(
            AgentRunRef ended,
            int lastEpoch,
            AgentRunKind kind,
            @Nullable Duration executionWindow,
            @Nullable Duration startWithin) {
        AgentRun previous = ended(ended);
        boolean again = previous.getKind() == kind;
        return insert(
                previous.getWorkspaceId(),
                kind,
                previous.getBand(),
                previous.getConcurrencyKey(),
                generations.stamp(previous.getWorkspaceId()),
                Math.max(lastEpoch, previous.getLeaseEpoch()),
                previous.getAttempt() + (again ? 1 : 0),
                again ? startWithin(previous, startWithin) : startWithin,
                Duration.ZERO,
                executionWindow,
                null);
    }

    /**
     * Replaces an expired lease and settles its open calls. The caller relinks the domain in this same transaction.
     * The conditional end is the fence winner; a renewal or another reaper rolls the whole continuation back.
     *
     * @param startWithin how long the successor may wait for its first claim; null keeps the ended run's bound
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef continueExpired(
            AgentRunFence fence, Duration delay, @Nullable Duration executionWindow, @Nullable Duration startWithin) {
        if (runs.endExpiredForContinuation(fence.runId(), fence.workspaceId(), fence.epoch(), timing.read()) != 1)
            throw new StaleRunException(fence);
        return continueEnded(fence, delay, executionWindow, startWithin);
    }

    /**
     * {@link #continueExpired} for a run whose deadline passed: it ends as {@link AgentRunStopReason#DEADLINE}, spends
     * its attempt, and its successor continues the work under a deadline of its own.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef continueOverdue(
            AgentRunFence fence, Duration delay, @Nullable Duration executionWindow, @Nullable Duration startWithin) {
        if (runs.endExpired(
                        fence.runId(),
                        fence.workspaceId(),
                        fence.epoch(),
                        AgentRunStopReason.DEADLINE.name(),
                        timing.read())
                != 1) throw new StaleRunException(fence);
        return continueEnded(fence, delay, executionWindow, startWithin);
    }

    private AgentRunRef continueEnded(
            AgentRunFence fence, Duration delay, @Nullable Duration executionWindow, @Nullable Duration startWithin) {
        int calls = runs.settleOpenCalls(fence.runId(), fence.workspaceId(), fence.epoch());
        TransactionCallbacks.afterCommit(() -> settled(calls));
        AgentRun previous = ended(fence.run());
        observeRun(fence, EvaluationObservations.RunState.ENDED, previous.getStopReason());
        return insert(
                previous.getWorkspaceId(),
                previous.getKind(),
                previous.getBand(),
                previous.getConcurrencyKey(),
                previous.getAuthorizationStamp(),
                previous.getLeaseEpoch(),
                previous.getAttempt(),
                startWithin(previous, startWithin),
                delay,
                executionWindow,
                previous.getKind() == AgentRunKind.REVIEW_COMPOSE ? previous.getStartedAt() : null);
    }

    /** A change to public history ends the current plan. The same lease can now start a new one. */
    @Transactional
    public void restartCompositionPlan(AgentRunFence fence) {
        if (runs.restartCompositionPlan(fence.runId(), fence.workspaceId(), fence.epoch()) != 1)
            throw new StaleRunException(fence);
    }

    /** The successor's start bound: the one given, or else the ended run's. */
    private static @Nullable Duration startWithin(AgentRun previous, @Nullable Duration given) {
        if (given != null) return given;
        return previous.getStartWithinSeconds() == null ? null : Duration.ofSeconds(previous.getStartWithinSeconds());
    }

    private AgentRun ended(AgentRunRef ended) {
        AgentRun previous = runs.findByRef(ended.id(), ended.workspaceId())
                .orElseThrow(() -> new IllegalStateException("The run to continue does not exist"));
        // The native end keeps domain entities managed. Refresh only this run before inspecting its state.
        Objects.requireNonNull(entityManager).refresh(previous);
        if (previous.getState() != AgentRunState.ENDED)
            throw new IllegalStateException("Only an ended run is continued");
        return previous;
    }

    private AgentRunRef insert(
            long workspaceId,
            AgentRunKind kind,
            AgentRunBand band,
            String concurrencyKey,
            AuthorizationStamp stamp,
            int epoch,
            int spent,
            @Nullable Duration startWithin,
            Duration delay,
            @Nullable Duration executionWindow,
            @Nullable Instant firstClaim) {
        var run = new AgentRun(
                UUID.randomUUID(),
                workspaceId,
                kind,
                band,
                concurrencyKey,
                stamp,
                epoch,
                spent,
                runs.databaseClock(),
                startWithin,
                delay,
                executionWindow);
        run.inheritFirstClaim(firstClaim);
        return saveQueued(run);
    }

    private AgentRunRef saveQueued(AgentRun run) {
        runs.save(run);
        wake(run.getKind());
        return run.ref();
    }

    /**
     * Leases the next run of these kinds that the claim order offers, or none.
     *
     * @param excluded runs this claimer already declined in this round
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentRunLease> claim(Set<AgentRunKind> kinds, Collection<UUID> excluded) {
        return claimNext(kinds, excluded);
    }

    private Optional<AgentRunLease> claimNext(Set<AgentRunKind> kinds, Collection<UUID> excluded) {
        if (kinds.isEmpty()) return Optional.empty();
        // Only the oldest queued run of a subject is offered, and a claim skips a locked one, so two claims never lease
        // two runs of one subject; the partial unique index on the leased subject refuses it if they did.
        return runs.claim(
                        kinds.stream().map(Enum::name).toList(),
                        excluded,
                        capacity.leaseTtl().toSeconds(),
                        capacity.turnLeaseTtl().toSeconds(),
                        capacity.bandAging().toSeconds(),
                        timing.read())
                .map(this::leased);
    }

    /**
     * Leases the next run of one kind that the claim order offers, unless {@code cap} runs of the kind are leased
     * already. Concurrent claims of the kind take one lock in turn, so the cap holds across workers.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentRunLease> claimCapped(AgentRunKind kind, int cap) {
        runs.lockKindClaims(kind.name());
        if (countLeased(kind) >= cap) return Optional.empty();
        return claimNext(Set.of(kind), List.of());
    }

    private long countLeased(AgentRunKind kind) {
        return runs.countLeased(kind.name());
    }

    /**
     * Leases the next run of these kinds of one subject, for the sandbox that serves only that subject, or none. The
     * same queue order and rule of one leased run apply within the subject as for {@link #claim}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentRunLease> claimSubject(long workspaceId, String concurrencyKey, Set<AgentRunKind> kinds) {
        if (kinds.isEmpty()) return Optional.empty();
        Set<AgentRunKind> offered = kinds;
        Integer turnCap = capacity.turns();
        if (kinds.stream().anyMatch(AgentRunKind::conversation)
                && turnCap != null
                && (!runs.tryLockKindClaims(AgentRunKind.TURN.name()) || countLeased(AgentRunKind.TURN) >= turnCap)) {
            offered = EnumSet.copyOf(kinds);
            offered.removeIf(AgentRunKind::conversation);
            if (offered.isEmpty()) return Optional.empty();
        }
        return runs.claimSubject(
                        workspaceId,
                        concurrencyKey,
                        offered.stream().map(Enum::name).toList(),
                        capacity.leaseTtl().toSeconds(),
                        capacity.turnLeaseTtl().toSeconds(),
                        timing.read())
                .map(this::leased);
    }

    /** The next eligible runs within one workspace and one reader's selection, without claiming them. */
    @Transactional(readOnly = true)
    public List<UUID> nextVisible(long workspaceId, Collection<UUID> ids, int limit) {
        if (ids.isEmpty() || limit <= 0) return List.of();
        return runs.nextVisible(
                workspaceId,
                ids.toArray(UUID[]::new),
                limit,
                capacity.bandAging().toSeconds(),
                timing.read());
    }

    /** A queued run that its sandbox claims next. */
    @NamedInterface(name = "runs", propagate = false)
    public record DueRun(AgentRunRef run, AgentRunKind kind, String concurrencyKey) {}

    /**
     * The queued runs of these kinds that a claim would offer next, in the claim's order: at most {@code limit}, after
     * the first {@code offset}. It leases nothing: the dispatch starts their sandboxes, and each sandbox claims its own
     * run.
     */
    @Transactional(readOnly = true)
    public List<DueRun> due(Set<AgentRunKind> kinds, int offset, int limit) {
        if (kinds.isEmpty() || limit <= 0) return List.of();
        return runs
                .findDue(
                        kinds.stream().map(AgentRunKind::name).toList(),
                        offset,
                        limit,
                        capacity.bandAging().toSeconds(),
                        timing.read())
                .stream()
                .map(row -> new DueRun(
                        new AgentRunRef(row.getId(), row.getWorkspaceId()),
                        AgentRunKind.valueOf(row.getKind()),
                        row.getConcurrencyKey()))
                .toList();
    }

    /**
     * The queued runs of these kinds and subjects that a claim would offer now, in no order. A run of a subject key in
     * another of these workspaces may come back too; the caller matches each run to its own subject.
     */
    @Transactional(readOnly = true)
    public List<DueRun> dueOf(Set<AgentRunKind> kinds, Collection<Long> workspaceIds, Collection<String> subjectKeys) {
        if (kinds.isEmpty() || workspaceIds.isEmpty() || subjectKeys.isEmpty()) return List.of();
        return runs
                .findDueOfSubjects(
                        kinds.stream().map(AgentRunKind::name).toList(), workspaceIds, subjectKeys, timing.read())
                .stream()
                .map(row -> new DueRun(
                        new AgentRunRef(row.getId(), row.getWorkspaceId()),
                        AgentRunKind.valueOf(row.getKind()),
                        row.getConcurrencyKey()))
                .toList();
    }

    /** The run of a workspace, in whatever state; locks nothing. */
    @Transactional(readOnly = true)
    public Optional<AgentRun> find(AgentRunRef run) {
        return runs.findByRef(run.id(), run.workspaceId());
    }

    /** What the run's row says, for a caller outside Agent Runs; locks nothing. */
    @Transactional(readOnly = true)
    public Optional<AgentRunFacts> facts(AgentRunRef run) {
        return runs.findFacts(run.id(), run.workspaceId()).map(AgentRunRepository.FactsRow::facts);
    }

    /** {@link #facts(AgentRunRef)} of a run that a domain row names, whose foreign key keeps the run. */
    @Transactional(readOnly = true)
    public AgentRunFacts requireFacts(AgentRunRef run) {
        return runs.findFacts(run.id(), run.workspaceId())
                .map(AgentRunRepository.FactsRow::facts)
                .orElseThrow(() -> new IllegalStateException("The run of a domain row is gone"));
    }

    /** What the rows of these runs of the workspace say, by run, in one read; locks nothing. */
    @Transactional(readOnly = true)
    public Map<UUID, AgentRunFacts> facts(long workspaceId, Collection<UUID> runIds) {
        if (runIds.isEmpty()) return Map.of();
        return facts(runs.findAllFacts(workspaceId, runIds.toArray(UUID[]::new))).stream()
                .collect(Collectors.toUnmodifiableMap(AgentRunFacts::runId, Function.identity()));
    }

    /**
     * Of these runs, the first {@code count} by the time from which a claim is offered them, and every run that has the
     * same time as the last one. The caller orders the runs of one time and cuts.
     */
    @Transactional(readOnly = true)
    public List<AgentRunFacts> earliestAvailable(long workspaceId, Collection<UUID> runIds, int count) {
        if (runIds.isEmpty()) return List.of();
        return facts(runs.findEarliestAvailable(workspaceId, runIds.toArray(UUID[]::new), count));
    }

    /** Of these runs, the last {@code count} that a claim was offered at or after {@code since}, the newest first. */
    @Transactional(readOnly = true)
    public List<AgentRunFacts> newestAvailable(long workspaceId, Collection<UUID> runIds, Instant since, int count) {
        if (runIds.isEmpty()) return List.of();
        return facts(runs.findNewestAvailable(workspaceId, runIds.toArray(UUID[]::new), since, count));
    }

    private static List<AgentRunFacts> facts(List<AgentRunRepository.FactsRow> rows) {
        return rows.stream().map(AgentRunRepository.FactsRow::facts).toList();
    }

    /** The workspace's queued runs that wait for {@code hold}. */
    @Transactional(readOnly = true)
    public UUID[] queuedHeld(long workspaceId, AgentRunHold hold) {
        return runs.findQueuedHeld(workspaceId, hold).getIds();
    }

    /** Whether the run waits on a hold now, as its row says. */
    public boolean isHeld(AgentRunRef run) {
        return runs.isHeld(run.id(), run.workspaceId());
    }

    /** Extends the lease; empty when the holder no longer holds it, after which it must not write. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> renew(AgentRunFence fence) {
        return runs.renew(
                fence.runId(),
                fence.workspaceId(),
                fence.epoch(),
                capacity.leaseTtl().toSeconds(),
                capacity.turnLeaseTtl().toSeconds(),
                timing.read());
    }

    /** The clock that bounds conversation work, including work replayed at a scenario time. */
    public Instant conversationDeadlineClock() {
        Instant replayNow = timing.replayNow();
        return replayNow != null ? replayNow : runs.databaseClock();
    }

    /** The time the lease was taken, on the scenario clock during a replay. */
    public Instant conversationWorkStart(Instant leasedAt) {
        return Objects.requireNonNullElse(timing.replayNow(), leasedAt);
    }

    /**
     * Puts the run back in the queue. A charged requeue spends one attempt and waits the backoff of the attempts spent.
     * The model calls that the claim left open are settled with it.
     *
     * @param hold why it waits beyond a retry's backoff, or {@code null}
     * @return whether the holder still held the run
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean requeue(AgentRunFence fence, Charge charge, Duration delay, @Nullable AgentRunHold hold) {
        boolean requeued = runs.requeue(
                        fence.runId(),
                        fence.workspaceId(),
                        fence.epoch(),
                        AgentRunLife.spent(charge),
                        seconds(delay),
                        hold == null ? null : hold.name())
                == 1;
        if (requeued) {
            settled(runs.settleOpenCalls(fence.runId(), fence.workspaceId(), fence.epoch()));
            wake(fence);
            observeRun(fence, EvaluationObservations.RunState.REQUEUED, hold);
        }
        return requeued;
    }

    /** Why a claim could not start its run now. */
    @NamedInterface(name = "runs", propagate = false)
    public enum Deferral {
        /** The domain cannot start the run for now: a write holds its row, its workspace is paused, or an answer changed. */
        LOCKED,
        /** The model's pool has no room for the run. */
        MODEL_POOL
    }

    /**
     * Puts back a run that its claim cannot start now, and spends nothing. The run stays due since its {@code
     * available_at}: it keeps its place in the claim order, and the run gauges count its wait. No claim takes it again
     * for {@link #DEFER_WAIT}. The model calls that the claim left open are settled with it.
     *
     * @return whether the holder still held the run
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean defer(AgentRunFence fence, Deferral reason) {
        return defer(fence, reason, null);
    }

    /** Keeps a review's ready time while its pool refuses it, and returns the sandbox to dispatch. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deferReviewForPool(AgentRunFence fence) {
        defer(fence, Deferral.MODEL_POOL, AgentRunHold.MODEL_POOL);
    }

    private boolean defer(AgentRunFence fence, Deferral reason, @Nullable AgentRunHold hold) {
        var deferred = runs.defer(
                fence.runId(),
                fence.workspaceId(),
                fence.epoch(),
                DEFER_WAIT.toSeconds(),
                hold == null ? null : hold.name());
        if (deferred.isEmpty()) return false;
        settled(runs.settleOpenCalls(fence.runId(), fence.workspaceId(), fence.epoch()));
        if (hold != null) wake(AgentRunKind.REVIEW);
        observeRun(fence, EvaluationObservations.RunState.REQUEUED, reason);
        var row = deferred.get();
        TransactionCallbacks.afterCommit(() -> {
            deferred(row.getKind().toLowerCase(Locale.ROOT), reason).increment();
            log.atInfo()
                    .addKeyValue("event.name", "agent.run.deferred")
                    .addKeyValue(StructuredLogKeys.RUN_ID, fence.runId())
                    .addKeyValue(StructuredLogKeys.RUN_EPOCH, fence.epoch())
                    .addKeyValue(StructuredLogKeys.SUBJECT_KEY, row.getConcurrencyKey())
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, fence.workspaceId())
                    .addKeyValue("run.kind", row.getKind())
                    .addKeyValue("run.deferral.reason", tag(reason))
                    .addKeyValue("run.due_seconds", Math.round(row.getDueSeconds()))
                    .log("A claim could not start its run, so the run waits and keeps its place");
        });
        return true;
    }

    private Counter deferred(String kind, Deferral reason) {
        return Counter.builder(AgentMetrics.AGENT_RUN_DEFERRED)
                .description("Claims that could not start their run and deferred it")
                .tag("kind", kind)
                .tag("reason", tag(reason))
                .register(meters);
    }

    /**
     * Ends the run for its holder, and settles the model calls that the claim left open. A holder whose domain end
     * already ended the run under the same claim, as a turn's end does, reads {@link EndOutcome#ALREADY_ENDED}: its end
     * arrived twice, not late.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public EndOutcome end(AgentRunFence fence, AgentRunStopReason reason) {
        if (!AgentRunLife.holderEndsWith(reason))
            throw new IllegalArgumentException("Only the run reaper ends work with this reason");
        requireOwnerLock(fence.run());
        if (runs.end(fence.runId(), fence.workspaceId(), fence.epoch(), reason.name()) == 1) {
            settled(runs.settleOpenCalls(fence.runId(), fence.workspaceId(), fence.epoch()));
            observeRun(fence, EvaluationObservations.RunState.ENDED, reason);
            return EndOutcome.ENDED;
        }
        return runs.endedBy(fence.runId(), fence.workspaceId(), fence.epoch(), reason.name())
                ? EndOutcome.ALREADY_ENDED
                : EndOutcome.STALE;
    }

    /** How a holder's end came out. */
    @NamedInterface(name = "runs", propagate = false)
    public enum EndOutcome {
        /** This call ended the run. */
        ENDED,
        /** The holder's claim had already ended the run: the call repeats an end. */
        ALREADY_ENDED,
        /** The holder no longer held the run; it must not write. */
        STALE
    }

    /**
     * Brings the run's deadline forward to {@code by}, or sets it when it had none. A deadline never moves later, so a
     * holder cannot outlive what bounded it. A leased run is renewed only until then, and the reaper ends it there.
     *
     * @return whether the run was still open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean endBy(AgentRunRef run, Instant by) {
        requireOwnerLock(run);
        return runs.endBy(run.id(), run.workspaceId(), by) == 1;
    }

    /**
     * {@link #endBy} for the claim that still holds the run. A claim that lost its run moves no deadline: a requeued
     * review or turn starts its next claim without one. A composition keeps the deadline of its first claim. A server
     * run's lease ends at the new deadline too, and its owner lock is required, as for {@link #endBy}.
     *
     * @return whether the claim still holds the run
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean limit(AgentRunFence claim, Instant by) {
        requireOwnerLock(claim.run());
        return runs.limit(claim.runId(), claim.workspaceId(), claim.epoch(), by) == 1;
    }

    /**
     * Moves the workspace's queued sandbox runs of a kind from one subject to another, as when two subjects merge. A
     * leased run keeps its subject until it ends. A server run keeps its subject: its owner names and orders it.
     *
     * @return how many runs moved
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int moveQueued(long workspaceId, AgentRunKind kind, String from, String to) {
        return runs.moveQueued(workspaceId, kind.name(), from, to);
    }

    /**
     * Ends the run for someone other than its holder, and settles the model calls it left open. A holder's next fenced
     * write then changes nothing.
     *
     * @return whether the run was still open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(AgentRunRef run) {
        return cancelRuns(run.workspaceId(), List.of(run.id())) == 1;
    }

    /**
     * Ends runs in their owners' lock order. Settle them together, after the last run lock. Otherwise a call of a
     * later run can hold that run or its usage row while it waits for the budget of the first settlement.
     *
     * @return the number of runs that were still open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancel(long workspaceId, List<UUID> runIds) {
        return cancelRuns(workspaceId, runIds);
    }

    private int cancelRuns(long workspaceId, List<UUID> runIds) {
        List<UUID> cancelled = new ArrayList<>();
        for (UUID runId : runIds) {
            requireOwnerLock(new AgentRunRef(runId, workspaceId));
            if (runs.cancel(runId, workspaceId) == 1) cancelled.add(runId);
        }
        if (cancelled.isEmpty()) return 0;
        settled(runs.settleCancelledCalls(cancelled, workspaceId));
        if (evaluation != null) {
            for (UUID runId : cancelled) {
                evaluation.record(new EvaluationObservations.Run(
                        workspaceId, runId, 0, EvaluationObservations.RunState.ENDED, AgentRunStopReason.CANCELLED));
            }
        }
        return cancelled.size();
    }

    /**
     * The owner lock of a server run comes before its run lock, so an end, a cancel, a limit, a hold or a deletion of
     * one requires the lock. A sandbox run's writers order their locks themselves.
     */
    private void requireOwnerLock(AgentRunRef run) {
        runs.findServerKind(run.id(), run.workspaceId())
                .map(AgentRunKind::valueOf)
                .ifPresent(kind -> handler(kind).requireLocked(run));
    }

    private AgentRunHandler handler(AgentRunKind kind) {
        return handlers.stream()
                .filter(handler -> handler.kind() == kind)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No handler for server runs of kind " + kind));
    }

    /**
     * Ends these sandbox runs for someone other than their holders, as a fleet-wide capacity verdict does, and settles
     * the model calls they left open; how many ended. A server run among them stays: only its owner ends it, under its
     * owner lock.
     */
    @WorkspaceAgnostic("A fleet-wide verdict ends the runs it selected in every workspace")
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancelAll(Collection<UUID> runIds) {
        if (runIds.isEmpty()) return 0;
        int cancelled = runs.cancelAll(runIds);
        settled(runs.settleOpenCallsOfRuns(runIds));
        return cancelled;
    }

    /** Removal has fenced new answers. End the account's existing claims before detaching its calls. */
    @Transactional
    public void cancelPersonalAnswers(long accountId) {
        settled(runs.cancelPersonalAnswers(accountId));
    }

    private void observeRun(AgentRunFence fence, EvaluationObservations.RunState state, @Nullable Enum<?> reason) {
        if (evaluation != null)
            evaluation.record(
                    new EvaluationObservations.Run(fence.workspaceId(), fence.runId(), fence.epoch(), state, reason));
    }

    /** Counts the calls that a claim's end settled without a measurement. */
    private void settled(int calls) {
        if (calls > 0) meters.counter(AgentMetrics.LLM_USAGE_UNVERIFIABLE).increment(calls);
    }

    /**
     * Holds a queued run for {@code reason}, and offers it again no earlier than {@code delay} from now. A server run is
     * held only under its owner lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(AgentRunRef run, AgentRunHold reason, Duration delay) {
        requireOwnerLock(run);
        return runs.hold(run.id(), run.workspaceId(), reason.name(), seconds(delay)) == 1;
    }

    /**
     * Offers now every queued sandbox run of the workspace that {@code reason} held, of every kind: the cause was
     * lifted. A retry's backoff is no hold, so it keeps its wait. Only its owner offers a server run, so it keeps its
     * wait too.
     *
     * @return how many runs were released
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int releaseHolds(long workspaceId, AgentRunHold reason) {
        List<String> released = runs.releaseHolds(workspaceId, reason.name());
        released.stream().distinct().map(AgentRunKind::valueOf).forEach(this::wake);
        return released.size();
    }

    /**
     * Holds the lease until the caller's transaction ends, so no requeue, end or reap can take it meanwhile. Every
     * fenced domain write calls this first.
     *
     * @throws StaleRunException when {@code fence} no longer holds the run
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCurrent(AgentRunFence fence) {
        if (runs.lockCurrent(fence.runId(), fence.workspaceId(), fence.epoch()).isEmpty())
            throw new StaleRunException(fence);
    }

    /** Whether the claim numbered {@code epoch} holds {@code run} now; never for an epoch before the first claim. */
    @Transactional(readOnly = true)
    public boolean isCurrent(AgentRunRef run, int epoch) {
        return epoch >= 1
                && runs.findCurrent(run.id(), run.workspaceId(), epoch).isPresent();
    }

    /** Admits a handoff before its deadline and holds its run for settlement. The caller already locked the turn. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockConversationHandoff(AgentRunFence fence) {
        var held = runs.lockConversationHandoff(fence.runId(), fence.workspaceId(), fence.epoch());
        if (held.isEmpty()) return false;
        var run = held.orElseThrow();
        Instant now = runs.databaseClock();
        Instant workNow = Objects.requireNonNullElse(timing.replayNow(), now);
        return AgentRunLife.holds(run.getLeasedUntil(), run.getDeadline(), now, workNow);
    }

    /**
     * Deletes an ended run that no domain row points to any more, as after {@link #continueAfter}. A server run is
     * deleted only under its owner lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void retire(AgentRunRef ended) {
        requireOwnerLock(ended);
        runs.deleteEnded(ended.id(), ended.workspaceId());
    }

    /**
     * Deletes ended sandbox runs whose domain rows retention deleted; a run that is not ended stays. A server run stays
     * too: its owner retires it under its owner lock.
     */
    @WorkspaceAgnostic("Retention deletes the ended runs of the domain rows it deleted, in every workspace")
    @Transactional(propagation = Propagation.MANDATORY)
    public int retireAll(Collection<UUID> runIds) {
        if (runIds.isEmpty()) return 0;
        return runs.deleteAllEndedById(runIds);
    }

    /**
     * Deletes these runs of the workspace whatever their state, after an erasure deleted the domain rows that pointed
     * to them: no row is left for a run to drive, and a holder's next fenced write finds its run gone. A server run
     * among them requires its owner lock: an erasure without it fails as a whole rather than keep the run. Only runs of
     * this workspace match, so a run without a workspace is not deleted here.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int forget(long workspaceId, Collection<UUID> runIds) {
        if (runIds.isEmpty()) return 0;
        for (UUID runId : runIds) requireOwnerLock(new AgentRunRef(runId, workspaceId));
        return runs.deleteAllInWorkspace(workspaceId, runIds);
    }

    /**
     * Deletes the workspace's sandbox runs, after the domain rows that point to them. Each owner of server runs deletes
     * its own under its owner lock, before this; a server run left here refuses the workspace's deletion.
     */
    @Transactional
    public int deleteWorkspace(long workspaceId) {
        return runs.deleteAllByWorkspaceId(workspaceId);
    }

    /** The wait before the next offer of a run that spent {@code spentAttempts}, with jitter. */
    public static Duration backoff(int spentAttempts) {
        return backoff(spentAttempts, ThreadLocalRandom.current());
    }

    static Duration backoff(int spentAttempts, RandomGenerator random) {
        // Clamped before the power: n^4 overflows a long for a large attempt count.
        long n = Math.min(Math.max(0, spentAttempts), 1000);
        long base = n * n * n * n + BACKOFF_OFFSET_SECONDS;
        double jitter = 1.0 + (random.nextDouble() * 2.0 - 1.0) * BACKOFF_JITTER;
        // Jittered before the cap, so the upward leg cannot pass it.
        long seconds = Math.min(Math.round(base * jitter), BACKOFF_CAP.toSeconds());
        return Duration.ofSeconds(Math.max(1, seconds));
    }

    /** Whether a requeue spends one of the kind's attempts. */
    @NamedInterface(name = "runs", propagate = false)
    public enum Charge {
        SPEND,
        FREE
    }

    private void wake(AgentRunFence fence) {
        runs.findByRef(fence.runId(), fence.workspaceId()).ifPresent(run -> wake(run.getKind()));
    }

    private void wake(AgentRunKind kind) {
        runs.notifyQueued(AgentRunNotifications.CHANNEL, kind.name());
    }

    private static long seconds(Duration delay) {
        return Math.max(0, delay.toSeconds());
    }

    /**
     * The lease of a claimed row, and its wait from {@code available_at}, recorded once the claim's transaction has
     * committed: a claim that rolls back leased nothing. A requeued run waits from its new {@code available_at}.
     */
    private AgentRunLease leased(AgentRunRepository.LeaseRow row) {
        Duration waited = Duration.ofNanos((long) (Math.max(0, row.getWaitedSeconds()) * 1_000_000_000));
        Timer wait = claimWait(AgentRunKind.valueOf(row.getKind()), tag(AgentRunBand.valueOf(row.getBand())));
        TransactionCallbacks.afterCommit(() -> wait.record(waited));
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.Run(
                    row.getWorkspaceId(),
                    row.getId(),
                    row.getLeaseEpoch(),
                    EvaluationObservations.RunState.STARTED,
                    null));
        return lease(row);
    }

    private Timer claimWait(AgentRunKind kind, String band) {
        return Timer.builder(AgentMetrics.AGENT_RUN_CLAIM_WAIT)
                .description("Time from a run's available_at to its claim, after the claim committed")
                .tag("kind", tag(kind))
                .tag("band", band)
                .serviceLevelObjectives(CLAIM_WAIT_BOUNDS)
                .register(meters);
    }

    /** The value of a meter label for a kind, band or hold; the labels are closed and hold no run id. */
    static String tag(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static AgentRunLease lease(AgentRunRepository.LeaseRow row) {
        return new AgentRunLease(
                row.getId(),
                row.getWorkspaceId(),
                AgentRunKind.valueOf(row.getKind()),
                row.getConcurrencyKey(),
                row.getAttempt(),
                row.getLeaseEpoch(),
                row.getLeasedAt(),
                row.getLeasedUntil(),
                row.getDeadline());
    }
}
