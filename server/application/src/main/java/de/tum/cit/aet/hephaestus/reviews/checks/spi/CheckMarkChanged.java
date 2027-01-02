package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.time.Instant;
import java.util.UUID;

public record CheckMarkChanged(
        UUID markId, long workspaceId, UUID checkId, CheckMarkKind kind, boolean removed, Instant occurredAt) {}
