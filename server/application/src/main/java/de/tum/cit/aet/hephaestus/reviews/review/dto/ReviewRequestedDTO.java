package de.tum.cit.aet.hephaestus.reviews.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** The review that this request started, or the one that already answered it. */
public record ReviewRequestedDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId) {}
