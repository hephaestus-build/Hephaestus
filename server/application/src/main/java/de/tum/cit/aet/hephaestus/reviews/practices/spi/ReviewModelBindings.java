package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

public interface ReviewModelBindings {
    List<BoundModelSlot> models(long workspaceId, List<@Nullable Long> developerIds);

    /**
     * Whether the workspace has a ready review model that the AI choice of one of {@code developerIds} keeps from the
     * review. An empty slot of {@link #models} that this does not explain has no ready model behind it.
     */
    boolean choiceExcludesReadyModel(long workspaceId, List<@Nullable Long> developerIds);
}
