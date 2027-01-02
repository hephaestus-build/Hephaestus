package de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto;

import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchSkipReason;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

public record ReviewBatchSkipCountDTO(
        @NonNull ReviewBatchSkipReason reason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        int count) {}
