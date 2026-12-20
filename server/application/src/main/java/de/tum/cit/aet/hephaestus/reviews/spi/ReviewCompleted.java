package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

public record ReviewCompleted(UUID reviewId, long workspaceId) {}
