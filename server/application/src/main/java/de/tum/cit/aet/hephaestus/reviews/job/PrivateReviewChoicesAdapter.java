package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers for a capture with the rule that decides whether its private review can start. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateReviewChoicesAdapter implements PrivateReviewChoices {
    private final ReviewModelBindings bindings;

    @Override
    public Answer forReview(long workspaceId, long accountId) {
        return bindings.requesterRefusal(workspaceId, accountId)
                .map(refusal -> refusal == ReviewModelBindings.RequesterAiRefusal.NO_CHOICE
                        ? Answer.NOT_CHOSEN
                        : Answer.NOT_PERMITTED)
                .orElse(Answer.PERMITTED);
    }
}
