package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.UUID;

public record ResultMarkChanged(
        UUID markId, long workspaceId, UUID resultId, ResultMarkKind kind, boolean removed, Instant occurredAt) {}
