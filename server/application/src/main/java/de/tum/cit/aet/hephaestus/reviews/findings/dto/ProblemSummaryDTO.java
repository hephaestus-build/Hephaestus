package de.tum.cit.aet.hephaestus.reviews.findings.dto;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "run-records", propagate = false)
public record ProblemSummaryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Severity severity,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,

        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        LabelDTO severityLabel) {

    public ProblemSummaryDTO(UUID id, Severity severity, String summary) {
        this(id, severity, summary, PracticeLabels.severity(severity));
    }
}
