package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
class WorkContributionStore implements WorkContributions {

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer accept(Contribution contribution) {
        throw new UnsupportedOperationException("Shared comments on the work are not stored yet.");
    }
}
