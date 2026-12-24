package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.seconds;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempts.End;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A work place's sealed reviews, from intake to the mentor's decision (ADR 0160, amendment of 2026-12-08). Every method
 * binds one work place and never an account or a team, so no person's mentor row opens: the decision runs with no
 * personal context. Nothing here calls a model or a provider.
 *
 * <p>A work place has no owner row. A transaction-scoped advisory lock on its key orders its transitions: intake, the
 * claim and the control pass take it without waiting and skip a held one; the prepare, the dispatch fence and the
 * commit wait for it. At most one of its attempts holds a live lease.
 *
 * <p>Lock order: the copy fence shared, the workspace shared, the work place's lock, then for intake each event and its
 * review's key, and for a commit the review as feedback preparation takes it, then the request and its attempt. The
 * copy fence comes before every row, in the order that {@code ProviderSyncLocks} states (#6803). The workspace comes
 * next because its purge locks it before every other row.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorWorkPlaceAttempts {
    private static final double LIFETIME_SECONDS = (double) MentorReviewIntakePass.LIFETIME.toSeconds();

    private final MentorWorkPlaceRepository rows;
    private final WorkspaceLocks workspaces;
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final ReviewKeyLock reviews;
    private final ReviewAuthority authority;
    private final ReviewKindRules rules;
    private final OnWorkFeedback onWork;
    private final Clock clock;
    private final ExhaustedClaims exhausted;
    private final ReviewEndings endings;

    /** The work places after {@code after}, by workspace and then item, with intake or live work. IDs only. */
    public List<ReviewScope.WorkPlace> places(ReviewScope.@Nullable WorkPlace after, int limit) {
        long workspace = after == null ? Long.MIN_VALUE : after.workspaceId();
        long place = after == null ? Long.MIN_VALUE : after.workPlaceId();
        return rows.places(workspace, place, limit).stream()
                .map(row -> new ReviewScope.WorkPlace(row.getWorkspace(), row.getWorkPlace()))
                .toList();
    }

    /** Up to {@code limit} work places with an attempt to claim now, the one whose request ends first leading. */
    public List<ReviewScope.WorkPlace> due(int limit) {
        return rows.due(limit, MentorAttempt.MAX_CLAIMS, clock.instant()).stream()
                .map(row -> new ReviewScope.WorkPlace(row.getWorkspace(), row.getWorkPlace()))
                .toList();
    }

    /**
     * Takes up to {@code limit} of the work place's waiting events: each opens request v1 with one queued background
     * attempt and becomes {@code OPENED}, or becomes {@code RECORDED} with the reason it opened nothing: it expired, or
     * the review is no longer pinned to the work place by the event's own job. Returns how many it took.
     */
    @Transactional
    public int admit(ReviewScope.WorkPlace place, int limit) {
        if (limit <= 0 || !heldWithoutWaiting(place)) return 0;
        long workspace = place.workspaceId();
        long item = place.workPlaceId();
        int taken = 0;
        Instant now = clock.instant();
        for (var event : rows.lockPendingOrSkip(workspace, item, LIFETIME_SECONDS, limit, now)) {
            @Nullable String digest = event.getAdmissionDigest();
            @Nullable
            Reason refused = event.getExpired() ? Reason.EXPIRED : digest == null ? Reason.EVENT_MISMATCH : null;
            // Both the request and the record of a refusal check the review's key.
            if (!reviews.tryHoldKey(workspace, event.getReviewId())) continue;
            if (refused == null) {
                var review = new SealedReviewRef(
                        workspace, event.getReviewId(), event.getJobId(), Objects.requireNonNull(digest));
                refused = authority.refusal(place, review).orElse(null);
            }
            if (refused != null) {
                // While the review runs, its end would find no decision and leave a comment without its answer.
                if (running(event)) continue;
                if (rows.record(event.getId(), workspace, item, refused.name()) == 1)
                    endings.eventRefused(place, workspace, event.getReviewId(), refused);
                onWork.decided(workspace, event.getReviewId());
                taken++;
                continue;
            }
            UUID request = UUID.randomUUID();
            if (rows.openRequest(request, event.getId(), workspace, item, LIFETIME_SECONDS, now) != 1
                    || rows.queueAttempt(UUID.randomUUID(), request, workspace, item, now) != 1
                    || rows.markOpened(event.getId(), workspace, item, request) != 1) {
                throw new IllegalStateException("Mentor event " + event.getId() + " opened no single request");
            }
            taken++;
        }
        return taken;
    }

    private boolean running(MentorReviewRepository.Pending event) {
        return onWork.status(event.getWorkspaceId(), event.getReviewId())
                .filter(status -> !status.isTerminal())
                .isPresent();
    }

    /**
     * Leases the work place's next due attempt, or nothing while one of its attempts holds a live lease, another pass
     * holds the work place, or nothing is due. A claim never waits.
     */
    @Transactional
    public Optional<WorkPlaceAttemptLease> claim(ReviewScope.WorkPlace place, Duration lease) {
        // A lease that is already over would spend one of the attempt's claims on nothing.
        if (!lease.isPositive()) throw new IllegalArgumentException("A lease must last: " + lease);
        if (!heldWithoutWaiting(place)) return Optional.empty();
        long workspace = place.workspaceId();
        long item = place.workPlaceId();
        Instant now = clock.instant();
        if (rows.leased(workspace, item, now)) return Optional.empty();
        for (var due : rows.dueAttempts(workspace, item, MentorAttempt.MAX_CLAIMS, 2, now)) {
            if (rows.lockLiveRequestOrSkip(workspace, item, due.getRequest(), due.getVersion(), now)
                    .isEmpty()) continue;
            var request = rows.requestOf(workspace, item, OwnerKind.WORK_PLACE, due.getRequest())
                    .orElseThrow();
            // The review still runs: the attempt waits with no lease and no claim, out of the due listing meanwhile.
            if (rules.waiting(request)) {
                var _ = rows.postpone(workspace, item, due.getAttempt(), seconds(MentorAttempt.INPUT_RECHECK), now);
                continue;
            }
            UUID token = UUID.randomUUID();
            var leased = rows.leaseOrSkip(
                    workspace, item, due.getAttempt(), token, seconds(lease), MentorAttempt.MAX_CLAIMS, now);
            if (leased.isEmpty()) continue;
            var _ = rows.markRunning(workspace, item, due.getRequest());
            return Optional.of(new WorkPlaceAttemptLease(
                    place,
                    due.getAttempt(),
                    due.getRequest(),
                    due.getVersion(),
                    leased.get().getEpoch(),
                    token,
                    leased.get().getLeasedUntil(),
                    leased.get().getClaims() >= MentorAttempt.MAX_CLAIMS));
        }
        return Optional.empty();
    }

    /** {@link MentorAttempts#returnClaim} for a work place's lease. */
    @Transactional
    public void returnClaim(WorkPlaceAttemptLease lease) {
        if (!held(lease.place())) return;
        var _ = rows.returnClaim(lease, clock.instant());
    }

    /**
     * The control pass over the work place's live requests (R2 § 2.2): a request whose deadline passed expires; one
     * whose attempt ran out of work time, or out of claims after its lease lapsed, fails. Its work outcome is
     * {@code NOT_RUN}. It never waits. The candidate read takes no lock, so each request's rule is read again under its
     * lock, and that read decides.
     */
    @Transactional
    public int control(ReviewScope.WorkPlace place, int limit) {
        if (limit <= 0 || !heldWithoutWaiting(place)) return 0;
        long workspace = place.workspaceId();
        long item = place.workPlaceId();
        int settled = 0;
        Instant now = clock.instant();
        for (var candidate : rows.overdue(workspace, item, MentorAttempt.MAX_CLAIMS, limit, now)) {
            UUID request = candidate.getRequest();
            int version = candidate.getVersion();
            if (rows.lockLiveOrSkip(workspace, item, request, version).isEmpty()) continue;
            var overdue = rows.overdueHeld(workspace, item, request, version, MentorAttempt.MAX_CLAIMS, now);
            if (overdue.isEmpty()) continue;
            var rule = overdue.get();
            var reason = exhausted.reason(
                    MentorRequest.EndReason.valueOf(rule.getReason()), workspace, rule.getAttempt(), rule.getEpoch());
            var end = switch (reason) {
                case DEADLINE_PASSED -> MentorAttempt.EndReason.REQUEST_EXPIRED;
                case TIMED_OUT -> MentorAttempt.EndReason.TIMED_OUT;
                case ATTEMPTS_EXHAUSTED -> MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED;
                case PROVIDER_UNAVAILABLE -> MentorAttempt.EndReason.PROVIDER_UNAVAILABLE;
                default -> throw new IllegalStateException("The control pass never ends a request as " + reason);
            };
            var row = rows.requestOf(workspace, item, OwnerKind.WORK_PLACE, request)
                    .orElseThrow();
            if (!endings.tryHold(row)) continue;
            int live = rows.liveAttempts(workspace, item, request);
            if (rows.endLiveOrSkip(workspace, item, request, end.name(), now) < live) continue;
            var state = reason == MentorRequest.EndReason.DEADLINE_PASSED
                    ? MentorRequest.State.EXPIRED
                    : MentorRequest.State.FAILED;
            int ended = rows.settle(workspace, item, request, state.name(), reason.name(), null, now);
            settled += ended;
            if (ended != 1) continue;
            endings.requestEnded(row, reason, null);
            rules.settled(row, state);
        }
        return settled;
    }

    /**
     * Prepares the held attempt for its model call: the review must still be pinned to the work place by the event's
     * own job, the workspace's team AI rule must permit it, and the route is the one of a review about
     * the same people. The route is frozen once. A refusal fails the request. Database only.
     */
    @Transactional
    public PrepareResult prepare(WorkPlaceAttemptLease lease) {
        if (!held(lease.place())) return new PrepareResult.Lost();
        var found = holding(lease);
        if (found == null) return new PrepareResult.Lost();
        var request = found.request();
        var attempt = found.attempt();
        if (!found.state().getLive() || !found.state().getCurrent()) return new PrepareResult.Lost();
        var refused = rules.authorityRefusal(request, attempt);
        if (refused.isPresent()) return refuse(lease, request, End.failed(refused.get()));
        @Nullable FrozenRoute route = MentorAttempts.frozen(attempt);
        if (route == null) {
            switch (rules.admit(request, attempt)) {
                case RouteAdmission.Refused ignored -> {
                    return refuse(lease, request, End.failed(MentorRequest.EndReason.NOT_ADMITTED));
                }
                case RouteAdmission.Admitted(FrozenRoute admitted) -> {
                    if (rows.freeze(lease, admitted) != 1)
                        throw new IllegalStateException("The held attempt " + lease.attemptId() + " froze no route");
                    route = admitted;
                }
            }
        }
        return new PrepareResult.Prepared(route, List.of());
    }

    /** The sealed review that the lease's request answers, read under the work place's binding. */
    @Transactional
    public Optional<SealedReviewRef> sealed(WorkPlaceAttemptLease lease) {
        var place = lease.place();
        owners.ofWorkPlaceJob(place.workspaceId(), place.workPlaceId());
        return rows.requestOf(place.workspaceId(), place.workPlaceId(), OwnerKind.WORK_PLACE, lease.requestId())
                .map(rules::sealed);
    }

    /**
     * The terminal compare-and-set of the held attempt (R2 § 3), as a person's: it ends the attempt with
     * {@code outcome} and settles the request with the decision's work outcome, or ends it for the first rule that
     * comes before the outcome. The review's authority is checked again, and checked feedback is submitted for the
     * work in this transaction ({@link ReviewKindRules#committed}): a refused package throws
     * {@link OnWorkFeedback.Refused} and rolls the whole commit back. Database only.
     */
    @Transactional
    public CommitResult commit(WorkPlaceAttemptLease lease, Outcome outcome) {
        if (!(outcome instanceof Outcome.Reviewed) && !(outcome instanceof Outcome.Failed))
            throw new IllegalArgumentException("A work place's review does not end with " + outcome);
        if (!held(lease.place())) return new CommitResult.Lost();
        var place = lease.place();
        // Feedback preparation holds the review first, so the submit below waits for nothing after the request.
        var request = rows.requestOf(place.workspaceId(), place.workPlaceId(), OwnerKind.WORK_PLACE, lease.requestId())
                .orElse(null);
        if (request == null) return new CommitResult.Lost();
        var _ = onWork.hold(place.workspaceId(), Objects.requireNonNull(request.getReviewId()));
        var found = holding(lease);
        boolean stale = outcome instanceof Outcome.Failed(Refusal refusal) && refusal == Refusal.STALE_ATTEMPT;
        if (found == null || stale) return new CommitResult.Lost();
        request = found.request();
        var attempt = found.attempt();
        @Nullable
        End guarded = rules.authorityRefusal(request, attempt).map(End::failed).orElse(null);
        @Nullable End first = End.precedence(found.state());
        End end = first != null ? first : guarded != null ? guarded : End.of(outcome);
        if (rows.endHeld(lease, end.attempt().name(), found.now()) != 1)
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        var state = MentorRequest.State.valueOf(found.state().getRequestState());
        MentorRequest.@Nullable State settled = end.request();
        if (settled != null) {
            MentorRequest.@Nullable EndReason reason = end.reason();
            @Nullable
            ReviewDecision decision = outcome instanceof Outcome.Reviewed(ReviewDecision reviewed, var _, var _)
                            && end.attempt() == MentorAttempt.EndReason.ANSWERED
                    ? reviewed
                    : null;
            if (rows.settle(
                            place.workspaceId(),
                            place.workPlaceId(),
                            lease.requestId(),
                            settled.name(),
                            reason == null ? null : reason.name(),
                            decision,
                            found.now())
                    != 1) throw new IllegalStateException("The held request " + lease.requestId() + " did not settle");
            endings.requestEnded(request, reason, decision);
            state = settled;
        }
        rules.committed(request, attempt, outcome, state);
        return new CommitResult.Settled(end.attempt(), state);
    }

    /**
     * The dispatch fence of a work place's model call, in the caller's transaction, which holds the copy fence: the
     * sealed review, while the attempt still holds this lease epoch on its frozen route, its request is live, and the
     * review is still pinned to the work place under the team AI rule, in a workspace that is still active. It holds
     * the workspace and the work place's lock, so a suspension and the commit wait for the send. It reads the time only
     * after the lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SealedReviewRef> current(
            ReviewScope.WorkPlace place,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        long workspace = place.workspaceId();
        long item = place.workPlaceId();
        if (!workspaces.holdActive(workspace)) return Optional.empty();
        owners.ofWorkPlaceJob(workspace, item);
        var _ = rows.lock(workspace, item);
        var request = rows.requestOfAttempt(workspace, item, attemptId)
                .flatMap(id -> rows.requestOf(workspace, item, OwnerKind.WORK_PLACE, id))
                .orElse(null);
        var attempt =
                rows.attemptOf(workspace, item, OwnerKind.WORK_PLACE, attemptId).orElse(null);
        if (request == null
                || attempt == null
                || rules.authorityRefusal(request, attempt).isPresent()
                || !rows.leaseLive(
                        workspace, item, attemptId, leaseEpoch, catalog.name(), modelId, connectionId, clock.instant()))
            return Optional.empty();
        return Optional.ofNullable(rules.sealed(request));
    }

    /** The request and attempt under their locks, with where the lease stands; null when the lease no longer holds. */
    private @Nullable Holding holding(WorkPlaceAttemptLease lease) {
        var place = lease.place();
        long workspace = place.workspaceId();
        long item = place.workPlaceId();
        if (rows.lockRequest(workspace, item, lease.requestId()).isEmpty()
                || rows.lockAttempt(workspace, item, lease.requestId(), lease.attemptId())
                        .isEmpty()) return null;
        Instant now = clock.instant();
        var state = rows.held(workspace, item, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken(), now)
                .orElse(null);
        if (state == null || !state.getHeld()) return null;
        return new Holding(
                rows.requestOf(workspace, item, OwnerKind.WORK_PLACE, lease.requestId())
                        .orElseThrow(),
                rows.attemptOf(workspace, item, OwnerKind.WORK_PLACE, lease.attemptId())
                        .orElseThrow(),
                state,
                now);
    }

    /** A prepare refusal fails the request, so {@code end} names its state and reason. */
    private PrepareResult refuse(WorkPlaceAttemptLease lease, MentorRequest request, End end) {
        // The next claim refuses it again.
        if (!endings.tryHold(request)) return new PrepareResult.Lost();
        var place = lease.place();
        var state = Objects.requireNonNull(end.request());
        var reason = Objects.requireNonNull(end.reason());
        Instant now = clock.instant();
        if (rows.settle(
                                place.workspaceId(),
                                place.workPlaceId(),
                                lease.requestId(),
                                state.name(),
                                reason.name(),
                                null,
                                now)
                        != 1
                || rows.endHeld(lease, end.attempt().name(), now) != 1)
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        endings.requestEnded(request, reason, null);
        rules.settled(request, state);
        return new PrepareResult.Refused(end.attempt(), state);
    }

    /** The copy fence, the workspace and the work place's lock, each without waiting, after the binding. */
    private boolean heldWithoutWaiting(ReviewScope.WorkPlace place) {
        if (!copies.tryHoldForCapture() || workspaces.tryHold(place.workspaceId()) != WorkspaceLocks.Hold.ACTIVE)
            return false;
        owners.ofWorkPlaceJob(place.workspaceId(), place.workPlaceId());
        return rows.tryLock(place.workspaceId(), place.workPlaceId());
    }

    /** The copy fence, the workspace and the work place's lock, waited for. */
    private boolean held(ReviewScope.WorkPlace place) {
        copies.holdForCapture();
        if (!workspaces.holdActive(place.workspaceId())) return false;
        owners.ofWorkPlaceJob(place.workspaceId(), place.workPlaceId());
        var _ = rows.lock(place.workspaceId(), place.workPlaceId());
        return true;
    }

    private record Holding(
            MentorRequest request, MentorAttempt attempt, MentorAttemptRepository.Held state, Instant now) {}
}
