package de.tum.cit.aet.hephaestus.agentruns.run;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState.ENDED;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState.LEASED;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState.QUEUED;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The life of one run as plain values: which change is allowed from which state, and what the change does to the
 * attempts, the deadline and the wait. A change that is not allowed answers empty. The statements of {@link
 * AgentRunRepository} write the same changes under the row lock, and {@code AgentRunsIntegrationTest} gives the same
 * cases to both.
 *
 * <p>The delays are exact here. {@link AgentRuns} and {@link AgentRunReaper} cut them to whole seconds, and {@link
 * AgentRuns} raises a negative one to 0.
 *
 * <p>Not here:
 *
 * <ul>
 *   <li>what depends on other runs. {@link AgentRunOrder} has the order of a sandbox's claim. The owner of a server run
 *       orders its queued runs itself, so {@link AgentRuns#claimServer} looks only for a leased run of the subject
 *   <li>the other conditions of a claim: the authorization stamp of a server run, the cap of a kind ({@link
 *       AgentRuns#claimCapped}), and the barrier of a database migration
 *   <li>the owner lock that {@link AgentRuns} requires for an end, a deadline, a cancel or a hold of a server run
 *       ({@link AgentRunHandler#requireLocked})
 *   <li>a move to another subject ({@link AgentRuns#moveQueued}), and the restart of a composition's plan, which sets
 *       only {@code startedAt}
 *   <li>{@link AgentRunKind#DIGEST}. It is retired, and no code queues it. The statements still keep its contact cutoff
 *       and its place behind the questions of its conversation
 * </ul>
 *
 * @param availableAt when the queued run is due; a retry's backoff and a hold move it later
 * @param startWithin how long the run may wait for its claim once it is due; null for no bound
 * @param deadline when the work ends at the latest; null while nothing bounds it
 * @param deferredUntil until when no claim takes the due run, because its last claim could not start it
 */
record AgentRunLife(
        AgentRunKind kind,
        AgentRunState state,
        int attempt,
        int epoch,
        Instant availableAt,
        @Nullable Duration startWithin,
        @Nullable Instant deadline,
        @Nullable Instant leasedUntil,
        @Nullable Instant startedAt,
        @Nullable AgentRunHold hold,
        @Nullable Instant deferredUntil,
        @Nullable AgentRunStopReason stopReason) {

    AgentRunLife {
        if ((state == LEASED) != (leasedUntil != null))
            throw new IllegalArgumentException("A run has a lease exactly while it is leased");
        // Only a claim leases a run, and it clears both.
        if (state != QUEUED && (hold != null || deferredUntil != null))
            throw new IllegalArgumentException("Only a queued run has a hold or a deferral");
    }

    /**
     * The time of a change.
     *
     * @param now the database clock, which every lease and wait uses
     * @param conversation the clock of conversation deadlines: a replay's scenario time, otherwise {@code now}
     */
    record Time(Instant now, Instant conversation) {
        static Time of(Instant now) {
            return new Time(now, now);
        }

        private Instant ofDeadline(AgentRunKind kind) {
            return kind.conversation() ? conversation : now;
        }
    }

    /** How long a claim or a renewal holds a run, and how long it holds a conversation's run. */
    record Leases(Duration run, Duration conversation) {
        private Duration of(AgentRunKind kind) {
            return kind.conversation() ? conversation : run;
        }
    }

    /** Whether a claim may take this run now, as far as the run itself says. */
    boolean claimable(Time time) {
        return state == QUEUED
                && !availableAt.isAfter(time.now())
                && (deferredUntil == null || !deferredUntil.isAfter(time.now()))
                && !pastDeadline(time)
                && !waitedTooLong(time);
    }

    /** A claim takes the next epoch, and spends no attempt. */
    Optional<AgentRunLife> claim(Time time, Leases leases) {
        if (!claimable(time)) return Optional.empty();
        return Optional.of(leased(
                epoch + 1, time.now().plus(leases.of(kind)), deadline, startedAt == null ? time.now() : startedAt));
    }

    /** Only a holder whose lease and deadline are still ahead extends its lease. */
    Optional<AgentRunLife> renew(int claim, Time time, Leases leases) {
        if (!heldBy(claim) || !holds(lease(), deadline, time.now(), time.ofDeadline(kind))) return Optional.empty();
        return Optional.of(leased(epoch, time.now().plus(leases.of(kind)), deadline, startedAt));
    }

    /** The holder puts the run back, for a retry after {@code delay} or until its hold is lifted. */
    Optional<AgentRunLife> requeue(
            int claim, AgentRuns.Charge charge, Instant now, Duration delay, @Nullable AgentRunHold reason) {
        if (!heldBy(claim)) return Optional.empty();
        return Optional.of(queued(attempt + spent(charge), now.plus(delay), deadlineAfterRequeue(), reason, null));
    }

    /** The holder could not start the run: it stays due since its first wait, and no claim takes it for {@code wait}. */
    Optional<AgentRunLife> defer(int claim, Instant now, Duration wait, @Nullable AgentRunHold reason) {
        if (!heldBy(claim)) return Optional.empty();
        return Optional.of(queued(attempt, availableAt, deadlineAfterRequeue(), reason, now.plus(wait)));
    }

    /** Only a queued run is held. */
    Optional<AgentRunLife> hold(AgentRunHold reason, Instant now, Duration delay) {
        if (state != QUEUED) return Optional.empty();
        return Optional.of(queued(attempt, now.plus(delay), deadline, reason, deferredUntil));
    }

    /** Offers a held sandbox run now. A server run and a retry's backoff keep their wait. */
    Optional<AgentRunLife> release(AgentRunHold lifted, Instant now) {
        if (state != QUEUED || hold != lifted || heldByServer()) return Optional.empty();
        return Optional.of(queued(attempt, now, deadline, null, deferredUntil));
    }

    /** A holder ends its run also after the lease expired, as long as nobody took the run back. */
    Optional<AgentRunLife> end(int claim, AgentRunStopReason reason) {
        if (!heldBy(claim) || !holderEndsWith(reason)) return Optional.empty();
        return Optional.of(ended(attempt, reason));
    }

    /** Anyone but the holder ends the run, in any open state. */
    Optional<AgentRunLife> cancel() {
        if (state == ENDED) return Optional.empty();
        return Optional.of(ended(attempt, AgentRunStopReason.CANCELLED));
    }

    /** Moves the deadline of an open run earlier, never later. The lease of a server run ends there too. */
    Optional<AgentRunLife> endBy(Instant by) {
        Instant earlier = deadline == null || by.isBefore(deadline) ? by : deadline;
        return switch (state) {
            case QUEUED -> Optional.of(queued(attempt, availableAt, earlier, hold, deferredUntil));
            case LEASED -> Optional.of(leased(epoch, lease(), earlier, startedAt));
            case ENDED -> Optional.empty();
        };
    }

    /** {@link #endBy} for the holder. */
    Optional<AgentRunLife> limit(int claim, Instant by) {
        return heldBy(claim) ? endBy(by) : Optional.empty();
    }

    /** The reaper queues a run again whose lease expired. The lost claim spends an attempt. */
    Optional<AgentRunLife> takeBack(int claim, Time time, Duration delay) {
        if (!leaseLost(claim, time)) return Optional.empty();
        return Optional.of(
                queued(attempt + 1, time.now().plus(delay), deadlineBoundsEveryClaim() ? deadline : null, null, null));
    }

    /** A new run takes over from a run whose lease expired. The lost claim spends an attempt. */
    Optional<AgentRunLife> replace(int claim, Time time) {
        return leaseLost(claim, time)
                ? Optional.of(ended(attempt + 1, AgentRunStopReason.CANCELLED))
                : Optional.empty();
    }

    /**
     * The reaper ends a run that lost its lease or passed its deadline, or that waited too long for its claim. Only a
     * lost claim spends an attempt.
     *
     * @param first whether the run is the next one of its subject; a run that waits for its subject does not wait for room
     */
    Optional<AgentRunLife> endLate(int claim, AgentRunStopReason reason, Time time, boolean first) {
        boolean late = switch (state) {
            case QUEUED -> pastDeadline(time) || (first && waitedTooLong(time));
            case LEASED -> pastDeadline(time) || leaseExpired(time);
            case ENDED -> false;
        };
        if (claim != epoch || !late) return Optional.empty();
        return Optional.of(ended(attempt + (state == LEASED ? 1 : 0), reason));
    }

    /** The server holds the runs of these kinds, and a sandbox holds every other run. */
    boolean heldByServer() {
        return kind == AgentRunKind.ANSWER || kind == AgentRunKind.FEEDBACK;
    }

    /** The attempts that a requeue or a continuation spends. */
    static int spent(AgentRuns.Charge charge) {
        return charge == AgentRuns.Charge.SPEND ? 1 : 0;
    }

    /** Whether a run that lost a claim may have another one. */
    static boolean retryLeft(int attempt, int retries) {
        return attempt < retries;
    }

    /** Why the reaper ends a run that lost its claim; null while the run may be tried again. */
    static @Nullable AgentRunStopReason lostClaimEnds(boolean pastDeadline, int attempt, int retries) {
        if (pastDeadline) return AgentRunStopReason.DEADLINE;
        return retryLeft(attempt, retries) ? null : AgentRunStopReason.ATTEMPTS_EXHAUSTED;
    }

    /** Why the reaper ends a run that is still queued. */
    static AgentRunStopReason waitEnds(boolean pastDeadline) {
        return pastDeadline ? AgentRunStopReason.DEADLINE : AgentRunStopReason.NOT_STARTED;
    }

    /** Whether a holder may give this reason. The other reasons are the reaper's findings. */
    static boolean holderEndsWith(AgentRunStopReason reason) {
        return reason != AgentRunStopReason.ATTEMPTS_EXHAUSTED && reason != AgentRunStopReason.NOT_STARTED;
    }

    /** Whether a lease still holds: it ends at its own end and at the deadline of the work. */
    static boolean holds(Instant leasedUntil, @Nullable Instant deadline, Instant now, Instant deadlineClock) {
        return leasedUntil.isAfter(now) && (deadline == null || deadline.isAfter(deadlineClock));
    }

    private boolean heldBy(int claim) {
        return state == LEASED && claim == epoch;
    }

    private boolean leaseExpired(Time time) {
        return state == LEASED && lease().isBefore(time.now());
    }

    /** The end of the lease of a leased run. */
    private Instant lease() {
        return Objects.requireNonNull(leasedUntil);
    }

    /** The lease expired before the deadline. Past the deadline, a run has no other claim. */
    private boolean leaseLost(int claim, Time time) {
        return heldBy(claim) && leaseExpired(time) && !pastDeadline(time);
    }

    private boolean pastDeadline(Time time) {
        return deadline != null && !deadline.isAfter(time.ofDeadline(kind));
    }

    /** Each requeue starts this wait again, because it sets {@code availableAt}. A deferral does not. */
    private boolean waitedTooLong(Time time) {
        return startWithin != null && !availableAt.plus(startWithin).isAfter(time.now());
    }

    /** A review or a turn gets a new deadline with each claim. These kinds have one deadline for all their claims. */
    private boolean deadlineBoundsEveryClaim() {
        return heldByServer() || kind == AgentRunKind.DRAFT_REPORT;
    }

    private @Nullable Instant deadlineAfterRequeue() {
        return deadlineBoundsEveryClaim() || compositionKeepsDeadline() ? deadline : null;
    }

    /** A composition keeps its deadline when its holder puts it back, but not when the reaper takes it back. */
    private boolean compositionKeepsDeadline() {
        return kind == AgentRunKind.REVIEW_COMPOSE;
    }

    private AgentRunLife queued(
            int attempts,
            Instant available,
            @Nullable Instant ends,
            @Nullable AgentRunHold reason,
            @Nullable Instant deferred) {
        return new AgentRunLife(
                kind, QUEUED, attempts, epoch, available, startWithin, ends, null, startedAt, reason, deferred, null);
    }

    private AgentRunLife leased(int claim, Instant until, @Nullable Instant ends, @Nullable Instant started) {
        Instant lease = heldByServer() && ends != null && ends.isBefore(until) ? ends : until;
        return new AgentRunLife(
                kind, LEASED, attempt, claim, availableAt, startWithin, ends, lease, started, null, null, null);
    }

    private AgentRunLife ended(int attempts, AgentRunStopReason reason) {
        return new AgentRunLife(
                kind, ENDED, attempts, epoch, availableAt, startWithin, deadline, null, startedAt, null, null, reason);
    }
}
