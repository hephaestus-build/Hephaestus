package de.tum.cit.aet.hephaestus.context.queries;

import java.util.UUID;

public record ItemEventRecorded(long workspaceId, UUID eventId, long itemId) {}
