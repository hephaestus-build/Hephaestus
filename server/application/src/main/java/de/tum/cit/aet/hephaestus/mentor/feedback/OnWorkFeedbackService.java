package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class OnWorkFeedbackService implements OnWorkFeedback {
    private final FeedbackPreparationStore store;
    private final FeedbackRepair repairs;
    private final FeedbackReviews reviews;

    @Override
    public boolean hold(long workspaceId, UUID reviewId) {
        return store.hold(workspaceId, reviewId);
    }

    @Override
    public boolean superseded(long workspaceId, UUID reviewId) {
        return store.superseded(workspaceId, reviewId);
    }

    @Override
    public Optional<ReviewStatus> status(long workspaceId, UUID reviewId) {
        return store.status(workspaceId, reviewId);
    }

    @Override
    public PreparedPackage submit(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        try {
            if (drafts.stream().noneMatch(draft -> draft.edit() != null))
                return store.prepareSealed(workspaceId, reviewId, drafts);
            return editOwn(workspaceId, reviewId, drafts);
        } catch (FeedbackPreparationRefusal refused) {
            throw new Refused(reason(refused.reason()), detail(refused), refused);
        } catch (ResponseStatusException refused) {
            throw new Refused(Reason.NOT_PUBLISHABLE, detail(refused), refused);
        }
    }

    @Override
    public void decided(long workspaceId, UUID reviewId) {
        reviews.settledOnWork(workspaceId, reviewId);
    }

    private PreparedPackage editOwn(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        try {
            var draft = drafts.getFirst();
            if (drafts.size() != 1
                    || draft.workspaceId() != workspaceId
                    || !draft.reviewId().equals(reviewId))
                throw new IllegalArgumentException("A correction needs one draft of the sealed review.");
            var edit = Objects.requireNonNull(draft.edit());
            return repairs.prepare(draft, edit.targetId(), edit.draftId());
        } catch (IllegalArgumentException refused) {
            throw new Refused(Reason.NOT_PUBLISHABLE, "The correction is no longer publishable.", refused);
        }
    }

    private static String detail(ResponseStatusException refused) {
        return Objects.requireNonNullElse(
                refused.getReason(), refused.getStatusCode().toString());
    }

    private static Reason reason(FeedbackPreparationRefusal.Reason reason) {
        return switch (reason) {
            case NOT_SEALED -> Reason.NOT_SEALED;
            case RECIPIENT_UNAVAILABLE -> Reason.RECIPIENT_UNAVAILABLE;
            case OTHER_CONTENT -> Reason.OTHER_CONTENT;
            case SUPERSEDED -> Reason.SUPERSEDED;
        };
    }
}
