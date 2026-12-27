package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountErasureContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class FeedbackAccountErasureAdapter implements AccountErasureContributor {
    private final ProductFeedbackRepository feedback;
    private final ProductFeedbackConsentRepository consents;
    private final IssueErasure erasure;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        erasure.ofAccount(accountId);
        feedback.deleteAllByAccountId(accountId);
        consents.deleteAllByAccountId(accountId);
    }
}
