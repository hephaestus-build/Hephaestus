package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A worker can acknowledge only the wake it read, even when two observations use the same clock tick. */
public record ReviewWakeEvent(
        long workspaceId, long itemId, @Nullable UUID eventId, UUID wakeId) {}
