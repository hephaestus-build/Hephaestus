package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

// After the results (20): erasers lock results before their feedback, so a merge that did the reverse could deadlock
// with them.
@Component
@Order(25)
@RequiredArgsConstructor
public class FeedbackAccountAbsorptionContributor implements AccountAbsorptionContributor {

    private final FeedbackRepository feedback;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyLocationRepository copyLocations;

    @Override
    public void beforeAbsorb(long claimedAccountId, long unclaimedAccountId) {
        basis.deferDeveloperConstraints();
    }

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        feedback.absorbDeveloper(claimedAccountId, unclaimedAccountId);
        basis.absorbDeveloper(claimedAccountId, unclaimedAccountId);
        copyLocations.absorb(claimedAccountId, unclaimedAccountId);
    }

    @Override
    public void afterAbsorb(long claimedAccountId, long unclaimedAccountId) {
        basis.validateDeveloperConstraints();
    }
}
