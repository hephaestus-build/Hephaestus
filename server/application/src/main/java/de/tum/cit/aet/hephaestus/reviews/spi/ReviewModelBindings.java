package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface ReviewModelBindings {
    List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds);

    /**
     * Whether the workspace has a ready review model that the AI choice of one of {@code developerIds} keeps from the
     * review. An empty slot of {@link #models} that this does not explain has no ready model behind it.
     */
    boolean choiceExcludesReadyModel(long workspaceId, List<@Nullable Long> developerIds);

    /** The slots of a private review: the AI choice of the member who asks for it decides the model. */
    List<BoundModelSlot> modelsForRequester(long workspaceId, long requesterId);

    /**
     * Why the requester's AI choice starts no private review; empty when it permits a ready model, and when no choice
     * would change that no model is ready.
     */
    Optional<RequesterAiRefusal> requesterRefusal(long workspaceId, long requesterId);

    enum RequesterAiRefusal {
        /** The person has not chosen yet. */
        NO_CHOICE,
        /** The person chose No AI. */
        NO_AI,
        /** The person allows only AI that the organization runs, and the workspace has none ready for reviews. */
        ONLY_IN_HOUSE
    }
}
