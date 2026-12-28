package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewSealedIntake;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Passes each sealed review to the mentor's {@link MentorReviewSealedIntake}, which owns the transaction rule. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SealedReviewHandoffs implements SealedBoardReviewHandoff {
    private final MentorReviewSealedIntake intake;

    @Override
    public BoardAdmission admitBoard(SealedBoardReview sealed) {
        return intake.admitBoard(sealed);
    }
}
