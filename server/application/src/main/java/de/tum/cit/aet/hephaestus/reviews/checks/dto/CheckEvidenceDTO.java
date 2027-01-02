package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.OpenQuestionDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.SearchWarrant;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CheckEvidenceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<EvidenceCitationDTO> citations,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        SearchWarrant search,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        InapplicabilityWarrant inapplicability,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OpenQuestionDTO> openQuestions) {
    public CheckEvidenceDTO {
        citations = citations == null ? List.of() : List.copyOf(citations);
        openQuestions = openQuestions == null ? List.of() : List.copyOf(openQuestions);
    }
}
