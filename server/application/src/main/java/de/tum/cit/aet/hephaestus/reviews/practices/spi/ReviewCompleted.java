package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

public record ReviewCompleted(UUID reviewId, long workspaceId) {}
