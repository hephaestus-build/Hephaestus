package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.util.UUID;

public record ReviewRequested(UUID reviewId, long workspaceId) {}
