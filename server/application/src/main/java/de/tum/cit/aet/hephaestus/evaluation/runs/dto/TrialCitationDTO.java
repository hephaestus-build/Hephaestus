package de.tum.cit.aet.hephaestus.evaluation.runs.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Where a trial's candidate cites the work, and the quoted text: text from the reviewed work. A quote has no lines
 * when the file does not hold it on the side that the quote names, such as a removed line.
 */
public record TrialCitationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer startLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer endLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String quote) {
    public static TrialCitationDTO of(EvidenceCitation citation) {
        return new TrialCitationDTO(
                citation.sourceKind().value(),
                citation.path(),
                line(citation.startLine()),
                line(citation.endLine()),
                citation.shownQuote());
    }

    /** A citation stores 0 for a quote that has no line in the file. */
    private static @Nullable Integer line(int stored) {
        return stored > 0 ? stored : null;
    }
}
