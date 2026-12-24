package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Publishes the method's one review slot; credentials and prices stay in runtime admission. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewModelBindingsAdapter implements ReviewModelBindings, PrivateReviewChoices {
    private final RunModelRoutes routing;
    private final ReviewMethodVerifier methods;
    private final MemberAiPreferences preferences;

    @Override
    @Transactional(readOnly = true)
    public List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds) {
        if (developerIds.isEmpty()) return List.of(new BoundModelSlot("review", ModelKind.CHAT, null));
        return slots(ReviewModelScope.of(null, developerIds).route(routing, workspaceId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<BoundModelSlot> modelsForRequester(long workspaceId, long requesterId) {
        return slots(ReviewModelScope.ofRequester(requesterId).route(routing, workspaceId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RequesterAiRefusal> requesterRefusal(long workspaceId, long requesterId) {
        var choice = preferences.forDeveloper(requesterId).choice();
        if (choice == null) return Optional.of(RequesterAiRefusal.NO_CHOICE);
        return switch (choice) {
            case NO_AI -> Optional.of(RequesterAiRefusal.NO_AI);
            case CLOUD -> Optional.empty();
            case IN_HOUSE_ONLY ->
                ReviewModelScope.ofRequester(requesterId).choiceExcludesEveryReadyModel(routing, workspaceId)
                        ? Optional.of(RequesterAiRefusal.ONLY_IN_HOUSE)
                        : Optional.empty();
        };
    }

    @Override
    @Transactional(readOnly = true)
    public PrivateReviewChoices.Answer forReview(long workspaceId, long accountId) {
        return requesterRefusal(workspaceId, accountId)
                .map(refusal -> refusal == RequesterAiRefusal.NO_CHOICE
                        ? PrivateReviewChoices.Answer.NOT_CHOSEN
                        : PrivateReviewChoices.Answer.NOT_PERMITTED)
                .orElse(PrivateReviewChoices.Answer.PERMITTED);
    }

    private List<BoundModelSlot> slots(Optional<ModelRoute> review) {
        return List.of(new BoundModelSlot(
                "review", ModelKind.CHAT, review.map(methods::freezeIfAvailable).orElse(null)));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean noModelReady(long workspaceId) {
        return !routing.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean choiceExcludesReadyModel(long workspaceId, List<@Nullable Long> developerIds) {
        return !developerIds.isEmpty()
                && ReviewModelScope.of(null, developerIds).choiceExcludesEveryReadyModel(routing, workspaceId);
    }
}
