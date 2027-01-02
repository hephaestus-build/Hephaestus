package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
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

    /**
     * The slots of a review that reads the requester's own words, a board or a question. Their AI choice decides the
     * model, which must also serve the work of {@code developerIds}.
     */
    List<BoundModelSlot> modelsForRequester(long workspaceId, long requesterId, List<@Nullable Long> developerIds);

    /**
     * Why the requester's AI choice starts no review that reads their own words. Empty when it allows a ready model. Also empty when it
     * allows AI and the workspace has no ready review model at all: {@link #noModelReady} names that outage.
     */
    Optional<RequesterAiRefusal> requesterRefusal(long workspaceId, long requesterId);

    enum RequesterAiRefusal {
        /** The person has not chosen yet. */
        NO_CHOICE,
        /** The person chose No AI. */
        NO_AI,
        /** The person chose In-house or Cloud, and every ready review model of the workspace is outside that choice. */
        NO_ALLOWED_MODEL
    }
}
