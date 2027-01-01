package de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CreateReviewBatchRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String itemKind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to) {}
