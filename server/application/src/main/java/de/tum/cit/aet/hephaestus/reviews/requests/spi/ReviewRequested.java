package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import java.util.UUID;

public record ReviewRequested(UUID reviewId, long workspaceId) {}
