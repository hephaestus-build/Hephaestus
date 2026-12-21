package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.seconds;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptRepository.DispatchTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Leases the mentor's attempts and proves a lease before each model call. Every method binds one account and takes the
 * account's request before its attempt, in separate statements. Nothing here calls a model or a provider.
 *
 * <p>The limits that matter hold across replicas: a claim holds the account's owner row while it counts the running
 * leases of the account's own questions. One lease is always left for a question, because background work holds at most
 * one. A review is limited by itself: one lease for each review, whatever the person's own questions do, because its
 * feedback for the work belongs to everyone who can read the work (ADR 0160, amendment of 2026-12-14, item 1).
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorAttempts implements PersonalAttemptLeases {
    /** Running leases per account for the person's own questions, across replicas. */
    static final int OWNER_LEASES = 2;

    /**
     * Running background leases per account for the person's own questions, so background work never takes the last
     * lease.
     */
    static final int OWNER_BACKGROUND = 1;

    private final MentorAttemptRepository attempts;
    private final PersonDataCopyFence copies;
    private final WorkspaceLocks workspaces;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;
    private final MentorAuthorization authorization;
    private final MentorSourceEvidence evidence;
    private final List<MentorRequestKindRules> kinds;
    private final MentorReviewSignals signals;
    private final ExhaustedClaims exhausted;

    /**
     * Leases up to {@code limit} due attempts of the class for one account. A claim never waits: a held owner row, request
     * or attempt is skipped, and the next pass takes it. It also ends the account's attempts that a newer version
     * replaced, unless a lease still holds them.
     */
    @Transactional
    public List<AttemptLease> claim(long account, WorkClass workClass, int limit, Duration lease) {
        return claimOf(account, null, workClass, limit, lease);
    }

    /** {@link #claim}, of the requests of one kind only, so a runner never takes work that another kind owns. */
    @Transactional
    public List<AttemptLease> claim(
            long account, MentorRequest.Kind kind, WorkClass workClass, int limit, Duration lease) {
        return claimOf(account, kind, workClass, limit, lease);
    }

    // Self-invocation bypasses Spring's transactional proxy, so both claims share this one body.
    private List<AttemptLease> claimOf(
            long account, MentorRequest.@Nullable Kind kind, WorkClass workClass, int limit, Duration lease) {
        // A lease that is already over would spend one of the attempt's claims on nothing.
        if (!lease.isPositive()) throw new IllegalArgumentException("A lease must last: " + lease);
        if (limit <= 0 || !fence.holdForAccountWrite(account)) return List.of();
        owners.ofJob(account);
        if (attempts.lockOwnerOrSkip(account).isEmpty()) return List.of();
        long room = limit;
        // The unique attempt of a request version already allows one lease for each review. The person's own questions
        // neither hold a review back nor lose room to it.
        if (kind != MentorRequest.Kind.REVIEW) {
            var live = attempts.liveLeases(account);
            room = Math.min(room, OWNER_LEASES - live.getTotal());
            if (workClass == WorkClass.BACKGROUND) room = Math.min(room, OWNER_BACKGROUND - live.getBackground());
        }
        var leases = new ArrayList<AttemptLease>();
        // A few more candidates than room, so a skipped row does not leave a lease unclaimed this pass.
        var candidates = room <= 0
                ? List.<MentorAttemptRepository.Due>of()
                : attempts.due(
                        account,
                        workClass.name(),
                        kind == null ? null : kind.name(),
                        MentorAttempt.MAX_CLAIMS,
                        (int) room * 2);
        for (var due : candidates) {
            if (leases.size() == room) break;
            if (attempts.lockLiveRequestOrSkip(account, due.getRequest(), due.getVersion())
                    .isEmpty()) continue;
            var request = attempts.requestOf(account, OwnerKind.PERSONAL, due.getRequest())
                    .orElseThrow();
            @Nullable MentorRequestKindRules rules = rules(request.getKind());
            // Another post already answers the request's source (reply coverage): no attempt starts, and the kind
            // writes what it writes for an answered request, which for a question is no answer.
            if (rules != null && rules.answeredElsewhere(request)) {
                if (endAnsweredElsewhere(account, request.getId())) {
                    rules.settled(request, MentorRequest.State.ANSWERED);
                }
                continue;
            }
            // The request's input is not final yet, such as a sealed review whose job still runs: its queued attempt
            // waits one recheck with no lease and no claim, so it leaves the due listings meanwhile.
            if (rules != null && rules.waiting(request)) {
                var _ = attempts.postpone(account, due.getAttempt(), seconds(MentorAttempt.INPUT_RECHECK));
                continue;
            }
            UUID token = UUID.randomUUID();
            var leased =
                    attempts.leaseOrSkip(account, due.getAttempt(), token, seconds(lease), MentorAttempt.MAX_CLAIMS);
            if (leased.isEmpty()) continue;
            var _ = attempts.markRunning(account, due.getRequest());
            leases.add(new AttemptLease(
                    account,
                    due.getAttempt(),
                    due.getRequest(),
                    due.getVersion(),
                    workClass,
                    leased.get().getEpoch(),
                    token,
                    leased.get().getLeasedUntil()));
        }
        // After the request locks above, so the claim keeps the request before the attempt.
        var _ = attempts.endStaleOrSkip(account);
        return leases;
    }

    /**
     * Ends the person's question that another post answers (reply coverage). It locks the request, then ends its live
     * attempts {@code ALREADY_ANSWERED} and the request {@code ANSWERED} with that reason. An attempt that another
     * transition holds leaves the request live: the next claim finds the coverage again. A settled request keeps its
     * end. It runs in the caller's transaction, which has bound the person.
     *
     * @return whether the request ended now
     */
    private boolean endAnsweredElsewhere(long account, UUID request) {
        if (attempts.lockRequest(account, request).isEmpty()) return false;
        String reason = MentorRequest.EndReason.ALREADY_ANSWERED.name();
        int live = attempts.liveAttempts(account, request);
        if (attempts.endLiveOrSkip(account, request, MentorAttempt.EndReason.ALREADY_ANSWERED.name()) < live) {
            return false;
        }
        return attempts.settle(account, request, MentorRequest.State.ANSWERED.name(), reason, null) == 1;
    }

    /**
     * Ends the attempts of a request that its person stops or deletes, so their leases are free for the next question at
     * once, and the holder of one loses it. It waits for a prepare, a renew or a grant that holds the request or the
     * attempt. The caller bound the account and holds its owner row, and stops the request after this.
     *
     * @return whether the request was still live
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean endLive(long account, UUID request) {
        if (attempts.lockRequest(account, request).isEmpty()) return false;
        var _ = attempts.endLive(account, request, MentorAttempt.EndReason.FENCED.name());
        return !attempts.requestOf(account, OwnerKind.PERSONAL, request)
                .orElseThrow()
                .getState()
                .settled();
    }

    /**
     * Extends a lease that still runs while its request is live at its version; false when the holder lost it. It holds
     * the attempt before the update reads the time, so a lease that lapsed while the lock waited is not extended.
     */
    @Transactional
    public boolean renew(AttemptLease lease, Duration duration) {
        long account = lease.accountId();
        owners.ofJob(account);
        if (holdWorkspace(lease) == null || !fence.holdForAccountWrite(account)) return false;
        if (attempts.shareLiveRequest(account, lease.requestId(), lease.requestVersion())
                        .isEmpty()
                || attempts.lockHeldLease(account, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken())
                        .isEmpty()) return false;
        return attempts.renew(account, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken(), seconds(duration))
                == 1;
    }

    /**
     * The control pass over one account's live requests of one kind (R2 § 2.2). A request whose deadline passed expires;
     * one whose current attempt ran out of work time, or out of claims after its lease lapsed, fails. Its attempts end
     * first, and the request settles only once none is left. A review request records every outcome as not run. It
     * never waits: a held owner row, request or attempt leaves that request to the next pass. The candidate read takes
     * no lock, so the pass reads each request's rule again after it holds the request, and that read decides.
     *
     * <p>An account whose writes the fence refuses still has its work ended: an ending writes no content, as intake
     * still records a refused author's events. No claim, prepare or commit takes a question of such an account, so its
     * time runs out here, and the request says that its asker is unavailable. Only an account whose writes the fence
     * admits gets the effects that the kind writes for a settled request.
     */
    @Transactional
    public int control(long account, MentorRequest.Kind kind, int limit) {
        if (limit <= 0) return 0;
        boolean writable = fence.holdForAccountWrite(account);
        owners.ofJob(account);
        if (attempts.lockOwnerOrSkip(account).isEmpty()) return 0;
        @Nullable MentorRequestKindRules rules = rules(kind);
        int settled = 0;
        for (var candidate : attempts.overdue(account, kind.name(), MentorAttempt.MAX_CLAIMS, limit)) {
            UUID request = candidate.getRequest();
            int version = candidate.getVersion();
            if (attempts.lockLiveOrSkip(account, request, version).isEmpty()) continue;
            var overdue = attempts.overdueHeld(account, request, version, MentorAttempt.MAX_CLAIMS);
            if (overdue.isEmpty()) continue;
            var rule = overdue.get();
            var reason = exhausted.reason(
                    MentorRequest.EndReason.valueOf(rule.getReason()),
                    rule.getWorkspace(),
                    rule.getAttempt(),
                    rule.getEpoch());
            var end = switch (reason) {
                case DEADLINE_PASSED -> MentorAttempt.EndReason.REQUEST_EXPIRED;
                case TIMED_OUT -> MentorAttempt.EndReason.TIMED_OUT;
                case ATTEMPTS_EXHAUSTED -> MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED;
                case PROVIDER_UNAVAILABLE -> MentorAttempt.EndReason.PROVIDER_UNAVAILABLE;
                default -> throw new IllegalStateException("The control pass never ends a request as " + reason);
            };
            int live = attempts.liveAttempts(account, request);
            if (attempts.endLiveOrSkip(account, request, end.name()) < live) continue;
            if (!writable && kind == MentorRequest.Kind.MESSAGE) reason = MentorRequest.EndReason.OWNER_UNAVAILABLE;
            var state = reason == MentorRequest.EndReason.DEADLINE_PASSED
                    ? MentorRequest.State.EXPIRED
                    : MentorRequest.State.FAILED;
            var row = attempts.requestOf(account, OwnerKind.PERSONAL, request).orElseThrow();
            var settlement = Settlement.of(row, state, reason, null);
            if (!settle(account, row, settlement)) continue;
            settled++;
            // A review whose work was stored ends answered: the outage ended only its page.
            exhausted.ended(new ReviewScope.Personal(account), Objects.requireNonNull(settlement.reason()));
            if (writable && rules != null) rules.settled(row, state);
        }
        return settled;
    }

    /**
     * Prepares a held attempt for its model calls (R2 § 5): the request's owner must still be allowed to have it
     * answered, and the request kind admits the route that the calls use. The route is frozen once; a reclaimed attempt
     * keeps the route an earlier claim froze. A refusal ends the attempt, fails the request and writes what the kind
     * writes for it. Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace shared, the account's write fence, the request, the attempt,
     * then what the kind's authority, admission and settlement take. A refusal settles the request, so prepare locks
     * it for update. Upgrading a share lock could deadlock with another holder's share lock on the same request.
     */
    @Transactional
    public PrepareResult prepare(AttemptLease lease) {
        long account = lease.accountId();
        copies.holdForCapture();
        owners.ofJob(account);
        if (holdWorkspace(lease) == null || !fence.holdForAccountWrite(account)) return new PrepareResult.Lost();
        if (attempts.lockRequest(account, lease.requestId()).isEmpty()
                || attempts.lockAttempt(account, lease.attemptId()).isEmpty()) return new PrepareResult.Lost();
        var held = attempts.held(account, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        // A request that settled or moved is ended by the claim and the control pass, which never wait.
        if (!held.getHeld() || !held.getLive() || !held.getCurrent()) {
            return new PrepareResult.Lost();
        }
        var request = attempts.requestOf(account, OwnerKind.PERSONAL, lease.requestId())
                .orElseThrow();
        var attempt = attempts.attemptOf(account, OwnerKind.PERSONAL, lease.attemptId())
                .orElseThrow();
        @Nullable MentorRequestKindRules rules = rules(request.getKind());
        @Nullable
        End refused =
                rules == null ? End.failed(MentorRequest.EndReason.NOT_ADMITTED) : authority(rules, request, attempt);
        if (refused != null) return refuse(lease, refused, request, rules);
        @Nullable FrozenRoute route = frozen(attempt);
        if (route == null) {
            switch (Objects.requireNonNull(rules).admit(request, attempt)) {
                case RouteAdmission.Refused(String code) -> {
                    return refuse(lease, End.notAdmitted(code), request, rules);
                }
                case RouteAdmission.Admitted(FrozenRoute admitted) -> {
                    if (attempts.freeze(lease, admitted) != 1) {
                        throw new IllegalStateException("The held attempt " + lease.attemptId() + " froze no route");
                    }
                    route = admitted;
                }
            }
        }
        // Each claim reads its packet again, in this transaction, so what it read is recorded before any call.
        return new PrepareResult.Prepared(route, Objects.requireNonNull(rules).packetItems(request, attempt));
    }

    /**
     * The terminal compare-and-set of a held attempt (R2 § 3): it ends the attempt with {@code outcome} and settles the
     * request, or ends it for the first rule that § 2.2 puts before the outcome. A lease that no longer holds the attempt
     * writes nothing. The request kind rechecks the owner's authority and what the attempt read, then writes what the
     * outcome carries, in this transaction. Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace shared, the account's write fence, the owner row,
     * what the kind locks before the request ({@link MentorRequestKindRules#holdSources}), the request, the attempt,
     * then what the kind takes. The lease is checked before the kind's guards, so a holder that lost it learns only
     * that. An outcome of another kind than the request's is refused before the owner row.
     */
    @Transactional
    public CommitResult commit(AttemptLease lease, Outcome outcome) {
        return write(lease, outcome, false);
    }

    /**
     * Stores the work's part of a held review and submits its feedback, as {@link #commit} would, and leaves the attempt
     * leased for the person's practice page. What follows for the page cannot undo it, and no later claim asks for it
     * again ({@link MentorReviewIntakePass#workKept}). A rule that ends the attempt before its outcome ends it here too,
     * with nothing stored.
     */
    @Transactional
    public CommitResult keepWork(AttemptLease lease, Outcome.Reviewed work) {
        return write(lease, work, true);
    }

    // Self-invocation bypasses Spring's transactional proxy, so both writes share this one body.
    private CommitResult write(AttemptLease lease, Outcome outcome, boolean keepsLease) {
        long account = lease.accountId();
        copies.holdForCapture();
        owners.ofJob(account);
        var answers = holdWorkspace(lease);
        if (answers == null || !fence.holdForAccountWrite(account)) return new CommitResult.Lost();
        var kind = MentorRequest.Kind.valueOf(answers.getKind());
        boolean review = kind == MentorRequest.Kind.REVIEW;
        if ((outcome instanceof Outcome.Reviewed) != review && !(outcome instanceof Outcome.Failed))
            throw new IllegalArgumentException("A " + kind + " request does not end with " + outcome);
        @Nullable MentorRequestKindRules rules = rules(kind);
        if (attempts.lockOwner(account).isEmpty()) return new CommitResult.Lost();
        if (rules != null) rules.holdSources(account, lease.requestId());
        if (attempts.lockRequest(account, lease.requestId()).isEmpty()
                || attempts.lockAttempt(account, lease.attemptId()).isEmpty()) return new CommitResult.Lost();
        var held = attempts.held(account, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        boolean stale = outcome instanceof Outcome.Failed(Refusal refusal) && refusal == Refusal.STALE_ATTEMPT;
        if (!held.getHeld() || stale) return new CommitResult.Lost();
        var request = attempts.requestOf(account, OwnerKind.PERSONAL, lease.requestId())
                .orElseThrow();
        var attempt = attempts.attemptOf(account, OwnerKind.PERSONAL, lease.attemptId())
                .orElseThrow();
        @Nullable
        End guarded = rules == null
                ? End.failed(MentorRequest.EndReason.AUTHORIZATION_CHANGED)
                : guards(rules, request, attempt, outcome);
        @Nullable End first = End.precedence(held);
        if (keepsLease && first == null && guarded == null && outcome instanceof Outcome.Reviewed work) {
            if (attempts.keepWork(account, lease.requestId(), work.decision()) != 1) {
                throw new IllegalStateException("The held request " + lease.requestId() + " kept no work");
            }
            Objects.requireNonNull(rules).workKept(request, work);
            return new CommitResult.WorkKept();
        }
        End end = first != null ? first : guarded != null ? guarded : End.of(outcome);
        if (attempts.endHeld(lease, end.attempt().name()) != 1) {
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        }
        var state = MentorRequest.State.valueOf(held.getRequestState());
        var stored = state;
        MentorRequest.@Nullable State settled = end.request();
        if (settled != null) {
            @Nullable
            ReviewDecision decision = outcome instanceof Outcome.Reviewed(ReviewDecision d, var _, var _)
                            && end.attempt() == MentorAttempt.EndReason.ANSWERED
                    ? d
                    : null;
            var settlement = Settlement.of(request, settled, end.reason(), decision);
            if (!settle(account, request, settlement)) {
                throw new IllegalStateException("The held request " + lease.requestId() + " did not settle");
            }
            state = settled;
            stored = settlement.state();
        }
        // The kind writes by this attempt's own end: a request that is answered by its kept work takes no page that
        // this attempt was refused.
        if (rules != null) rules.committed(request, attempt, outcome, state);
        return new CommitResult.Settled(end.attempt(), stored);
    }

    /** Settles the live request, and reports a review's end; false when it had already settled. */
    private boolean settle(long account, MentorRequest request, Settlement to) {
        MentorRequest.@Nullable EndReason reason = to.reason();
        if (attempts.settle(
                        account,
                        request.getId(),
                        to.state().name(),
                        reason == null ? null : reason.name(),
                        to.decision())
                != 1) return false;
        if (request.getKind() == MentorRequest.Kind.REVIEW)
            signals.requestEnded(account, request.getId(), to.state(), reason, to.decision());
        return true;
    }

    /**
     * How a request settles. A review whose work's part is stored has its answer, so whatever ended the attempt later
     * ended only the person's page: the request is answered, the stored work outcome stands, and an undecided page is
     * {@code NOT_RUN}. The attempt keeps its own end reason, which says why.
     */
    private record Settlement(
            MentorRequest.State state,
            MentorRequest.@Nullable EndReason reason,
            @Nullable ReviewDecision decision) {
        static Settlement of(
                MentorRequest request,
                MentorRequest.State state,
                MentorRequest.@Nullable EndReason reason,
                @Nullable ReviewDecision decision) {
            @Nullable ReviewOutcome work = request.getWorkOutcome();
            if (work == null) return new Settlement(state, reason, decision);
            return new Settlement(
                    MentorRequest.State.ANSWERED,
                    MentorRequest.EndReason.REVIEWED,
                    new ReviewDecision(
                            work,
                            decision == null ? null : decision.advice(),
                            ReviewOutcome.NO_CHECK_IN,
                            null,
                            request.getWorkRefusal()));
        }
    }

    /**
     * The account's personal attempt while a live lease holds it at its request's version, shared until the caller's
     * transaction ends, so a claim, renew or commit that would fence it waits. Empty once it is fenced. It locks the
     * lease that the attempt names now, and reads the time only after the lock, as {@link #isCurrent} does, so a lease
     * that lapsed or was reclaimed while the lock waited is not live. It runs in the caller's transaction, which the
     * basis writes require.
     */
    Optional<MentorAttempt> shareLivePersonal(long account, UUID attempt) {
        @Nullable
        MentorAttempt held =
                attempts.attemptOf(account, OwnerKind.PERSONAL, attempt).orElse(null);
        @Nullable UUID token = held == null ? null : held.getLeaseToken();
        if (held == null
                || token == null
                || attempts.shareHeldLease(account, attempt, held.getLeaseEpoch(), token)
                        .isEmpty()
                || !attempts.leaseLive(account, attempt)) return Optional.empty();
        return Optional.of(held);
    }

    /** The request that the account's attempt answers. It locks nothing; the request never changes after intake. */
    Optional<UUID> requestOf(long account, UUID attempt) {
        return attempts.answers(account, attempt).map(MentorAttemptRepository.Answers::getRequest);
    }

    /**
     * A purge holds the request when its membership deletion updates the account. Wait for the workspace before
     * either row. Only the stored request can name the workspace that the lease must share. A question outside a
     * workspace has no workspace to wait for.
     */
    private MentorAttemptRepository.@Nullable Answers holdWorkspace(AttemptLease lease) {
        var answers = attempts.answers(lease.accountId(), lease.attemptId()).orElse(null);
        if (answers == null || !answers.getRequest().equals(lease.requestId())) return null;
        @Nullable Long workspace = answers.getWorkspaceId();
        return workspace == null || workspaces.holdActive(workspace) ? answers : null;
    }

    /** A prepare refusal always fails the request, so {@code end} names its state and reason. */
    private PrepareResult refuse(
            AttemptLease lease, End end, MentorRequest request, @Nullable MentorRequestKindRules rules) {
        var state = Objects.requireNonNull(end.request());
        var reason = Objects.requireNonNull(end.reason());
        var settlement = Settlement.of(request, state, reason, null);
        if (!settle(lease.accountId(), request, settlement)
                || attempts.endHeld(lease, end.attempt().name()) != 1) {
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        }
        if (rules != null) rules.settled(request, state);
        return new PrepareResult.Refused(end.attempt(), settlement.state());
    }

    /**
     * The owner's authority, then what the attempt read, then whether another post already answers an answer's source:
     * the first end they call for, or null when all hold.
     */
    static @Nullable End guards(
            MentorRequestKindRules rules, MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        @Nullable End refused = authority(rules, request, attempt);
        if (refused != null) return refused;
        boolean read = outcome instanceof Outcome.Answered
                || outcome instanceof Outcome.TeamAnswered
                || outcome instanceof Outcome.Reviewed
                || outcome instanceof Outcome.TeamReviewed;
        if (read && !rules.basisCurrent(request, attempt, outcome))
            return End.failed(MentorRequest.EndReason.BASIS_CHANGED);
        if (outcome instanceof Outcome.Answered && rules.answeredElsewhere(request)) return End.alreadyAnswered();
        return null;
    }

    static @Nullable End authority(MentorRequestKindRules rules, MentorRequest request, MentorAttempt attempt) {
        return rules.authorityRefusal(request, attempt).map(End::failed).orElse(null);
    }

    private @Nullable MentorRequestKindRules rules(MentorRequest.Kind kind) {
        return kinds.stream()
                .filter(rules -> rules.kind() == kind && rules.serves(OwnerKind.PERSONAL))
                .findFirst()
                .orElse(null);
    }

    /** The route that the attempt froze, or null before its first prepare. */
    static @Nullable FrozenRoute frozen(MentorAttempt attempt) {
        AttemptCredential.@Nullable PayerKind payer = attempt.getRoutePayer();
        if (payer == null) return null;
        // A reclaim rebuilds the route that the first claim froze, the personal terms included.
        FrozenRoute.@Nullable PersonalTerms personal = payer == AttemptCredential.PayerKind.PERSONAL_PURSE
                ? new FrozenRoute.PersonalTerms(
                        Objects.requireNonNull(attempt.getRouteTier()),
                        Objects.requireNonNull(attempt.getRoutePriceId()),
                        Objects.requireNonNull(attempt.getRouteContextWindowTokens()),
                        Objects.requireNonNull(attempt.getRouteMaxOutputTokens()))
                : null;
        return new FrozenRoute(
                FrozenRoute.Payer.valueOf(payer.name()),
                attempt.getRouteWorkspaceId(),
                Objects.requireNonNull(attempt.getRouteModelCatalog()),
                Objects.requireNonNull(attempt.getRouteModelId()),
                Objects.requireNonNull(attempt.getRouteConnectionId()),
                personal);
    }

    /** How an attempt ends, and how its request settles: a null request state leaves the request as it is. */
    record End(
            MentorAttempt.EndReason attempt,
            MentorRequest.@Nullable State request,
            MentorRequest.@Nullable EndReason reason) {

        /** The request failed for {@code reason}; a consent change ends the attempt the same way (R2 § 2.3). */
        static End failed(MentorRequest.EndReason reason) {
            var attempt = switch (reason) {
                case CONSENT_CHANGED -> MentorAttempt.EndReason.CONSENT_CHANGED;
                case NOT_ADMITTED, TEAM_AI_NOT_PERMITTED -> MentorAttempt.EndReason.NOT_ADMITTED;
                case BASIS_CHANGED -> MentorAttempt.EndReason.BASIS_CHANGED;
                case TEMPORARY -> MentorAttempt.EndReason.TEMPORARY;
                case LIMIT_REACHED -> MentorAttempt.EndReason.LIMIT_REACHED;
                case PROVIDER_REFUSED -> MentorAttempt.EndReason.PROVIDER_REFUSED;
                case PROVIDER_UNAVAILABLE -> MentorAttempt.EndReason.PROVIDER_UNAVAILABLE;
                case REVIEW_NOT_COMPLETED -> MentorAttempt.EndReason.REVIEW_NOT_COMPLETED;
                case ATTEMPTS_EXHAUSTED -> MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED;
                default -> MentorAttempt.EndReason.AUTHORIZATION_CHANGED;
            };
            return new End(attempt, MentorRequest.State.FAILED, reason);
        }

        /**
         * No route was admitted. An asker who became unavailable is the request's own reason, so nobody takes it for a
         * setting that someone still has to make.
         */
        static End notAdmitted(String code) {
            return new End(
                    MentorAttempt.EndReason.NOT_ADMITTED,
                    MentorRequest.State.FAILED,
                    code.equals(PersonalReadiness.PERSON_UNAVAILABLE.name())
                            ? MentorRequest.EndReason.OWNER_UNAVAILABLE
                            : MentorRequest.EndReason.NOT_ADMITTED);
        }

        /**
         * § 2.2's rules that come before any outcome: the request settled or moved on. Its deadline is not among them:
         * every attempt's work deadline falls at or before its request's, and a held lease needs a work deadline still
         * ahead, so a held attempt's request has not expired. The control pass expires it once the lease is gone.
         */
        static @Nullable End precedence(MentorAttemptRepository.Held held) {
            if (!held.getLive()) return new End(MentorAttempt.EndReason.FENCED, null, null);
            if (!held.getCurrent()) return new End(MentorAttempt.EndReason.VERSION_STALE, null, null);
            return null;
        }

        /** Another post already answers the source, so the request is answered and this attempt posts nothing. */
        static End alreadyAnswered() {
            return new End(
                    MentorAttempt.EndReason.ALREADY_ANSWERED,
                    MentorRequest.State.ANSWERED,
                    MentorRequest.EndReason.ALREADY_ANSWERED);
        }

        static End of(Outcome outcome) {
            return switch (outcome) {
                case Outcome.Answered _, Outcome.TeamAnswered _ ->
                    new End(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED, null);
                // A team's seal post ends its request as any review decision does; its writes are the team commit's.
                case Outcome.Reviewed _, Outcome.TeamReviewed _ ->
                    new End(
                            MentorAttempt.EndReason.ANSWERED,
                            MentorRequest.State.ANSWERED,
                            MentorRequest.EndReason.REVIEWED);
                case Outcome.Continued ignored ->
                    new End(MentorAttempt.EndReason.CONTINUED, MentorRequest.State.CONTINUED, null);
                case Outcome.Failed(Refusal refusal) ->
                    failed(
                            switch (refusal) {
                                case CONSENT_CHANGED, PERSON_UNAVAILABLE -> MentorRequest.EndReason.CONSENT_CHANGED;
                                case AUTHORIZATION_CHANGED -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
                                case NOT_ADMITTED -> MentorRequest.EndReason.NOT_ADMITTED;
                                case LIMITS_CHANGED -> MentorRequest.EndReason.LIMIT_REACHED;
                                case PROVIDER_REFUSED -> MentorRequest.EndReason.PROVIDER_REFUSED;
                                // Both calls were made and neither reply passed: no later claim calls again.
                                case ANSWER_INVALID -> MentorRequest.EndReason.ATTEMPTS_EXHAUSTED;
                                case BASIS_CHANGED -> MentorRequest.EndReason.BASIS_CHANGED;
                                default -> MentorRequest.EndReason.TEMPORARY;
                            });
            };
        }
    }

    /**
     * The dispatch fence shares the workspace in the caller's transaction before it checks a review or a question.
     * For a question it rechecks the stored authority, which holds the revocation writers' guards.
     * It then holds the Slack store's row of the question, the source, the request and the
     * attempt, in that order, against a delete, an edit, a Stop, a reclaim and the commit. Every writer that revokes or
     * erases takes these in the same order: authority, then the provider store, then the mentor rows. Only a Slack
     * question can pass, and it also needs a fresh observation of the asker, bound at this lease epoch. Database only. A
     * busy authority guard is no refusal: it fails the caller's transaction with a {@link CannotAcquireLockException},
     * and the caller checks again later. It reads the lease time only after it holds the attempt, so a lease that lapsed
     * while the lock waited is not current.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean current(AttemptCredential credential) {
        return dispatchable(credential);
    }

    /** {@link #current}, in the caller's transaction, for this class's own callers. */
    private boolean dispatchable(AttemptCredential credential) {
        long account = credential.accountId();
        owners.ofJob(account);
        var answers = attempts.answers(account, credential.attemptId()).orElse(null);
        if (answers == null) return false;
        // A question outside a workspace calls its model under its own credential, never under this check.
        @Nullable Long workspace = answers.getWorkspaceId();
        if (workspace == null || !workspaces.holdActive(workspace)) return false;
        if (MentorRequest.Kind.valueOf(answers.getKind()) == MentorRequest.Kind.REVIEW) {
            return reviewCurrent(credential, answers);
        }
        var found = attempts.dispatchTarget(account, credential.attemptId());
        if (found.isEmpty()) return false;
        var target = found.get();
        var audience = audience(target);
        boolean checked = switch (audience.transport()) {
            case SLACK -> true;
            // No intake opens an app question yet. It refuses until the app intake (A1) brings its own checks.
            case APP -> false;
        };
        if (!checked) return false;
        var recheck = authorization.recheck(stamp(account, target), audience);
        if (recheck == MentorAuthorization.Recheck.BUSY) {
            throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        // An ended personal grant is no refusal: the attempt goes on with the default closed list.
        if (recheck != MentorAuthorization.Recheck.CURRENT && recheck != MentorAuthorization.Recheck.GRANT_ENDED) {
            return false;
        }
        if (storeShowsDeleted(target)) return false;
        if (attempts.shareLiveSource(account, target.getSource()).isEmpty()) return false;
        if (attempts.shareLiveRequest(account, target.getRequest(), target.getVersion())
                        .isEmpty()
                || attempts.shareHeldLease(
                                account, credential.attemptId(), credential.leaseEpoch(), credential.leaseToken())
                        .isEmpty()) return false;
        return attempts.observedOnRoute(credential, seconds(ProviderObservation.FRESH_FOR))
                .orElse(false);
    }

    /**
     * {@link #current} for the model call of a personal review attempt that the proxy names by its id and lease epoch:
     * the credential takes the lease token from the attempt row. A new claim always takes a new epoch, so the epoch
     * alone names one claim. The payer is the review's workspace, named by the workspace route. False when the attempt
     * holds no lease.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean currentReview(long account, UUID attemptId, long leaseEpoch, FrozenRoute route) {
        owners.ofJob(account);
        @Nullable
        MentorAttempt held =
                attempts.attemptOf(account, OwnerKind.PERSONAL, attemptId).orElse(null);
        @Nullable UUID token = held == null ? null : held.getLeaseToken();
        return token != null
                && dispatchable(new AttemptCredential(
                        account,
                        attemptId,
                        leaseEpoch,
                        token,
                        route.catalog(),
                        route.modelId(),
                        route.connectionId(),
                        AttemptCredential.PayerKind.WORKSPACE,
                        Objects.requireNonNull(route.workspaceId())));
    }

    /**
     * Whether a personal attempt's credential still holds its lease, in the caller's grant transaction: the same claim,
     * a lease that has not lapsed by the database clock, a live request at the attempt's version, and the attempt's frozen
     * personal route, term for term. It is false after a Stop, a reclaim, a lapsed lease or a settled request, and for an
     * attempt that a workspace pays for or that froze another route, so the person's purse pays only for its own route.
     * It holds only the attempt row, so a claim skips the attempt until the grant ends, and a commit waits for it. It
     * reads the time and the route only after the lock, so a lease that lapsed while the lock waited is not current. It
     * writes nothing and calls no provider. The caller holds the account's fence first.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isCurrent(PersonalAttemptCredential credential) {
        long account = credential.accountId();
        if (credential.route().accountId() != account) return false;
        owners.ofJob(account);
        return attempts.shareHeldLease(
                                account, credential.attemptId(), credential.leaseEpoch(), credential.leaseToken())
                        .isPresent()
                && attempts.leaseLive(account, credential.attemptId())
                && attempts.heldOnPersonalRoute(credential.attemptId(), credential.route());
    }

    /**
     * A review attempt has no provider question: it holds the request live at its version and the attempt, then
     * rechecks the owner's authority over the review. The caller shares the workspace before this check takes the
     * account's write fence. The authority check can wait for the membership row, so the lease time and the route
     * are read only after it.
     */
    private boolean reviewCurrent(AttemptCredential credential, MentorAttemptRepository.Answers answers) {
        long account = credential.accountId();
        @Nullable MentorRequestKindRules rules = rules(MentorRequest.Kind.REVIEW);
        if (rules == null || !fence.holdForAccountWrite(account)) return false;
        if (attempts.shareLiveReview(account, answers.getRequest(), answers.getVersion())
                        .isEmpty()
                || attempts.shareHeldLease(
                                account, credential.attemptId(), credential.leaseEpoch(), credential.leaseToken())
                        .isEmpty()) return false;
        var request = attempts.requestOf(account, OwnerKind.PERSONAL, answers.getRequest())
                .orElseThrow();
        var attempt = attempts.attemptOf(account, OwnerKind.PERSONAL, credential.attemptId())
                .orElseThrow();
        return rules.authorityRefusal(request, attempt).isEmpty() && attempts.routeLive(credential);
    }

    /**
     * Intake can miss a delete that its retries never admitted, so a Slack question also needs the Slack store's own
     * record: a tombstone there refuses. Its row is held before the mentor rows, as the erasers take it.
     */
    private boolean storeShowsDeleted(DispatchTarget target) {
        return evidence.deleted(
                target.getSourceWorkspaceId(), target.getSourceContainerId(), target.getSourceMessageId());
    }

    static Audience audience(DispatchTarget request) {
        return new Audience(
                Transport.valueOf(request.getAudienceTransport()),
                request.getAudienceConnectionId(),
                request.getAudienceContainerId(),
                request.getAudienceThreadRoot());
    }

    /** The stamp that intake stored with the request, rebuilt for its live recheck. */
    static ScopeStamp stamp(long account, ScopeColumns request) {
        AuthorityScope authority = switch (request.getScopeAuthority()) {
            case "PERSONAL" -> new AuthorityScope.Personal();
            case "WORKSPACE" ->
                new AuthorityScope.Workspace(
                        Objects.requireNonNull(request.getScopeWorkspaceId()),
                        Objects.requireNonNull(request.getScopeWorkspaceGeneration()));
            case "SLACK" ->
                new AuthorityScope.Slack(
                        Objects.requireNonNull(request.getScopeWorkspaceId()),
                        Objects.requireNonNull(request.getScopeBindingId()),
                        Objects.requireNonNull(request.getScopeBindingGeneration()),
                        Objects.requireNonNull(request.getScopeNativeActorId()));
            default -> throw new IllegalStateException("Unknown authority " + request.getScopeAuthority());
        };
        return new ScopeStamp(
                account,
                request.getScopeAccountGeneration(),
                request.getScopeReaderEpoch(),
                request.getScopeConsentEpoch(),
                authority);
    }
}
