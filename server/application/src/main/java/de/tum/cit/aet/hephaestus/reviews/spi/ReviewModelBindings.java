package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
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
}
