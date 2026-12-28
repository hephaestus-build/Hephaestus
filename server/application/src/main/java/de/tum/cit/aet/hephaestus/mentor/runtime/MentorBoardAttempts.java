package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.seconds;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
 * Leases a board's attempts and ends its overdue requests (RV3 § 4,
 * the board table). Every method binds the board and never an account, so no person's row opens. Nothing here
 * calls a model or a provider, and nothing reads content.
 *
 * <p>Lock order: the copy fence shared, the workspace row shared, the board's owner row, then for a review the review
 * row for its key ({@link ReviewKeyLock}), the request and its attempts. An ending then takes the board and
 * the board feedback last. The copy fence comes before every row, in the order that {@code ProviderSyncLocks}
 * states: an erasure holds it while it waits for a person's key (#6803). The workspace comes next because its purge
 * locks it before every other row. The purge
 * then locks the mentor rows before the reviews, the reverse of this order, but this work never runs beside it: the
 * purge holds the workspace row. The review comes before the request because its retention locks it and then deletes
 * the request. A claim and the control pass take each lock with a try-lock, and a held one leaves its work to the next
 * pass. Prepare, the read and the commit
 * wait at each lock but the review's key, which they try.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorBoardAttempts {
    private static final int OWNER_LEASES = 2;
    private static final int OWNER_BACKGROUND = 1;

    private final MentorBoardAttemptRepository attempts;
    private final MentorBoardOwnerRepository boardOwners;
    private final WorkspaceLocks workspaces;
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final BoardReviewEndings endings;
    private final ReviewKeyLock reviews;
    private final BoardReviewUse reviewUse;
    private final List<MentorRequestKindRules> kinds;
    private final MentorAttemptBasisRecorder basis;

    /**
     * The boards after {@code after}, by workspace and then board, with a sealed review that waits for intake or
     * a live request. Each board's work then runs in its own transaction, bound to that board.
     */
    public List<ReviewScope.Board> boards(ReviewScope.@Nullable Board after, int limit) {
        long workspace = after == null ? Long.MIN_VALUE : after.workspaceId();
        long board = after == null ? Long.MIN_VALUE : after.boardId();
        return attempts.boards(workspace, board, limit).stream()
                .map(row -> new ReviewScope.Board(row.getWorkspace(), row.getBoard()))
                .toList();
    }

    /**
     * Leases up to {@code limit} due attempts of the class for one board. A board can hold two leases, of which
     * background work holds at most one. A claim never waits. It also ends the board's attempts that a
     * newer version replaced, unless a lease still holds them.
     *
     * <p>Before it leases a review's attempt, it asks the board AI rule ({@link BoardReviewUse}, as the review job's
     * claim does). When that rule ends the request, the claim takes the board and its feedback last, then returns.
     * The check takes no lock.
     */
    @Transactional
    public List<BoardAttemptLease> claim(ReviewScope.Board board, WorkClass workClass, int limit, Duration lease) {
        // A lease that is already over would spend one of the attempt's claims on nothing.
        if (!lease.isPositive()) throw new IllegalArgumentException("A lease must last: " + lease);
        if (limit <= 0 || !held(board)) return List.of();
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (boardOwners.lockOrSkip(workspace, id).isEmpty()) return List.of();
        var live = attempts.liveLeases(workspace, id);
        long room = Math.min(limit, OWNER_LEASES - live.getTotal());
        if (workClass == WorkClass.BACKGROUND) room = Math.min(room, OWNER_BACKGROUND - live.getBackground());
        var leases = new ArrayList<BoardAttemptLease>();
        // A few more candidates than room, so a skipped row does not leave a lease unclaimed this pass.
        var candidates = room <= 0
                ? List.<MentorBoardAttemptRepository.Due>of()
                : attempts.due(workspace, id, workClass.name(), MentorAttempt.MAX_CLAIMS, (int) room * 2);
        for (var due : candidates) {
            if (leases.size() == room) break;
            var request = attempts.requestOf(workspace, id, due.getRequest()).orElse(null);
            if (request == null) continue;
            @Nullable MentorRequestKindRules rules = rules(request.getKind());
            // The review still runs: the attempt waits with no lease and no claim, out of the due listing meanwhile.
            // The board AI rule below then never ends a request whose review has not ended. This read takes no lock, so
            // the refusal keeps its review key before the request; a review that ended never runs again.
            if (rules != null && rules.waiting(request)) {
                if (attempts.lockLiveRequestOrSkip(workspace, id, due.getRequest(), due.getVersion())
                        .isPresent()) {
                    var _ = attempts.postpone(workspace, id, due.getAttempt(), seconds(MentorAttempt.INPUT_RECHECK));
                }
                continue;
            }
            var use = reviewUse.boardUse(workspace, due.getReview(), false);
            if (use == BoardReviewUse.Refused.WAIT) continue;
            if (use instanceof BoardReviewUse.Refused refusal) {
                // The ending took the last locks, so the claim returns after it.
                if (refuseBeforeLease(board, due.getReview(), due.getRequest(), endReason(refusal))) return leases;
                continue;
            }
            if (attempts.lockLiveRequestOrSkip(workspace, id, due.getRequest(), due.getVersion())
                    .isEmpty()) continue;
            UUID token = UUID.randomUUID();
            var leased = attempts.leaseOrSkip(
                    workspace, id, due.getAttempt(), token, seconds(lease), MentorAttempt.MAX_CLAIMS);
            if (leased.isEmpty()) continue;
            var _ = attempts.markRunning(workspace, id, due.getRequest());
            leases.add(new BoardAttemptLease(
                    board,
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
     * It also waits for the board's owner row, which a claim holds while it counts the board's running leases: a renew
     * that commits after a lease's old end then cannot let a claim count that lease as lapsed and take a second one.
     */
    @Transactional
    public boolean renew(BoardAttemptLease lease, Duration duration) {
        var board = lease.board();
        if (!workspaces.holdActive(board.workspaceId())) return false;
        owners.ofBoardJob(board.workspaceId(), board.boardId());
        if (attempts.lockOwner(board.workspaceId(), board.boardId()).isEmpty()) return false;
        if (attempts.shareLiveRequest(board.workspaceId(), board.boardId(), lease.requestId(), lease.requestVersion())
                        .isEmpty()
                || attempts.lockHeldLease(
                                board.workspaceId(),
                                board.boardId(),
                                lease.attemptId(),
                                lease.leaseEpoch(),
                                lease.leaseToken())
                        .isEmpty()) return false;
        return attempts.renew(
                        board.workspaceId(),
                        board.boardId(),
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        lease.leaseToken(),
                        seconds(duration))
                == 1;
    }

    /**
     * The control pass over one board's live requests (R2 § 2.2). A request whose deadline passed expires.
     * A request whose current attempt ran out of work time, or out of claims after its lease
     * lapsed, fails. Its attempts end first, and the request settles only once none is left. A review request records
     * its board post as not run, and its ending as withheld with the request's reason, in the same transaction. The
     * candidate read takes no lock, so the pass reads each request's rule again after it holds the request, and that
     * read decides. A pass ends at most one review, because nothing may lock after the board's feedback; the next
     * pass ends the next one.
     *
     * @throws BoardReviewEndings.Busy when an ending finds its board held; nothing of this pass commits
     */
    @Transactional
    public int control(ReviewScope.Board board, MentorRequest.Kind kind, int limit) {
        if (kind != MentorRequest.Kind.REVIEW || limit <= 0 || !held(board)) return 0;
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (boardOwners.lockOrSkip(workspace, id).isEmpty()) return 0;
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
            settled += attempts.settle(workspace, id, request, state.name(), reason.name());
            endings.withheldWithoutWaiting(board, review, reason);
            // The ending took the last locks: the board's next ending runs in its own transaction.
            break;
        }
        return settled;
    }

    /**
     * Holds what a board's read rests on, in the caller's transaction, and checks that the board may still have the
     * request answered. The caller then reads content, which it locks as it reads, and takes no lock that comes before
     * these. Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace row shared,
     * each of {@code reviewIds} for its key by {@code id::text} without waiting, the request and the attempt shared,
     * then the board, and what the request kind's authority takes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BoardReadHold holdForRead(BoardAttemptLease lease, Collection<UUID> reviewIds) {
        return hold(lease, reviewIds);
    }

    private BoardReadHold hold(BoardAttemptLease lease, Collection<UUID> reviewIds) {
        var board = lease.board();
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (!enter(board)) return new BoardReadHold.Lost();
        var answers = answers(lease);
        if (answers == null) return new BoardReadHold.Lost();
        var use = heldUse(workspace, answers.getReview());
        if (use instanceof BoardReviewUse.Refused refusal) return new BoardReadHold.Refused(endReason(refusal));
        if (!holdReviews(workspace, reviewIds)
                || attempts.shareRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.shareAttempt(workspace, id, lease.attemptId()).isEmpty()
                || !holds(lease)) return new BoardReadHold.Lost();
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        @Nullable MentorRequestKindRules rules = rules(request.getKind());
        if (rules == null) return new BoardReadHold.Refused(MentorRequest.EndReason.NOT_ADMITTED);
        return rules.authorityRefusal(request, attempt)
                .<BoardReadHold>map(BoardReadHold.Refused::new)
                .orElseGet(BoardReadHold.Held::new);
    }

    /**
     * The proxy names the board's attempt by its id and lease epoch. Check whether
     * the lease at that epoch still holds it on the call's model and connection, the board may still have the review
     * answered, and what the call read is still read. A read ends its transaction before its call, so an erasure or a
     * withdrawal in between shows only here and at the commit. It takes {@link #holdForRead}'s locks, so a commit, a
     * settings change or an erasure waits for the caller's send.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean currentReview(
            ReviewScope.Board board,
            UUID attemptId,
            long leaseEpoch,
            ModelCatalog catalog,
            long modelId,
            long connectionId) {
        long workspace = board.workspaceId();
        long id = board.boardId();
        owners.ofBoardJob(workspace, id);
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
                        .equals(frozen(held))) return false;
        var lease = new BoardAttemptLease(
                board,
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
        if (read.isEmpty() || !(hold(lease, rested) instanceof BoardReadHold.Held)) return false;
        return switch (rules(MentorRequest.Kind.valueOf(answers.getKind()))) {
            case ReviewKindRules kind -> kind.readCurrent(board, review, read);
            case null, default -> false;
        };
    }

    /**
     * The rows of the attempt's latest read. Each claim reads again and appends its edges, and each read starts with the
     * review that it answers, which its packet pins.
     */
    private List<BasisEdge> latestRead(long workspace, long board, UUID attemptId, UUID review) {
        var read = new ArrayList<BasisEdge>();
        for (var row : attempts.reads(workspace, board, attemptId)) {
            var edge = new BasisEdge(BasisKind.valueOf(row.getKind()), row.getRefId(), null, null);
            if (edge.kind() == BasisKind.REVIEW && edge.refId().equals(review.toString())) read.clear();
            read.add(edge);
        }
        return read;
    }

    /**
     * Prepares a board's held attempt for its model calls: the board
     * must still be allowed to have the request answered, and the request kind admits the route. A refusal ends the
     * attempt, fails the request and, for a review, records the board's ending. Database only.
     *
     * <p>Lock order: as {@link #holdForRead} for the request's review, with the attempt held for update.
     */
    @Transactional
    public PrepareResult prepare(BoardAttemptLease lease) {
        var board = lease.board();
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (!enter(board)) return new PrepareResult.Lost();
        MentorBoardAttemptRepository.@Nullable Answers answers = answers(lease);
        var use = answers == null
                ? BoardReviewUse.Refused.AUTHORIZATION_CHANGED
                : heldUse(workspace, answers.getReview());
        // A refusal settles the request, so it is locked for update: an upgraded share lock deadlocks with a renew's.
        if (answers == null
                || !holdReviews(workspace, List.of(answers.getReview()))
                || attempts.lockRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.lockAttempt(workspace, id, lease.attemptId()).isEmpty()
                || !holds(lease)) return new PrepareResult.Lost();
        // Loaded only now, under the locks, so its state is the one that the refusal and the kind see.
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        @Nullable MentorRequestKindRules rules = rules(request.getKind());
        @Nullable End refused = use instanceof BoardReviewUse.Refused refusal
                ? End.failed(endReason(refusal))
                : rules == null
                        ? End.failed(MentorRequest.EndReason.NOT_ADMITTED)
                        : authority(rules, request, attempt);
        if (refused != null) return refuse(lease, request, refused, rules);
        @Nullable FrozenRoute route = frozen(attempt);
        if (route == null) {
            switch (Objects.requireNonNull(rules).admit(request, attempt)) {
                case RouteAdmission.Refused ignored -> {
                    var notAdmitted = End.failed(MentorRequest.EndReason.NOT_ADMITTED);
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
     * The terminal compare-and-set of a board's held attempt. A settled
     * review request also records the board's ending: the board feedback withheld with its code, in this transaction.
     * Database only.
     *
     * <p>Lock order: the copy fence shared, the workspace row shared, the board's owner row, the reviews the outcome
     * rests on by {@code id::text}, the request, the attempt, the board, then what the request kind takes: for an answer,
     * the board feedback and the rows that it rests on.
     */
    @Transactional
    public CommitResult commit(BoardAttemptLease lease, Outcome outcome) {
        var board = lease.board();
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (!enter(board)) return new CommitResult.Lost();
        MentorBoardAttemptRepository.@Nullable Answers answers = answers(lease);
        if (answers == null) return new CommitResult.Lost();
        var use = heldUse(workspace, answers.getReview());
        if (attempts.lockOwner(workspace, id).isEmpty()) return new CommitResult.Lost();
        @Nullable MentorRequestKindRules rules = rules(MentorRequest.Kind.valueOf(answers.getKind()));
        var rested = rules == null ? List.of(answers.getReview()) : rules.boardReviews(answers.getReview(), outcome);
        if (!holdReviews(workspace, rested)
                || attempts.lockRequest(workspace, id, lease.requestId()).isEmpty()
                || attempts.lockAttempt(workspace, id, lease.attemptId()).isEmpty()) return new CommitResult.Lost();
        // Loaded only now, under the locks, so the kind's hook sees the request's state as this commit found it.
        var request = attempts.requestOf(workspace, id, lease.requestId()).orElseThrow();
        var attempt = attempts.attemptOf(workspace, id, lease.attemptId()).orElseThrow();
        @Nullable End guarded = use instanceof BoardReviewUse.Refused refusal
                ? End.failed(endReason(refusal))
                : rules == null
                        ? End.failed(MentorRequest.EndReason.AUTHORIZATION_CHANGED)
                        : guards(rules, request, attempt, outcome);
        var held = attempts.held(workspace, id, lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        boolean stale = outcome instanceof Outcome.Failed(Refusal refusal) && refusal == Refusal.STALE_ATTEMPT;
        if (!held.getHeld() || stale) return new CommitResult.Lost();
        @Nullable End first = End.precedence(held);
        End end = first != null ? first : guarded != null ? guarded : End.of(outcome);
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
                        case Outcome.Reviewed(ReviewDecision d) -> d;
                        case Outcome.BoardReviewed(ReviewDecision d, var _) -> d;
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
            // A seal post that answered records its board feedback as delivered and writes itself, in the kind's hook.
            if (!(answered && outcome instanceof Outcome.BoardReviewed)) {
                ending(board, request, code != null ? code : end.attempt());
            }
        }
        if (rules != null) rules.committed(request, attempt, outcome, state);
        return new CommitResult.Settled(end.attempt(), state);
    }

    /** A prepare refusal always fails the request, so {@code end} names its state and reason. */
    private PrepareResult refuse(
            BoardAttemptLease lease, MentorRequest request, End end, @Nullable MentorRequestKindRules rules) {
        var board = lease.board();
        var state = Objects.requireNonNull(end.request());
        var reason = Objects.requireNonNull(end.reason());
        if (attempts.settleDecided(
                                board.workspaceId(),
                                board.boardId(),
                                lease.requestId(),
                                state.name(),
                                reason.name(),
                                null)
                        != 1
                || attempts.endHeld(lease, end.attempt().name()) != 1) {
            throw new IllegalStateException("The held attempt " + lease.attemptId() + " did not end");
        }
        ending(board, request, reason);
        if (rules != null) rules.settled(request, state);
        return new PrepareResult.Refused(end.attempt(), state);
    }

    /** A board's settled review request records the board feedback withheld. */
    private void ending(ReviewScope.Board board, MentorRequest request, Enum<?> code) {
        if (request.getKind() == MentorRequest.Kind.REVIEW)
            endings.withheld(board, Objects.requireNonNull(request.getReviewId()), code);
    }

    /**
     * The copy fence and the workspace row shared, waited for, then the board's binding. False when the workspace is not
     * active; the caller then writes nothing.
     */
    private boolean enter(ReviewScope.Board board) {
        copies.holdForCapture();
        if (!workspaces.holdActive(board.workspaceId())) return false;
        owners.ofBoardJob(board.workspaceId(), board.boardId());
        return true;
    }

    /**
     * The sealed review that the leased request answers: its event's own job and admission. The seal post reads it
     * before {@link #holdForRead}, which locks the review, and its call names it. It binds the board, which row-level
     * security needs, and takes no lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SealedReviewRef> sealedOf(BoardAttemptLease lease) {
        var board = lease.board();
        owners.ofBoardJob(board.workspaceId(), board.boardId());
        var request = attempts.requestOf(board.workspaceId(), board.boardId(), lease.requestId())
                .orElse(null);
        if (request == null) return Optional.empty();
        return switch (rules(request.getKind())) {
            case ReviewKindRules review -> review.sealedOfBoard(board, lease.requestId());
            case null, default -> Optional.empty();
        };
    }

    /**
     * Records what a board call read as its attempt's basis, in the read transaction after {@link #holdForRead} and the
     * reads, so the edges name what was read. Nothing is recorded for a lease that no longer holds its attempt.
     *
     * @return whether the lease still held the attempt and the basis was recorded
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordBasis(BoardAttemptLease lease, List<BasisEdge> edges) {
        var board = lease.board();
        if (!holds(lease)) return false;
        var attempt = attempts.attemptOf(board.workspaceId(), board.boardId(), lease.attemptId())
                .orElse(null);
        if (attempt == null) return false;
        basis.record(attempt, edges);
        return true;
    }

    /** Whether the lease still holds its attempt of a live, current request; the caller holds both rows. */
    private boolean holds(BoardAttemptLease lease) {
        var board = lease.board();
        var held = attempts.held(
                board.workspaceId(), board.boardId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken());
        // A request that settled, moved or expired is ended by the claim and the control pass, which never wait.
        return held.getHeld() && held.getLive() && held.getCurrent();
    }

    /**
     * Each review's key, in {@code id::text} order, without waiting. False when one is gone or a retention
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
        return kinds.stream().filter(rules -> rules.kind() == kind).findFirst().orElse(null);
    }

    /**
     * The request that the lease's attempt answers, its kind and its review, read with no lock: none of them changes
     * after intake. Null when the attempt is gone or answers another request than the lease names.
     */
    private MentorBoardAttemptRepository.@Nullable Answers answers(BoardAttemptLease lease) {
        var board = lease.board();
        return attempts.answers(board.workspaceId(), board.boardId(), lease.attemptId())
                .filter(found -> found.getRequest().equals(lease.requestId()))
                .orElse(null);
    }

    /**
     * Records the refusal before a lease. A held row leaves the request for the next pass.
     */
    private boolean refuseBeforeLease(
            ReviewScope.Board board, UUID review, UUID request, MentorRequest.EndReason reason) {
        long workspace = board.workspaceId();
        long id = board.boardId();
        if (!reviews.tryHoldKey(workspace, review)
                || attempts.lockLiveOrSkip(workspace, id, request).isEmpty()) return false;
        int live = attempts.liveAttempts(workspace, id, request);
        var ended = End.failed(reason).attempt();
        if (attempts.endLiveOrSkip(workspace, id, request, ended.name()) < live) return false;
        var _ = attempts.settle(workspace, id, request, MentorRequest.State.FAILED.name(), reason.name());
        endings.withheldWithoutWaiting(board, review, reason);
        return true;
    }

    private BoardReviewUse.BoardUse heldUse(long workspace, UUID review) {
        var use = reviewUse.boardUse(workspace, review, true);
        if (use == BoardReviewUse.Refused.WAIT)
            throw new CannotAcquireLockException("Board review authority is temporarily unavailable");
        return use;
    }

    private static MentorRequest.EndReason endReason(BoardReviewUse.Refused use) {
        return switch (use) {
            case BOARD_REVIEWS_OFF -> MentorRequest.EndReason.BOARD_REVIEWS_OFF;
            case CONSENT_CHANGED -> MentorRequest.EndReason.CONSENT_CHANGED;
            case AUTHORIZATION_CHANGED -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
            case WAIT -> throw new IllegalArgumentException("Board review authority is still pending");
        };
    }

    /** The copy fence and the workspace, shared and without waiting, then the board's binding. */
    private boolean held(ReviewScope.Board board) {
        if (!copies.tryHoldForCapture() || workspaces.tryHold(board.workspaceId()) != WorkspaceLocks.Hold.ACTIVE)
            return false;
        owners.ofBoardJob(board.workspaceId(), board.boardId());
        return true;
    }

    private static @Nullable End guards(
            MentorRequestKindRules rules, MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        @Nullable End refused = authority(rules, request, attempt);
        if (refused != null) return refused;
        boolean read = outcome instanceof Outcome.Reviewed || outcome instanceof Outcome.BoardReviewed;
        if (read && !rules.basisCurrent(request, attempt, outcome))
            return End.failed(MentorRequest.EndReason.BASIS_CHANGED);
        return null;
    }

    private static @Nullable End authority(MentorRequestKindRules rules, MentorRequest request, MentorAttempt attempt) {
        return rules.authorityRefusal(request, attempt).map(End::failed).orElse(null);
    }

    /** The route that the attempt froze, or null before its first prepare. */
    static @Nullable FrozenRoute frozen(MentorAttempt attempt) {
        if (attempt.getRouteModelCatalog() == null) return null;
        return FrozenRoute.workspace(
                Objects.requireNonNull(attempt.getRouteWorkspaceId()),
                Objects.requireNonNull(attempt.getRouteModelCatalog()),
                Objects.requireNonNull(attempt.getRouteModelId()),
                Objects.requireNonNull(attempt.getRouteConnectionId()));
    }

    /** How an attempt ends, and how its request settles: a null request state leaves the request as it is. */
    private record End(
            MentorAttempt.EndReason attempt,
            MentorRequest.@Nullable State request,
            MentorRequest.@Nullable EndReason reason) {

        /** The request failed for {@code reason}; a consent change ends the attempt the same way (R2 § 2.3). */
        static End failed(MentorRequest.EndReason reason) {
            var attempt = switch (reason) {
                case CONSENT_CHANGED -> MentorAttempt.EndReason.CONSENT_CHANGED;
                case NOT_ADMITTED, BOARD_REVIEWS_OFF -> MentorAttempt.EndReason.NOT_ADMITTED;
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
         * § 2.2's rules that come before any outcome: the request settled or moved on. Its deadline is not among them:
         * every attempt's work deadline falls at or before its request's, and a held lease needs a work deadline still
         * ahead, so a held attempt's request has not expired. The control pass expires it once the lease is gone.
         */
        private static @Nullable End precedence(MentorBoardAttemptRepository.Held held) {
            if (!held.getLive()) return new End(MentorAttempt.EndReason.FENCED, null, null);
            if (!held.getCurrent()) return new End(MentorAttempt.EndReason.VERSION_STALE, null, null);
            return null;
        }

        static End of(Outcome outcome) {
            return switch (outcome) {
                // A board's seal post ends its request as any review decision does; its writes are the board commit's.
                case Outcome.Reviewed _, Outcome.BoardReviewed _ ->
                    new End(
                            MentorAttempt.EndReason.ANSWERED,
                            MentorRequest.State.ANSWERED,
                            MentorRequest.EndReason.REVIEWED);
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
}
