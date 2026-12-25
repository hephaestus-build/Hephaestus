package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeDeletion;
import de.tum.cit.aet.hephaestus.workspaces.review.TeamReviewSetupPracticeRemoval;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A practice leaves the team setups before it is deleted. Practices does not know the setups. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TeamReviewSetupPracticeDeletion implements PracticeDeletion {

    private final TeamReviewSetupPracticeRemoval setups;

    @Override
    public void beforePracticeDeletion(long workspaceId, long practiceId) {
        setups.beforePracticeDeletion(workspaceId, practiceId);
    }
}
