package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * A current member's request for the team's review of a version that the team submitted (ADR 0165). It names the setup
 * that the member saw and the version. It needs no request key: the server keeps one review for each version, setup and
 * set of practice versions, so a repeat, or another member's request, returns the same review.
 */
public record TeamReviewRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull
        UUID setupId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull
        UUID versionId) {}
