package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff.BoardAdmission;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff.SealedBoardReview;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Records the seal's event for its board, in the seal's transaction, which holds the board. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorReviewSealedIntake {
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final MentorEventRepository events;
    private final Clock clock;

    public BoardAdmission admitBoard(SealedBoardReview sealed) {
        if (!copies.heldForCapture()) throw new IllegalStateException("A board review's event needs the seal's fence");
        owners.ofBoardJob(sealed.workspaceId(), sealed.boardId());
        // A random id keeps the review key the only unique key that two seals of one review can meet.
        UUID id = UUID.randomUUID();
        if (events.insertBoardReviewSealed(id, sealed, clock.instant()) == 1) return new BoardAdmission.Admitted(id);
        return events.findBoardReviewSealed(sealed)
                .<BoardAdmission>map(existing -> new BoardAdmission.Admitted(UUID.fromString(existing)))
                .orElse(new BoardAdmission.Mismatched());
    }
}
