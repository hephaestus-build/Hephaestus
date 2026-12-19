package de.tum.cit.aet.hephaestus.calibration.practices.review.dto;

import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** The lines that an answer to a practice question cites, by path. An answer keeps no quoted text. */
public record TrialAnswerCitationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,
        @Nullable CitationSide side,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int startLine,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int endLine) {}
