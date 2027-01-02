package de.tum.cit.aet.hephaestus.reviews.runs.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

/** A practice that a member can choose for a review of a board. */
public record HostPracticeChoiceDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) long practiceId,
        @NonNull String name) {}
