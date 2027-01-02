package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackFindingDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What the review concluded. Null while the reader cannot open the item")
        @Nullable
        String statement,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackFindingPracticeDTO> practices,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The answers of the review that the finding explains")
        List<FeedbackFindingCheckDTO> checks) {
    public FeedbackFindingDTO {
        practices = List.copyOf(practices);
        checks = List.copyOf(checks);
    }
}
