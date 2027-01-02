package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import org.jspecify.annotations.Nullable;

/** The columns that say which version a review reads. They never change, so they are read before any lock. */
public record ReviewVersionFacts(long itemId, @Nullable String itemVersion, ReviewVersionKind versionKind) {}
