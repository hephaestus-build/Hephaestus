package de.tum.cit.aet.hephaestus.reviews.project.dto;

import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The member's private review of the version: the one this request started, or the one the version already had. */
public record HostPrivateReviewStartedDTO(@NonNull UUID reviewId) {}
