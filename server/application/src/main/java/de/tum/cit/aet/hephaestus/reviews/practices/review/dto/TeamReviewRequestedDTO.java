package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** The team's review of the version: the one this request started, or the one the version already had. */
public record TeamReviewRequestedDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId) {}
