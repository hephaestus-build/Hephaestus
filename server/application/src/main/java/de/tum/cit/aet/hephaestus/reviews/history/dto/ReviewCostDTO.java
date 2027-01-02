package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What a whole review cost. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record ReviewCostDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String costUsd,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean priced,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether costUsd counts the upper bound of a call whose usage was not measured, so the"
                        + " review cost at most costUsd")
        boolean includesUpperBound) {}
