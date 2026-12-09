package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

public record FeedbackFlagReaderDTO(
        @NonNull @Schema(pattern = "^[1-9][0-9]*$") String id,
        @NonNull String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean self) {}
