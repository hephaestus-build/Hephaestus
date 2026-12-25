package de.tum.cit.aet.hephaestus.work.submission.capture;

import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.NO_AI_CHOICE;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.OWN_AI_CHOICE;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.PRIVATE_REVIEWS_OFF;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.SHARED_WORK_AI_OFF;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Refuses a board that no private review may read, so that it is not stored. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateReviewGate {
    private final WorkspaceQueries workspaces;
    private final TeamAiPermission sharedWorkAi;
    private final PrivateReviewChoices choices;

    /** The reasons of the workspace come before the member's own. */
    void require(long workspaceId, long accountId) {
        if (!sharedWorkAi.permitsTeamWork(workspaceId)) throw new TeamSubmissionRefusedException(SHARED_WORK_AI_OFF);
        if (workspaces
                .findById(workspaceId)
                .filter(sharedWorkAi::takesPrivateReviews)
                .isEmpty()) throw new TeamSubmissionRefusedException(PRIVATE_REVIEWS_OFF);
        switch (choices.forReview(workspaceId, accountId)) {
            case PERMITTED -> {}
            case NOT_CHOSEN -> throw new TeamSubmissionRefusedException(NO_AI_CHOICE);
            case NOT_PERMITTED -> throw new TeamSubmissionRefusedException(OWN_AI_CHOICE);
        }
    }
}
