package de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "One figure: the reader's own value, then the middle half of the developers counted")
public record WorkspaceTileDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The reader's own value")
        int yours,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The middle half of the other developers counted. Null without another developer, and"
                        + " for a figure without a range")
        @Nullable
        WorkspaceRangeDTO middle) {}
