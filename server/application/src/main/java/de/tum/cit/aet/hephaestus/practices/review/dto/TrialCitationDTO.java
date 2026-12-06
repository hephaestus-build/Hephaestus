package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Where a trial's candidate cites the work, and the quoted text: text from the reviewed work. A citation of team work
 * also names the element that admission resolved it to.
 *
 * @param elementId the element of the pinned submitted version, for a citation of team work
 * @param elementLabel the element's label in that version: text from the reviewed work
 */
public record TrialCitationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startLine,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endLine,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String quote,
        @Nullable String elementId,
        @Nullable String elementLabel) {}
