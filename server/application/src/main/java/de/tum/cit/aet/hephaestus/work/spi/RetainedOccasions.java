package de.tum.cit.aet.hephaestus.work.spi;

import java.util.UUID;

/** A source that checks current access and returns the state and roles it saved for the event. */
public interface RetainedOccasions extends ItemSource {
    ItemSnapshot pinOccasion(ItemRef item, ItemVersion requested, UUID eventId);
}
