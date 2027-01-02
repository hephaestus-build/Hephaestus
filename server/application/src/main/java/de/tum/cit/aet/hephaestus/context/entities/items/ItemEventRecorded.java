package de.tum.cit.aet.hephaestus.context.entities.items;

import java.util.UUID;

public record ItemEventRecorded(long workspaceId, UUID eventId, long itemId) {}
