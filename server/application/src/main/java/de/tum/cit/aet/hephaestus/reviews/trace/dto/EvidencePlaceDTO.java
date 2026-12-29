package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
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
        Integer endLine,

        @Schema(description = "The retained call that supplied this quote from the same copy of the work.") @Nullable
        UUID callId) {}
