package de.tum.cit.aet.hephaestus.context.entities.items;

import java.util.UUID;

/** A due occasion still needs its source to store a version. */
public record ItemEventVersionRequested(long workspaceId, UUID eventId, long itemId) {}
