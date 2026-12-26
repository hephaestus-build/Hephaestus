package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewSealedIntake;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Passes each sealed review to the mentor's {@link MentorReviewSealedIntake}, which owns the transaction rule. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SealedReviewHandoffs implements SealedTeamReviewHandoff {
    private final MentorReviewSealedIntake intake;

    @Override
    public List<Long> lockMembers(long workspaceId, UUID teamId) {
        return intake.lockMembers(workspaceId, teamId);
    }

    @Override
    public TeamAdmission admitTeam(SealedTeamReview sealed) {
        return intake.admitTeam(sealed);
    }
}
