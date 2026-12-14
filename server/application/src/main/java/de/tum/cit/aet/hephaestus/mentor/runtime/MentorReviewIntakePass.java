package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns one account's sealed reviews into mentor work (ADR 0160): each {@code PENDING} {@code REVIEW_SEALED} event
 * opens request v1 of kind {@code REVIEW} with one queued background attempt and becomes {@code OPENED}, or becomes
 * {@code RECORDED} with the reason it opened nothing. An event whose review has not ended stays {@code PENDING} and
 * uncounted until the review ends or the event expires. Database only. Where another pass or a workspace purge can hold
 * a row, it skips instead of waiting: the copy fence, the owner row, and each event with its workspace and review are
 * try-locks, so a held one leaves its work to the next pass. It waits only for the shared locks of the author's write fence and
 * membership row, which an account or membership change holds for one short transaction.
 *
 * <p>Lock order: the copy fence shared, the account's write fence, the owner row, the events, each event's workspace
 * shared and, for an event that may open a request, its review, then the authority's membership row, before the request
 * and attempt inserts. A workspace purge holds the workspace before it locks any mentor row, so a pass never opens a
 * request between the purge's lock passes, and a purge that starts later waits until the pass commits
 * (transactions.mdx § 6). The event comes before its review: its row says whether the review is needed at all, and
 * both are try-locks, so neither order waits. The seal takes the review, then the fence shared; two share locks never
 * wait on each other, so the seal never waits for this pass.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorReviewIntakePass {
    /** A review's mentor work ends this long after its seal: when its work-place handoff expires. */
    static final Duration LIFETIME = Duration.ofHours(2);

    private static final double LIFETIME_SECONDS = (double) LIFETIME.toSeconds();

    /** The ends of a review that leave results for the mentor; one that failed or was cancelled leaves none. */
    private static final Set<ReviewStatus> ANSWERABLE = EnumSet.of(ReviewStatus.COMPLETE, ReviewStatus.PARTIAL);

    private final PersonDataCopyFence copies;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;
    private final MentorReviewRepository rows;
    private final ReviewAuthority authority;
    private final ReviewKeyLock reviews;
    private final WorkspaceLocks workspaces;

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

    /** Takes up to {@code limit} of the account's waiting events; returns how many it opened or recorded. */
    @Transactional
    public int admit(long account, int limit) {
        if (limit <= 0 || !copies.tryHoldForCapture()) return 0;
        boolean admitted = fence.holdForAccountWrite(account);
        owners.ofJob(account);
        // A refused account writes no owner row; recording its events needs only the events' own locks.
        if (admitted) {
            var _ = rows.insertOwner(account);
            if (rows.lockOwnerOrSkip(account).isEmpty()) return 0;
        }
        var pending = rows.lockPendingOrSkip(account, LIFETIME_SECONDS, limit);
        int taken = 0;
        for (var event : pending) {
            // A purge that holds the workspace or the review waits for this event, so this pass waits for neither.
            if (workspaces.tryHold(event.getWorkspaceId()) == WorkspaceLocks.Hold.BUSY) continue;
            @Nullable Reason refused = admitted ? unopenable(event) : Reason.OWNER_REFUSED;
            // Only a request's insert checks the review's key: take it only for an event that may open one.
            if (refused == null) {
                @Nullable
                ReviewStatus held = reviews.tryHoldKey(event.getWorkspaceId(), event.getReviewId())
                        .orElse(null);
                if (held == null) continue;
                // The seal writes the event while its review runs, and the completion pass closes the review later.
                // The mentor's package needs a closed review, so the event waits for the close, or for its expiry.
                if (!held.isTerminal()) continue;
                if (!ANSWERABLE.contains(held)) refused = Reason.REVIEW_UNFINISHED;
            }
            taken++;
            if (refused == null) refused = refusal(account, event);
            if (refused != null) {
                var _ = rows.record(event.getId(), account, refused.name());
                continue;
            }
            UUID request = UUID.randomUUID();
            if (rows.openRequest(request, event.getId(), account, LIFETIME_SECONDS) != 1
                    || rows.queueAttempt(UUID.randomUUID(), request, account) != 1
                    || rows.markOpened(event.getId(), account, request) != 1) {
                throw new IllegalStateException("Mentor event " + event.getId() + " opened no single request");
            }
        }
        return taken;
    }

    /** Why the event can open no request, from its own row alone; no lock is needed to know it. */
    private static @Nullable Reason unopenable(MentorReviewRepository.Pending event) {
        // A pass that starts after the deadline, such as the first one after the flag goes on, opens no late work.
        if (event.getExpired()) return Reason.EXPIRED;
        return event.getAdmissionDigest() == null ? Reason.EVENT_MISMATCH : null;
    }

    /** Why the owner may not have the review, under the review's key and then the authority's own locks. */
    private @Nullable Reason refusal(long account, MentorReviewRepository.Pending event) {
        var review = new SealedReviewRef(
                event.getWorkspaceId(),
                event.getReviewId(),
                event.getJobId(),
                Objects.requireNonNull(event.getAdmissionDigest()));
        return authority.refusal(new ReviewScope.Personal(account), review).orElse(null);
    }
}
