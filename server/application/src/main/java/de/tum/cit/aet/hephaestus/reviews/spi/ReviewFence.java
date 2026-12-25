package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;

/** What a caller learns about a review that it locked for an attempt: its kind and when it was requested. */
public record ReviewFence(ReviewKind kind, Instant createdAt) {}
