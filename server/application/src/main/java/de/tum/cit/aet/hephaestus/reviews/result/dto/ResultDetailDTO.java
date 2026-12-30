package de.tum.cit.aet.hephaestus.reviews.result.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.With;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ResultDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ResultOutcome outcome,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Severity severity,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant recordedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Currentness currentness,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Why an unverifiable observation cannot be checked against the work; null unless"
                        + " currentness is UNVERIFIABLE.")
        @Nullable
        UnverifiableReason unverifiableReason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the observation's capture read the work: the work as of that time. A later check"
                        + " that found the work unchanged is not recorded. Null when the capture record is missing.")
        @Nullable
        Instant capturedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant markedIncorrectAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The workspace admin's reason for the active incorrect mark."
                        + " Null when there is no active incorrect mark.")
        @Nullable
        String markedIncorrectReason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant acceptedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        String practiceVersionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer practiceVersionNumber,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String itemVersion,

        @Nullable String reviewedHead,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResultFollowUpDTO> followUps,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String explanation,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable @With
        ResultEvidenceDTO evidence,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "What Hephaestus did not read of the work and of the other sources that the observation names, as text to"
                                + " show. Null when it knows of nothing that it left out, or when the words are hidden.")
        @Nullable
        String notRead,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @With
        List<ProblemDTO> problems,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable @With
        ResultExampleDTO example,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        WorkflowFacts facts,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant endedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ResultEndReason endReason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnFeedbackRefDTO> feedback) {
    public ResultDetailDTO {
        followUps = List.copyOf(followUps);
        problems = List.copyOf(problems);
        feedback = List.copyOf(feedback);
    }
}
