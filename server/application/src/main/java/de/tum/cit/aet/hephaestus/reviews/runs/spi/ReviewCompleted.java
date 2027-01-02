package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.util.UUID;

public record ReviewCompleted(UUID reviewId, long workspaceId) {}
