package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCoverage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "admission", propagate = false)
public record AdmittedResultDTO(
        String practiceSlug,
        String itemId,
        UUID resultId,
        ResultOutcome outcome,
        @Nullable String summary,
        @Nullable String explanation,
        JsonNode evidence,
        @Nullable JsonNode example,
        ResultCoverage coverage,
        List<AdmittedProblemDTO> problems,
        boolean summaryOnly,
        boolean publicEligible) {
    public AdmittedResultDTO {
        problems = List.copyOf(problems);
    }
}
