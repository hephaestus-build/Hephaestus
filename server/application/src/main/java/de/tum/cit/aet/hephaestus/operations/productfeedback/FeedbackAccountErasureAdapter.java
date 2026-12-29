package de.tum.cit.aet.hephaestus.operations.productfeedback;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class FeedbackAccountErasureAdapter {
    private final ProductFeedbackRepository feedback;
    private final ProductFeedbackConsentRepository consents;
    private final IssueErasure erasure;

    @Transactional
    public void eraseAccount(long accountId) {
        erasure.ofAccount(accountId);
        feedback.deleteAllByAccountId(accountId);
        consents.deleteAllByAccountId(accountId);
    }
}
