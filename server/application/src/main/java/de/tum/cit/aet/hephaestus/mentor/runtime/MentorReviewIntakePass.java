package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSilences;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Takes the board's workspace, copy fence and owner row before its events, then the review key before opening a request. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorReviewIntakePass {
    static final Duration LIFETIME = Duration.ofHours(2);
    private static final double LIFETIME_SECONDS = (double) LIFETIME.toSeconds();

    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final MentorReviewRepository rows;
    private final ReviewAuthority authority;
    private final ReviewKeyLock reviews;
    private final WorkspaceLocks workspaces;
    private final MentorBoardOwnerRepository boardOwners;
    private final MentorReviewSignals signals;
    private final ReviewSilences silences;

    @Transactional
    public int admit(ReviewScope.Board board, int limit) {
        long workspace = board.workspaceId();
        long id = board.boardId();
        // An inactive workspace takes no new work, and its purge removes the events.
        if (limit <= 0 || workspaces.tryHold(workspace) != WorkspaceLocks.Hold.ACTIVE || !copies.tryHoldForCapture())
            return 0;
        owners.ofBoardJob(workspace, id);
        var _ = boardOwners.upsert(workspace, id);
        if (boardOwners.lockOrSkip(workspace, id).isEmpty()) return 0;
        return take(board, rows.lockPendingBoardOrSkip(workspace, id, LIFETIME_SECONDS, limit));
    }

    private int take(ReviewScope.Board board, List<MentorReviewRepository.Pending> pending) {
        int taken = 0;
        for (var event : pending) {
            // A purge that holds the workspace or the review waits for this event, so this pass waits for neither.
            if (workspaces.tryHold(event.getWorkspaceId()) == WorkspaceLocks.Hold.BUSY) continue;
            @Nullable Reason refused = unopenable(event);
            // Both the request and the record of a refusal check the review's key.
            if (!reviews.tryHoldKey(event.getWorkspaceId(), event.getReviewId())) continue;
            if (refused == null) refused = refusal(board, event);
            taken++;
            if (refused == null) {
                open(board, event.getId());
            } else if (rows.recordBoard(event.getId(), board.workspaceId(), board.boardId(), refused.name()) == 0) {
                continue;
            } else {
                silences.toBoard(event.getWorkspaceId(), event.getReviewId(), refused);
            }
            signals.eventTaken(event, refused);
        }
        return taken;
    }

    private void open(ReviewScope.Board owner, UUID event) {
        UUID request = UUID.randomUUID();
        UUID attempt = UUID.randomUUID();
        long workspace = owner.workspaceId();
        long board = owner.boardId();
        boolean opened = rows.openBoardRequest(request, event, workspace, board, LIFETIME_SECONDS) == 1
                && rows.queueBoardAttempt(attempt, request, workspace, board) == 1
                && rows.markBoardOpened(event, workspace, board, request) == 1;
        if (!opened) throw new IllegalStateException("Mentor event " + event + " opened no single request");
    }

    /** Why the event can open no request, from its own row alone; no lock is needed to know it. */
    private static @Nullable Reason unopenable(MentorReviewRepository.Pending event) {
        // A pass that starts after the deadline, such as the first one after the flag goes on, opens no late work.
        if (event.getExpired()) return Reason.EXPIRED;
        return event.getAdmissionDigest() == null ? Reason.EVENT_MISMATCH : null;
    }

    /** Why the event opens no request for its owner, under the review's key and then the authority's own locks. */
    private @Nullable Reason refusal(ReviewScope.Board board, MentorReviewRepository.Pending event) {
        var review = new SealedReviewRef(
                event.getWorkspaceId(),
                event.getReviewId(),
                event.getJobId(),
                Objects.requireNonNull(event.getAdmissionDigest()));
        return authority.openRefusal(board, review).orElse(null);
    }
}
