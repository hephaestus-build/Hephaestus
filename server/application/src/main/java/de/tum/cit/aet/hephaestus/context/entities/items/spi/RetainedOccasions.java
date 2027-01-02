package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A source that checks current access and returns the state and roles it saved for the event. */
public interface RetainedOccasions extends WorkPins {
    /** Only an unchanged fence lets the provider complete a version after the observation. */
    Optional<String> pendingFence(ItemRef item);

    /**
     * Evidence captured under the item lock, including the unversioned record for a pending fence.
     *
     * @param part the part that the event is about; the record then names only the people of that part in its role
     */
    @Nullable
    String retain(ItemRef item, @Nullable ItemVersion version, FoundBy foundBy, @Nullable Part part);

    ItemSnapshot pinOccasion(ItemRef item, ItemVersion requested, UUID eventId);
}
