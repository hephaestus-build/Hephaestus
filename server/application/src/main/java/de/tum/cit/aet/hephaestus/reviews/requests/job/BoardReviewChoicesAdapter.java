package de.tum.cit.aet.hephaestus.reviews.requests.job;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers for a capture with the rule that decides whether its board review can start. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewChoicesAdapter implements BoardReviewChoices {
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
