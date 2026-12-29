package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The report and steps of a live trial can quote the same copy. An unavailable saved case hides the whole trial. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TrialCopyAccess {
    private final SavedTrialInputs saved;
    private final ReviewItemRepository items;
    private final ReviewItemCustody custody;
    private final List<SourcePeople> people;

    public boolean withheld(Review review) {
        if (review.getKind() != ReviewKind.TRIAL || review.isSavedTrial()) return false;
        if (!saved.available(review)) return true;
        // An opt-out deletes the author's messages before it can clear the copy. The remaining thread can
        // still be readable, so ask about the people recorded on this copy as well.
        long ws = review.getWorkspaceId();
        return people.stream()
                .filter(owner -> owner.itemKinds().contains(review.getItemKind()))
                .anyMatch(owner -> owner.withholdsCopy(ws, review.getCreatedAt(), () -> {
                    var members = items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(ws, review.getId());
                    return custody.custodies(ws, members).values().stream()
                            .flatMap(record -> record.copiedIdentities().stream())
                            .toList();
                }));
    }
}
