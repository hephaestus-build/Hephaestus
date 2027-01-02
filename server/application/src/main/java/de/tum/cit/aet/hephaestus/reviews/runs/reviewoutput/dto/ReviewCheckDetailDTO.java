package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckExampleDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.CheckMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCheckDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CheckOutcome outcome,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Severity severity,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant recordedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Currentness currentness,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Why an unverifiable check cannot be checked against the work; null unless"
                        + " currentness is UNVERIFIABLE.")
        @Nullable
        UnverifiableReason unverifiableReason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the check's capture read the work: the work as of that time. A later check"
                        + " that found the work unchanged is not recorded. Null when the capture record is missing.")
        @Nullable
        Instant capturedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant markedIncorrectAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant acceptedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        String practiceVersionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer practiceVersionNumber,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String explanation,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CheckEvidenceDTO evidence,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "What Hephaestus did not read of the work and of the other sources that the check names, as text to"
                                + " show. Null when it knows of nothing that it left out, or when the words are hidden.")
        @Nullable
        String notRead,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProblemDTO> problems,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CheckExampleDTO example,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        WorkflowFacts facts,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean evidenceHidden,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckMarkDTO> marks,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewBoundFeedbackDTO> feedback) {
    public ReviewCheckDetailDTO {
        problems = List.copyOf(problems);
        marks = List.copyOf(marks);
        feedback = List.copyOf(feedback);
    }
}
