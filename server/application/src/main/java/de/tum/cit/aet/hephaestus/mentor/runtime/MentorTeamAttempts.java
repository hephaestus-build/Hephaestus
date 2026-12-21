package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.seconds;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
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
 * Leases a project team's attempts and ends its overdue requests, as {@link MentorAttempts} does a person's (RV3 § 4,
 * the team table). Every method binds the team and never an account, so no member's personal row opens. Nothing here
 * calls a model or a provider, and nothing reads content.
 *
 * <p>Lock order: the copy fence shared, the workspace row shared, the team's owner row, then for a review the review
 * row for its key ({@link ReviewKeyLock}), the request and its attempts. An ending then takes the team, the team
 * feedback and the thread last. The copy fence comes before every row, in the order that {@code ProviderSyncLocks}
 * states: an erasure holds it while it waits for a person's key (#6803). The workspace comes next because its purge
 * locks it before every other row. The purge
 * then locks the mentor rows before the reviews, the reverse of this order, but this work never runs beside it: the
 * purge holds the workspace row. The review comes before the request because its retention locks it and then deletes
 * the request. A claim and the control pass take each lock with a try-lock, and a held one leaves its work to the next
 * pass; only an ending's post waits, at most 200 ms at each lock that it cannot skip. Prepare, the read and the commit
 * wait at each lock but the review's key, which they try.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorTeamAttempts {
    private final MentorTeamAttemptRepository attempts;
    private final MentorTeamOwnerRepository teamOwners;
    private final WorkspaceLocks workspaces;
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final TeamReviewEndings endings;
    private final ReviewKeyLock reviews;
    private final TeamAiReviewCheck teamAi;
    private final ProjectTeams teams;
    private final PersonDataWriteFence fence;
    private final List<MentorRequestKindRules> kinds;
    private final MentorAttemptBasisRecorder basis;

    /**
     * The project teams after {@code after}, by workspace and then team, with a sealed review that waits for intake or
     * a live request. Each team's work then runs in its own transaction, bound to that team.
     */
    public List<ReviewScope.Team> teams(ReviewScope.@Nullable Team after, int limit) {
        long workspace = after == null ? Long.MIN_VALUE : after.workspaceId();
        UUID team = after == null ? new UUID(0, 0) : after.teamId();
        return attempts.teams(workspace, team, limit).stream()
                .map(row -> new ReviewScope.Team(row.getWorkspace(), row.getTeam()))
                .toList();
    }

    /**
     * Leases up to {@code limit} due attempts of the class for one team, with the per-account limits per team: two
     * leases, of which background work holds at most one. A claim never waits. It also ends the team's attempts that a
     * newer version replaced, unless a lease still holds them.
     *
     * <p>Before it leases a review's attempt, it asks the team AI rule ({@link TeamAiReviewCheck}, as the review job's
     * claim does), also for a question about that review. While the rule refuses, it leases nothing for that review: the
     * request fails as {@code TEAM_AI_NOT_PERMITTED}, and a review's team sees the fixed line. No model call is prepared
     * for it. That ending takes the thread, the last lock, so the claim returns after it. The request kind can refuse a
     * lease the same way ({@link MentorRequestKindRules#refusedBeforeLease}): a question whose review no longer reads
     * fails before any call. Neither read takes a lock, so no version is held before the owner row or a request.
     *
     * <p>A review that still runs leaves its attempt queued until a recheck, with no lease and no claim spent. The team
     * AI rule is asked only once the review has ended, so a rule that is off while the review runs ends nothing yet.
     */
    @Transactional
    public List<TeamAttemptLease> claim(ReviewScope.Team team, WorkClass workClass, int limit, Duration lease) {
        // A lease that is already over would spend one of the attempt's claims on nothing.
        if (!lease.isPositive()) throw new IllegalArgumentException("A lease must last: " + lease);
        if (limit <= 0 || !held(team)) return List.of();
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        if (teamOwners.lockOrSkip(workspace, id).isEmpty()) return List.of();
        var live = attempts.liveLeases(workspace, id);
        long room = Math.min(limit, MentorAttempts.OWNER_LEASES - live.getTotal());
        if (workClass == WorkClass.BACKGROUND)
            room = Math.min(room, MentorAttempts.OWNER_BACKGROUND - live.getBackground());
        var leases = new ArrayList<TeamAttemptLease>();
        // A few more candidates than room, so a skipped row does not leave a lease unclaimed this pass.
        var candidates = room <= 0
                ? List.<MentorTeamAttemptRepository.Due>of()
                : attempts.due(workspace, id, workClass.name(), MentorAttempt.MAX_CLAIMS, (int) room * 2);
        for (var due : candidates) {
            if (leases.size() == room) break;
            var request = attempts.requestOf(workspace, id, due.getRequest()).orElse(null);
            if (request == null) continue;
            @Nullable MentorRequestKindRules rules = rules(request.getKind());
            // The review still runs: the attempt waits with no lease and no claim, out of the due listing meanwhile.
            // The team AI rule below then never ends a request whose review has not ended. This read takes no lock, so
            // the refusal keeps its review key before the request; a review that ended never runs again.
            if (rules != null && rules.waiting(request)) {
                if (attempts.lockLiveRequestOrSkip(workspace, id, due.getRequest(), due.getVersion())
                        .isPresent()) {
                    var _ = attempts.postpone(workspace, id, due.getAttempt(), seconds(MentorAttempt.INPUT_RECHECK));
                }
                continue;
            }
            MentorRequest.@Nullable EndReason refused = !teamAi.permits(workspace, due.getReview())
                    ? MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED
                    : rules == null ? null : rules.refusedBeforeLease(request);
            if (refused != null) {
                // A review's ending took the thread, the last lock, so the claim returns after it.
                if (refuseBeforeLease(team, request.getKind(), due.getReview(), due.getRequest(), refused)
                        && request.getKind() == MentorRequest.Kind.REVIEW) return leases;
                continue;
            }
            if (attempts.lockLiveRequestOrSkip(workspace, id, due.getRequest(), due.getVersion())
                    .isEmpty()) continue;
            UUID token = UUID.randomUUID();
            var leased = attempts.leaseOrSkip(
                    workspace, id, due.getAttempt(), token, seconds(lease), MentorAttempt.MAX_CLAIMS);
            if (leased.isEmpty()) continue;
            var _ = attempts.markRunning(workspace, id, due.getRequest());
            leases.add(new TeamAttemptLease(
                    team,
                    due.getAttempt(),
                    due.getRequest(),
                    due.getVersion(),
                    workClass,
                    leased.get().getEpoch(),
                    token,
                    leased.get().getLeasedUntil()));
        }
        // After the request locks above, so the claim keeps the request before the attempt.
        var _ = attempts.endStaleOrSkip(workspace, id);
        return leases;
    }

    /**
     * Extends a lease that still runs while its request is live at its version; false when the holder lost it. A renew
     * holds a lease that is running, so it waits for the workspace row rather than lose the lease to a settings change.
     * It holds the attempt before the update reads the time, so a lease that lapsed while the lock waited is not
     * extended.
     * It also waits for the team's owner row, which a claim holds while it counts the team's running leases: a renew
     * that commits after a lease's old end then cannot let a claim count that lease as lapsed and take a second one.
     */
    @Transactional
    public boolean renew(TeamAttemptLease lease, Duration duration) {
        var team = lease.team();
        if (!workspaces.holdActive(team.workspaceId())) return false;
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        if (attempts.lockOwner(team.workspaceId(), team.teamId()).isEmpty()) return false;
        if (attempts.shareLiveRequest(team.workspaceId(), team.teamId(), lease.requestId(), lease.requestVersion())
                        .isEmpty()
                || attempts.lockHeldLease(
                                team.workspaceId(),
                                team.teamId(),
                                lease.attemptId(),
                                lease.leaseEpoch(),
                                lease.leaseToken())
                        .isEmpty()) return false;
        return attempts.renew(
                        team.workspaceId(),
                        team.teamId(),
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        lease.leaseToken(),
                        seconds(duration))
                == 1;
    }

    /**
     * Binds the team and takes its owner row, created with the team's first work and waited for. A member's question
     * opens under it ({@link MentorIntake#openTeamQuestion}), so a repeat of the question waits for the first one and
     * then finds its request. The caller holds the workspace. This takes neither the copy fence nor a row of the team.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdOwner(ReviewScope.Team team) {
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        var _ = teamOwners.upsert(team.workspaceId(), team.teamId());
        return attempts.lockOwner(team.workspaceId(), team.teamId()).isPresent();
    }

    /**
     * Stops the request that answers the asker's question in the team's discussion, so that no attempt writes an answer
     * to it. A live attempt ends {@code FENCED}; one that a claim or a renewal holds just now is skipped, and its commit
     * then finds the request stopped and writes nothing. A request that has ended keeps its state.
     *
     * <p>Lock order: the team's owner row, then the request, then its live attempts, skipping a held one. It waits for
     * no model call: a call holds none of these rows while the provider answers, and a send holds them only until the
     * request body is handed to the connection. The caller holds the workspace and the asker's account.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(ReviewScope.Team team, UUID message, long asker) {
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        owners.ofTeamJob(workspace, id);
        if (attempts.lockOwner(workspace, id).isEmpty()) return;
        UUID request = attempts.questionRequest(workspace, id, message.toString(), asker)
                .orElse(null);
        if (request == null || attempts.lockRequest(workspace, id, request).isEmpty()) return;
        var _ = attempts.endLiveOrSkip(workspace, id, request, MentorAttempt.EndReason.FENCED.name());
        var _ = attempts.settle(
                workspace,
                id,
                request,
                MentorRequest.State.STOPPED.name(),
                MentorRequest.EndReason.SOURCE_DELETED.name());
    }

    /**
     * The control pass over one team's live requests of one kind (R2 § 2.2), with the personal precedence: a request
     * whose deadline passed expires; one whose current attempt ran out of work time, or out of claims after its lease
     * lapsed, fails. Its attempts end first, and the request settles only once none is left. A review request records
     * its team post as not run, and its ending as withheld with the request's reason, in the same transaction. The
     * candidate read takes no lock, so the pass reads each request's rule again after it holds the request, and that
     * read decides. A pass ends at most one review, because nothing may lock after the review's thread; the next
     * pass ends the next one.
     *
     * @throws TeamReviewEndings.Busy when an ending finds its team or thread held; nothing of this pass commits
     */
    @Transactional
    public int control(ReviewScope.Team team, MentorRequest.Kind kind, int limit) {
        if (limit <= 0 || !held(team)) return 0;
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        if (teamOwners.lockOrSkip(workspace, id).isEmpty()) return 0;
        int settled = 0;
        for (var candidate : attempts.overdue(workspace, id, kind.name(), MentorAttempt.MAX_CLAIMS, limit)) {
            UUID request = candidate.getRequest();
            UUID review = candidate.getReview();
            if (!reviews.tryHoldKey(workspace, review)) continue;
            if (attempts.lockLiveOrSkip(workspace, id, request).isEmpty()) continue;
            var overdue = attempts.overdueHeld(workspace, id, request, MentorAttempt.MAX_CLAIMS);
            if (overdue.isEmpty()) continue;
            var rule = overdue.get();
            var reason = endings.reason(
                    MentorRequest.EndReason.valueOf(rule.getReason()), workspace, rule.getAttempt(), rule.getEpoch());
            var end = switch (reason) {
                case DEADLINE_PASSED -> MentorAttempt.EndReason.REQUEST_EXPIRED;
                case TIMED_OUT -> MentorAttempt.EndReason.TIMED_OUT;
                case ATTEMPTS_EXHAUSTED -> MentorAttempt.EndReason.ATTEMPTS_EXHAUSTED;
                case PROVIDER_UNAVAILABLE -> MentorAttempt.EndReason.PROVIDER_UNAVAILABLE;
                default -> throw new IllegalStateException("The control pass never ends a request as " + reason);
            };
            int live = attempts.liveAttempts(workspace, id, request);
            if (attempts.endLiveOrSkip(workspace, id, request, end.name()) < live) continue;
            var state = reason == MentorRequest.EndReason.DEADLINE_PASSED
                    ? MentorRequest.State.EXPIRED
                    : MentorRequest.State.FAILED;
            int ended = attempts.settle(workspace, id, request, state.name(), reason.name());
            settled += ended;
            if (ended == 1) endings.ended(team, reason);
            if (kind == MentorRequest.Kind.REVIEW) {
                endings.withheldWithoutWaiting(team, review, request, reason);
                // The post took the thread, the last lock: the team's next ending runs in its own transaction.
                break;
            }
        }
        return settled;
    }

    /**
     * Holds what a team's read rests on, in the caller's transaction, and checks that the team may still have the
     * request answered. The caller then reads content, which it locks as it reads, and takes no lock that comes before
     * these. Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace row shared, each current member's write fence by account id,
     * each of {@code reviewIds} for its key by {@code id::text} without waiting, the request and the attempt shared,
     * then the team's members and the team, and what the request kind's authority takes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamReadHold holdForRead(TeamAttemptLease lease, Collection<UUID> reviewIds) {
        return hold(lease, reviewIds);
    }

    private TeamReadHold hold(TeamAttemptLease lease, Collection<UUID> reviewIds) {
        var team = lease.team();
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        @Nullable List<Long> fenced = enter(team);
        if (fenced == null) return new TeamReadHold.Lost();
        if (!holdReviews(workspace, reviewIds)
                || attempts.shareRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.shareAttempt(workspace, id, lease.attemptId()).isEmpty()
                || !holds(lease)) return new TeamReadHold.Lost();
        @Nullable List<Long> members = lockMembers(team, fenced);
        if (members == null) return new TeamReadHold.Lost();
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        @Nullable MentorRequestKindRules rules = rules(request.getKind());
        if (rules == null) return new TeamReadHold.Refused(MentorRequest.EndReason.NOT_ADMITTED);
        return rules.authorityRefusal(request, attempt)
                .<TeamReadHold>map(TeamReadHold.Refused::new)
                .orElseGet(() -> new TeamReadHold.Held(members));
    }

    /**
     * {@link MentorAttempts#currentReview} for a team's attempt, which the proxy names by its id and lease epoch: whether
     * the lease at that epoch still holds it on the call's model and connection, the team may still have the review
     * answered, and what the call read is still read. A read ends its transaction before its call, so an erasure or a
     * withdrawal in between shows only here and at the commit. It takes {@link #holdForRead}'s locks, so a commit, a
     * settings change or an erasure waits for the caller's send.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean currentReview(
            ReviewScope.Team team,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        owners.ofTeamJob(workspace, id);
        // Read before the locks: only what does not change while the claim of this epoch holds the attempt.
        @Nullable
        MentorAttempt held = attempts.attemptOf(workspace, id, attemptId).orElse(null);
        var answers = attempts.answers(workspace, id, attemptId).orElse(null);
        if (held == null || answers == null) return false;
        @Nullable UUID token = held.getLeaseToken();
        @Nullable Instant until = held.getLeasedUntil();
        UUID review = answers.getReview();
        if (token == null
                || until == null
                || !FrozenRoute.workspace(workspace, catalog, modelId, connectionId)
                        .equals(MentorAttempts.frozen(held))) return false;
        var lease = new TeamAttemptLease(
                team,
                attemptId,
                answers.getRequest(),
                held.getRequestVersion(),
                held.getWorkClass(),
                leaseEpoch,
                token,
                until);
        var read = latestRead(workspace, id, attemptId, review);
        var rested = read.stream()
                .filter(edge -> edge.kind() == BasisKind.REVIEW)
                .map(edge -> UUID.fromString(edge.refId()))
                .toList();
        if (read.isEmpty() || !(hold(lease, rested) instanceof TeamReadHold.Held)) return false;
        return switch (rules(MentorRequest.Kind.valueOf(answers.getKind()))) {
            case ReviewKindRules kind -> kind.readCurrent(team, review, read);
            case TeamQuestionRules kind -> kind.readCurrent(team, answers.getRequest(), review, read);
            case null, default -> false;
        };
    }

    /**
     * The rows of the attempt's latest read. Each claim reads again and appends its edges, and each read starts with the
     * review that it answers, which its packet pins.
     */
    private List<BasisEdge> latestRead(long workspace, UUID team, UUID attemptId, UUID review) {
        var read = new ArrayList<BasisEdge>();
        for (var row : attempts.reads(workspace, team, attemptId)) {
            var edge = new BasisEdge(BasisKind.valueOf(row.getKind()), row.getRefId(), null, null);
            if (edge.kind() == BasisKind.REVIEW && edge.refId().equals(review.toString())) read.clear();
            read.add(edge);
        }
        return read;
    }

    /**
     * Prepares a team's held attempt for its model calls, as {@link MentorAttempts#prepare} does a person's: the team
     * must still be allowed to have the request answered, and the request kind admits the route. A refusal ends the
     * attempt, fails the request and, for a review, records the team's ending. Database only.
     *
     * <p>Lock order: as {@link #holdForRead} for the request's review, with the attempt held for update.
     */
    @Transactional
    public PrepareResult prepare(TeamAttemptLease lease) {
        var team = lease.team();
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        @Nullable List<Long> fenced = enter(team);
        if (fenced == null) return new PrepareResult.Lost();
        MentorTeamAttemptRepository.@Nullable Answers answers = answers(lease);
        // A refusal settles the request, so it is locked for update: an upgraded share lock deadlocks with a renew's.
        if (answers == null
                || !holdReviews(workspace, List.of(answers.getReview()))
                || attempts.lockRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.lockAttempt(workspace, id, lease.attemptId()).isEmpty()
                || !holds(lease)
                || lockMembers(team, fenced) == null) return new PrepareResult.Lost();
        // Loaded only now, under the locks, so its state is the one that the refusal and the kind see.
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        @Nullable MentorRequestKindRules rules = rules(request.getKind());
        MentorAttempts.@Nullable End refused = rules == null
                ? MentorAttempts.End.failed(MentorRequest.EndReason.NOT_ADMITTED)
                : MentorAttempts.authority(rules, request, attempt);
        if (refused != null) return refuse(lease, request, refused, rules);
        @Nullable FrozenRoute route = MentorAttempts.frozen(attempt);
        if (route == null) {
            switch (Objects.requireNonNull(rules).admit(request, attempt)) {
                case RouteAdmission.Refused ignored -> {
                    var notAdmitted = MentorAttempts.End.failed(MentorRequest.EndReason.NOT_ADMITTED);
                    return refuse(lease, request, notAdmitted, rules);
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
     * The terminal compare-and-set of a team's held attempt, as {@link MentorAttempts#commit} is a person's. A settled
     * review request also records the team's ending: the team feedback withheld with its code and the fixed line, in
     * this transaction. Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace row shared, each current member's write fence by account id,
     * the team's owner row, the reviews the outcome rests on by {@code id::text}, the request, the attempt, the team's
     * members and the team, then what the request kind takes, and the thread last. An answered seal post's kind takes,
     * in this order: the source versions and then the source results shared in id order, the team redaction lock
     * shared once before any guidance entry row, each entry row as the guidance writer takes it, the team feedback
     * row, then the thread.
     */
    @Transactional
    public CommitResult commit(TeamAttemptLease lease, Outcome outcome) {
        var team = lease.team();
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        @Nullable List<Long> fenced = enter(team);
        if (fenced == null || attempts.lockOwner(workspace, id).isEmpty()) return new CommitResult.Lost();
        MentorTeamAttemptRepository.@Nullable Answers answers = answers(lease);
        if (answers == null) return new CommitResult.Lost();
        @Nullable MentorRequestKindRules rules = rules(MentorRequest.Kind.valueOf(answers.getKind()));
        var rested = rules == null ? List.of(answers.getReview()) : rules.teamReviews(answers.getReview(), outcome);
        if (!holdReviews(workspace, rested)
                || attempts.lockRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.lockAttempt(workspace, id, lease.attemptId()).isEmpty()
                || lockMembers(team, fenced) == null) return new CommitResult.Lost();
        // Loaded only now, under the locks, so the kind's hook sees the request's state as this commit found it.
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        MentorAttempts.@Nullable End guarded = rules == null
                ? MentorAttempts.End.failed(MentorRequest.EndReason.AUTHORIZATION_CHANGED)
                : MentorAttempts.guards(rules, request, attempt, outcome);
        var held = attempts.held(workspace, id, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        boolean stale = outcome instanceof Outcome.Failed(Refusal refusal) && refusal == Refusal.STALE_ATTEMPT;
        if (!held.getHeld() || stale) return new CommitResult.Lost();
        MentorAttempts.@Nullable End first = MentorAttempts.End.precedence(held);
        MentorAttempts.End end = first != null ? first : guarded != null ? guarded : MentorAttempts.End.of(outcome);
        if (attempts.endHeld(lease, end.attempt().name()) != 1) {
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        }
        var state = MentorRequest.State.valueOf(held.getRequestState());
        MentorRequest.@Nullable State settled = end.request();
        if (settled != null) {
            boolean answered = end.attempt() == MentorAttempt.EndReason.ANSWERED;
            @Nullable
            ReviewDecision decision = !answered
                    ? null
                    : switch (outcome) {
                        case Outcome.Reviewed(ReviewDecision d, var _, var _) -> d;
                        // The seal writes the team's guidance before it settles, so the request records what
                        // became of it.
                        case Outcome.TeamReviewed reviewed
                        when rules instanceof ReviewKindRules review -> review.writeGuidance(reviewed);
                        case Outcome.TeamReviewed(ReviewDecision d, var _, var _) -> d;
                        default -> null;
                    };
            MentorRequest.@Nullable EndReason reason = end.reason();
            if (attempts.settleDecided(
                            workspace,
                            id,
                            lease.requestId(),
                            settled.name(),
                            reason == null ? null : reason.name(),
                            decision)
                    != 1) {
                throw new IllegalStateException("The held request " + lease.requestId() + " did not settle");
            }
            state = settled;
            @Nullable Enum<?> code = decision != null && decision.post() != null ? decision.post() : reason;
            // A seal post that answered records its team feedback as delivered and writes itself, in the kind's hook.
            if (!(answered && outcome instanceof Outcome.TeamReviewed)) {
                ending(team, request, code != null ? code : end.attempt());
            }
        }
        if (rules != null) rules.committed(request, attempt, outcome, state);
        return new CommitResult.Settled(end.attempt(), state);
    }

    /** A prepare refusal always fails the request, so {@code end} names its state and reason. */
    private PrepareResult refuse(
            TeamAttemptLease lease,
            MentorRequest request,
            MentorAttempts.End end,
            @Nullable MentorRequestKindRules rules) {
        var team = lease.team();
        var state = Objects.requireNonNull(end.request());
        var reason = Objects.requireNonNull(end.reason());
        if (attempts.settleDecided(
                                team.workspaceId(), team.teamId(), lease.requestId(), state.name(), reason.name(), null)
                        != 1
                || attempts.endHeld(lease, end.attempt().name()) != 1) {
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        }
        ending(team, request, reason);
        if (rules != null) rules.settled(request, state);
        return new PrepareResult.Refused(end.attempt(), state);
    }

    /**
     * A team's settled review request records the team feedback withheld and the fixed line; a question records none.
     */
    private void ending(ReviewScope.Team team, MentorRequest request, Enum<?> code) {
        if (request.getKind() == MentorRequest.Kind.REVIEW)
            endings.withheld(team, Objects.requireNonNull(request.getReviewId()), request.getId(), code);
    }

    /**
     * Positions -1 to 1T, waited for: the copy fence and the workspace row shared, the team's binding, then each
     * current member's write fence in account id order. The members, or null when the workspace is not active or a
     * member's writes are refused; the caller then writes nothing, and a later claim tries again.
     */
    private @Nullable List<Long> enter(ReviewScope.Team team) {
        copies.holdForCapture();
        if (!workspaces.holdActive(team.workspaceId())) return null;
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        var members = teams.currentMemberAccounts(team.workspaceId(), team.teamId());
        for (long account : members) {
            if (!fence.holdForAccountWrite(account)) return null;
        }
        return members;
    }

    /**
     * Position 7T: the team's members and the team, locked. Null when a member joined after {@link #enter} read them,
     * because this transaction holds no fence of theirs; a leave only leaves a fence held.
     */
    private @Nullable List<Long> lockMembers(ReviewScope.Team team, List<Long> fenced) {
        var members = teams.lockCurrentMembers(team.workspaceId(), team.teamId()).stream()
                .map(ProjectTeams.Member::accountId)
                .sorted()
                .toList();
        return new HashSet<>(fenced).containsAll(members) ? members : null;
    }

    /**
     * The sealed review that the leased request answers: its event's own job and admission. The seal post reads it
     * before {@link #holdForRead}, which locks the review, and its call names it. It binds the team, which row-level
     * security needs, and takes no lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SealedReviewRef> sealedOf(TeamAttemptLease lease) {
        var team = lease.team();
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        var request = attempts.requestOf(team.workspaceId(), team.teamId(), lease.requestId())
                .orElse(null);
        if (request == null) return Optional.empty();
        return switch (rules(request.getKind())) {
            case ReviewKindRules review -> review.sealedOfTeam(team, lease.requestId());
            // A question names the review that its thread discusses, and reads that review's seal.
            case TeamQuestionRules question -> Optional.ofNullable(question.sealed(request));
            case null, default -> Optional.empty();
        };
    }

    /**
     * The question that the leased request answers: the asked review, the asker, the thread and the message. Empty for
     * a review's request. It binds the team and takes no lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<TeamQuestionRef> questionOf(TeamAttemptLease lease) {
        var team = lease.team();
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        return rules(MentorRequest.Kind.MESSAGE) instanceof TeamQuestionRules question
                ? question.questionOf(team, lease.requestId())
                : Optional.empty();
    }

    /**
     * Records what a team call read as its attempt's basis, in the read transaction after {@link #holdForRead} and the
     * reads, so the edges name what was read. Nothing is recorded for a lease that no longer holds its attempt.
     *
     * @return whether the lease still held the attempt and the basis was recorded
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordBasis(TeamAttemptLease lease, List<BasisEdge> edges) {
        var team = lease.team();
        if (!holds(lease)) return false;
        var attempt = attempts.attemptOf(team.workspaceId(), team.teamId(), lease.attemptId())
                .orElse(null);
        if (attempt == null) return false;
        basis.record(attempt, edges);
        return true;
    }

    /** Whether the lease still holds its attempt of a live, current request; the caller holds both rows. */
    private boolean holds(TeamAttemptLease lease) {
        var team = lease.team();
        var held = attempts.held(
                team.workspaceId(), team.teamId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        // A request that settled, moved or expired is ended by the claim and the control pass, which never wait.
        return held.getHeld() && held.getLive() && held.getCurrent();
    }

    /**
     * Position 4: each review's key, in {@code id::text} order, without waiting. False when one is gone or a retention
     * or purge holds it; the caller then writes nothing, and a later claim tries again.
     */
    private boolean holdReviews(long workspace, Collection<UUID> ids) {
        for (UUID review : ids.stream()
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList()) {
            if (!reviews.tryHoldKey(workspace, review)) return false;
        }
        return true;
    }

    private @Nullable MentorRequestKindRules rules(MentorRequest.Kind kind) {
        return kinds.stream()
                .filter(rules -> rules.kind() == kind && rules.serves(OwnerKind.TEAM))
                .findFirst()
                .orElse(null);
    }

    /**
     * The request that the lease's attempt answers, its kind and its review, read with no lock: none of them changes
     * after intake. Null when the attempt is gone or answers another request than the lease names.
     */
    private MentorTeamAttemptRepository.@Nullable Answers answers(TeamAttemptLease lease) {
        var team = lease.team();
        return attempts.answers(team.workspaceId(), team.teamId(), lease.attemptId())
                .filter(found -> found.getRequest().equals(lease.requestId()))
                .orElse(null);
    }

    /**
     * Fails a request for {@code reason} before any attempt of it is leased, and records a review's ending for the team;
     * a question has none. False when a row is held, so the next pass tries again; the request is then not settled,
     * though attempts that were not held may already be ended, as the control pass ends them.
     */
    private boolean refuseBeforeLease(
            ReviewScope.Team team, MentorRequest.Kind kind, UUID review, UUID request, MentorRequest.EndReason reason) {
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        if (!reviews.tryHoldKey(workspace, review)
                || attempts.lockLiveOrSkip(workspace, id, request).isEmpty()) return false;
        int live = attempts.liveAttempts(workspace, id, request);
        var ended = MentorAttempts.End.failed(reason).attempt();
        if (attempts.endLiveOrSkip(workspace, id, request, ended.name()) < live) return false;
        var _ = attempts.settle(workspace, id, request, MentorRequest.State.FAILED.name(), reason.name());
        if (kind == MentorRequest.Kind.REVIEW) endings.withheldWithoutWaiting(team, review, request, reason);
        return true;
    }

    /** The copy fence and the workspace, shared and without waiting, then the team's binding. */
    private boolean held(ReviewScope.Team team) {
        if (!copies.tryHoldForCapture() || workspaces.tryHold(team.workspaceId()) != WorkspaceLocks.Hold.ACTIVE)
            return false;
        owners.ofTeamJob(team.workspaceId(), team.teamId());
        return true;
    }
}
