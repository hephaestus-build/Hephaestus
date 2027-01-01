package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A source that checks current access and returns the state and roles it saved for the event. */
public interface RetainedOccasions extends WorkPins {
    /** Only an unchanged fence lets the provider complete a version after the observation. */
    Optional<String> pendingFence(ItemRef item);

    /** Evidence captured under the item lock, including the unversioned record for a pending fence. */
    @Nullable
    String retain(ItemRef item, @Nullable ItemVersion version, FoundBy foundBy);

    ItemSnapshot pinOccasion(ItemRef item, ItemVersion requested, UUID eventId);
}
