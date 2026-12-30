package de.tum.cit.aet.hephaestus.work.submission.capture;

import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.BOARD_REVIEWS_OFF;
import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.NO_AI_CHOICE;
import static de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException.Reason.OWN_AI_CHOICE;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Refuses a board that no board review may read, so that it is not stored. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewGate {
    private final WorkspaceQueries workspaces;
    private final SharedWorkAiPermission sharedWorkAi;
    private final BoardReviewChoices choices;

    /** The reasons of the workspace come before the member's own. */
    public void require(long workspaceId, long accountId) {
        if (!sharedWorkAi.permitsSharedWork(workspaceId)
                || workspaces
                        .findById(workspaceId)
                        .filter(sharedWorkAi::takesBoardReviews)
                        .isEmpty()) throw new CaptureRefusedException(BOARD_REVIEWS_OFF);
        switch (choices.forReview(workspaceId, accountId)) {
            case PERMITTED -> {}
            case NOT_CHOSEN -> throw new CaptureRefusedException(NO_AI_CHOICE);
            case NOT_PERMITTED -> throw new CaptureRefusedException(OWN_AI_CHOICE);
        }
    }
}
