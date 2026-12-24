package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Publishes the method's one review slot; credentials and prices stay in runtime admission. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewModelBindingsAdapter implements ReviewModelBindings {
    private final RunModelRoutes routing;
    private final ReviewMethodVerifier methods;

    @Override
    @Transactional(readOnly = true)
    public List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds) {
        if (developerIds.isEmpty()) return List.of(new BoundModelSlot("review", ModelKind.CHAT, null));
        var review = routing.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, developerIds);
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
                && routing.choiceExcludesEveryReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW, developerIds);
    }
}
