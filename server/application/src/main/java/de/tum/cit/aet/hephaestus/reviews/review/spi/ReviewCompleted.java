package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.util.UUID;

public record ReviewCompleted(UUID reviewId, long workspaceId) {}
