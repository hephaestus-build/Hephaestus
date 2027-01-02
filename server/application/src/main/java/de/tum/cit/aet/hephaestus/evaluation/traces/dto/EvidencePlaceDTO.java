package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** Where a piece of evidence is, without its words. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record EvidencePlaceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sourceKind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String path,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CitationSide side,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer startLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer endLine) {}
