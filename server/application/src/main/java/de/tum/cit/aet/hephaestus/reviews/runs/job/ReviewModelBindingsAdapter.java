package de.tum.cit.aet.hephaestus.reviews.runs.job;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes the one model that a review freezes, that of {@link PracticeModelPurpose#REVIEW_AGENT}. Credentials and
 * prices stay in runtime admission.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewModelBindingsAdapter implements ReviewModelBindings {
    private final RunModelRoutes routing;
    private final ReviewMethodVerifier methods;
    private final MemberAiPreferences preferences;

    @Override
    @Transactional(readOnly = true)
    public List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds) {
        if (developerIds.isEmpty()) return List.of(slot(null));
        return slots(ReviewModelScope.of(null, developerIds).route(routing, workspaceId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<BoundModelSlot> modelsForRequester(
            long workspaceId, long requesterId, List<@Nullable Long> developerIds) {
        return slots(ReviewModelScope.of(requesterId, developerIds).route(routing, workspaceId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RequesterAiRefusal> requesterRefusal(long workspaceId, long requesterId) {
        var choice = preferences.forDeveloper(requesterId).choice();
        if (choice == null) return Optional.of(RequesterAiRefusal.NO_CHOICE);
        if (choice == AiChoice.NO_AI) return Optional.of(RequesterAiRefusal.NO_AI);
        return ReviewModelScope.ofRequester(requesterId).choiceExcludesEveryReadyModel(routing, workspaceId)
                ? Optional.of(RequesterAiRefusal.NO_ALLOWED_MODEL)
                : Optional.empty();
    }

    private List<BoundModelSlot> slots(Optional<ModelRoute> review) {
        return List.of(slot(review.map(methods::freezeIfAvailable).orElse(null)));
    }

    private static BoundModelSlot slot(@Nullable FrozenModel model) {
        var purpose = PracticeModelPurpose.REVIEW_AGENT;
        return new BoundModelSlot(purpose.slot(), purpose.kind(), model);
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
