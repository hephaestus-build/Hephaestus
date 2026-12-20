package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

public record ReviewAssignmentId(UUID reviewId, long practiceId, long itemId) {}
