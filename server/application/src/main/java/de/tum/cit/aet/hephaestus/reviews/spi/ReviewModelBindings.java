package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface ReviewModelBindings {
    List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds);

    /**
     * Whether the workspace has no ready review model, whoever it may serve. Admission asks this before it asks
     * for anybody's choice, so an outage gives the same answer for each choice (ADR 0125 decision 1).
     */
    boolean noModelReady(long workspaceId);

    /**
     * Whether the AI choice of one of {@code developerIds} keeps each ready review model from the review, or, in a team
     * workspace with none ready, allows none of the assigned ones. An empty slot of {@link #models} that this does not explain has no ready model behind it.
     */
    boolean choiceExcludesReadyModel(long workspaceId, List<@Nullable Long> developerIds);

    /** The slots of a private review: the AI choice of the member who asks for it decides the model. */
    List<BoundModelSlot> modelsForRequester(long workspaceId, long requesterId);

    /**
     * Why the requester's AI choice starts no private review. Empty when it permits a model, also while none is ready:
     * {@link #noModelReady} names that outage.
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
