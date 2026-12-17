package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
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
            return store.prepareSealed(workspaceId, reviewId, drafts);
        } catch (FeedbackPreparationRefusal refused) {
            throw new Refused(reason(refused.reason()), detail(refused), refused);
        } catch (ResponseStatusException refused) {
            throw new Refused(Reason.NOT_PUBLISHABLE, detail(refused), refused);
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
