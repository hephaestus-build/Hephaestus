package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns one owner's sealed reviews into mentor work (ADR 0160), for an account or for a project team (ADR 0165): each
 * {@code PENDING} {@code REVIEW_SEALED} event opens request v1 of kind {@code REVIEW} with one queued background attempt
 * and becomes {@code OPENED}, or becomes {@code RECORDED} with the reason it opened nothing, which also ends the
 * review's feedback records ({@link ReviewEndings}). Database only. Where another pass or a workspace purge can hold a
 * row, it skips instead of waiting: the copy fence, the owner row, and each event with its workspace and review are
 * try-locks, so a held one leaves its work to the next pass. It waits only for the shared locks that its authority
 * takes, which are the author's write fence and membership row, or the team's row, and for a feedback record that the
 * end of the review writes: a change holds each of them for one short transaction. It also gives the review runner the
 * accounts with due work and the sealed review that an attempt answers.
 *
 * <p>Lock order: the copy fence shared, for an account its write fence, the owner row, the events, each event's
 * workspace shared and its review, then the authority's membership or team row, before the request and attempt inserts or
 * the feedback records. A team's pass holds the workspace before its owner row, whose first insert takes it. A
 * workspace purge holds the workspace before it locks any mentor row, so a pass never opens a request between the
 * purge's lock passes, and a purge that starts later waits until the pass commits (transactions.mdx § 6).
 * The event comes before its review, and both are try-locks, so neither order waits. The seal takes the review, then the
 * fence shared; two share locks never wait on each other, so the seal never waits for this pass.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorReviewIntakePass {
    /** A team's or a work place's review ends this long after its seal: when its work-place handoff expires. */
    static final Duration LIFETIME = Duration.ofHours(2);

    /**
     * A person's review ends this long after its seal: when its inputs are no longer kept. After {@link #LIFETIME} only
     * the practice page is written.
     */
    static final Duration PERSONAL_LIFETIME = Duration.ofHours(24);

    private static final double LIFETIME_SECONDS = (double) LIFETIME.toSeconds();
    private static final double PERSONAL_LIFETIME_SECONDS = (double) PERSONAL_LIFETIME.toSeconds();

    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final OwnerScope owners;
    private final MentorReviewRepository rows;
    private final ReviewAuthority authority;
    private final ReviewKeyLock reviews;
    private final WorkspaceLocks workspaces;
    private final MentorTeamOwnerRepository teamOwners;
    private final MentorReviewSignals signals;
    private final OnWorkFeedback onWork;
    private final ReviewEndings endings;

    /**
     * The accounts after {@code after}, in id order, with a sealed review that waits for intake or a live review
     * request. Each account's work then runs in its own transaction, bound to that account.
     */
    public List<Long> owners(long after, int limit) {
        return rows.owners(after, limit);
    }

    /**
     * Up to {@code limit} accounts with a review attempt to claim now, the one whose request ends first leading, across
     * every account, for the review runner. IDs only.
     */
    public List<Long> due(int limit) {
        return rows.due(limit, MentorAttempt.MAX_CLAIMS);
    }

    /** The sealed review that the account's attempt answers, read under the account's owner scope. */
    @Transactional
    public Optional<SealedReviewRef> sealed(AttemptLease lease) {
        owners.ofJob(lease.accountId());
        return rows.sealedOf(lease.accountId(), lease.requestId()).flatMap(ReviewKindRules::ref);
    }

    /**
     * Whether an earlier step of the lease's request, under this or an earlier claim, stored the work's part
     * ({@link MentorAttempts#keepWork}), so only the person's practice page is left.
     */
    @Transactional(readOnly = true)
    public boolean workKept(AttemptLease lease) {
        owners.ofJob(lease.accountId());
        return rows.workKept(lease.accountId(), lease.requestId());
    }

    /** Takes up to {@code limit} of the account's waiting events; returns how many it opened or recorded. */
    @Transactional
    public int admit(long account, int limit) {
        if (limit <= 0 || !copies.tryHoldForCapture()) return 0;
        boolean admitted = removals.holdForAccount(account, Removals.AccountWrite.CONTENT);
        owners.ofJob(account);
        // A refused account writes no owner row; recording its events needs only the events' own locks.
        if (admitted) {
            var _ = rows.insertOwner(account);
            if (rows.lockOwnerOrSkip(account).isEmpty()) return 0;
        }
        var pending = rows.lockPendingOrSkip(account, PERSONAL_LIFETIME_SECONDS, limit);
        return take(new ReviewScope.Personal(account), pending, admitted ? null : Reason.OWNER_REFUSED);
    }

    /** {@link #admit(long, int)} for a project team's waiting events, bound to the team: they name no account. */
    @Transactional
    public int admit(ReviewScope.Team team, int limit) {
        long workspace = team.workspaceId();
        UUID id = team.teamId();
        // An inactive workspace takes no new work, and its purge removes the events.
        if (limit <= 0 || workspaces.tryHold(workspace) != WorkspaceLocks.Hold.ACTIVE || !copies.tryHoldForCapture())
            return 0;
        owners.ofTeamJob(workspace, id);
        var _ = teamOwners.upsert(workspace, id);
        if (teamOwners.lockOrSkip(workspace, id).isEmpty()) return 0;
        return take(team, rows.lockPendingTeamOrSkip(workspace, id, LIFETIME_SECONDS, limit), null);
    }

    /**
     * Opens or records each of the owner's locked events.
     *
     * @param ownerRefused why the owner takes no work at all, or null
     */
    private int take(ReviewScope scope, List<MentorReviewRepository.Pending> pending, @Nullable Reason ownerRefused) {
        int taken = 0;
        for (var event : pending) {
            // A purge that holds the workspace or the review waits for this event, so this pass waits for neither.
            if (workspaces.tryHold(event.getWorkspaceId()) == WorkspaceLocks.Hold.BUSY) continue;
            @Nullable Reason refused = ownerRefused != null ? ownerRefused : unopenable(event);
            // Both the request and the record of a refusal check the review's key.
            if (!reviews.tryHoldKey(event.getWorkspaceId(), event.getReviewId())) continue;
            if (refused == null) refused = refusal(scope, event);
            // While a person's review runs, its end would find no decision and leave a comment without its answer. A
            // team's review never posts on the work.
            boolean reports = refused != null && scope instanceof ReviewScope.Personal;
            if (reports && running(event)) continue;
            taken++;
            if (refused == null) {
                open(scope, event.getId());
            } else if (!leave(scope, event.getId(), refused)) {
                continue;
            } else {
                endings.eventRefused(scope, event.getWorkspaceId(), event.getReviewId(), refused);
            }
            if (reports) onWork.decided(event.getWorkspaceId(), event.getReviewId());
            signals.eventTaken(event, refused);
        }
        return taken;
    }

    private boolean running(MentorReviewRepository.Pending event) {
        return onWork.status(event.getWorkspaceId(), event.getReviewId())
                .filter(status -> !status.isTerminal())
                .isPresent();
    }

    /** Records on the event why it opens nothing. */
    private boolean leave(ReviewScope scope, UUID event, Reason reason) {
        return switch (scope) {
            case ReviewScope.Personal(long account) -> rows.record(event, account, reason.name()) == 1;
            case ReviewScope.Team(long workspace, UUID team) ->
                rows.recordTeam(event, workspace, team, reason.name()) == 1;
            case ReviewScope.WorkPlace _ -> throw notTaken();
        };
    }

    private void open(ReviewScope scope, UUID event) {
        UUID request = UUID.randomUUID();
        UUID attempt = UUID.randomUUID();
        boolean opened = switch (scope) {
            case ReviewScope.Personal(long account) ->
                rows.openRequest(request, event, account, PERSONAL_LIFETIME_SECONDS) == 1
                        && rows.queueAttempt(attempt, request, account) == 1
                        && rows.markOpened(event, account, request) == 1;
            case ReviewScope.Team(long workspace, UUID team) ->
                rows.openTeamRequest(request, event, workspace, team, LIFETIME_SECONDS) == 1
                        && rows.queueTeamAttempt(attempt, request, workspace, team) == 1
                        && rows.markTeamOpened(event, workspace, team, request) == 1;
            case ReviewScope.WorkPlace _ -> throw notTaken();
        };
        if (!opened) throw new IllegalStateException("Mentor event " + event + " opened no single request");
    }

    /** A work place's sealed review goes to its inbox: this pass takes only a person's or a team's events. */
    private static IllegalArgumentException notTaken() {
        return new IllegalArgumentException("The review intake pass takes no work place's event");
    }

    /** Why the event can open no request, from its own row alone; no lock is needed to know it. */
    private static @Nullable Reason unopenable(MentorReviewRepository.Pending event) {
        // A pass that starts after the deadline, such as the first one after the flag goes on, opens no late work.
        if (event.getExpired()) return Reason.EXPIRED;
        return event.getAdmissionDigest() == null ? Reason.EVENT_MISMATCH : null;
    }

    /** Why the event opens no request for its owner, under the review's key and then the authority's own locks. */
    private @Nullable Reason refusal(ReviewScope scope, MentorReviewRepository.Pending event) {
        var review = new SealedReviewRef(
                event.getWorkspaceId(),
                event.getReviewId(),
                event.getJobId(),
                Objects.requireNonNull(event.getAdmissionDigest()));
        var refusal = scope instanceof ReviewScope.Team team
                ? authority.openRefusal(team, review)
                : authority.refusal(scope, review);
        return refusal.orElse(null);
    }
}
