package de.tum.cit.aet.hephaestus.mentoring.conversations.review;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.CommentsOnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DeliveredWorkFeedbackService {
    private static final int MAX_COMMENTS = 50;

    private final ProductItemQuery items;
    private final ProductReferenceQuery references;
    private final CommentsOnWork feedback;
    private final CurrentDeveloperLookup developer;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DeliveredWorkFeedbackDTO get(long ws, String url) {
        var item = items.atUrl(ws, url);
        if (item.isEmpty()) return new DeliveredWorkFeedbackDTO(null, List.of());
        long id = item.get().itemId();
        var ref = references.items(ws, List.of(id)).get(id);
        var account = developer.currentDeveloperId();
        var comments = account.isEmpty() || ref == null
                ? List.<CommentsOnWork.Comment>of()
                : feedback.onWork(ws, account.get(), id).stream()
                        .limit(MAX_COMMENTS)
                        .toList();
        if (comments.isEmpty()) {
            if (ref != null && ref.reference() instanceof ProviderReference.Visible)
                return new DeliveredWorkFeedbackDTO(ref, List.of());
            // Work that this person may not open gets the answer of unknown work.
            items.requireToolAnswers(ws, url);
            return new DeliveredWorkFeedbackDTO(null, List.of());
        }
        var pieces = comments.stream()
                .map(one -> new DeliveredWorkFeedbackItemDTO(one.id(), one.at(), one.practices(), List.of(one.copy())))
                .toList();
        return new DeliveredWorkFeedbackDTO(ref, pieces);
    }
}
