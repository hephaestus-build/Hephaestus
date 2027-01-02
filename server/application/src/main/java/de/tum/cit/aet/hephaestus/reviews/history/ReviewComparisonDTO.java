package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Changes on one item since each Workflow last examined it. */
public record ReviewComparisonDTO(@NonNull List<@NonNull WorkflowComparisonDTO> workflows) {
    public ReviewComparisonDTO {
        workflows = List.copyOf(workflows);
    }

    /** Without a previous Review there is no comparison. Both lists are empty. */
    public record WorkflowComparisonDTO(
            @NonNull String key,
            @Nullable PreviousReviewDTO previous,
            @NonNull List<@NonNull QuestionComparisonDTO> questions,
            @NonNull List<@NonNull FindingChangeDTO> findings) {
        public WorkflowComparisonDTO {
            questions = List.copyOf(questions);
            findings = List.copyOf(findings);
        }
    }

    public record PreviousReviewDTO(
            @NonNull UUID reviewId, @NonNull Instant completedAt) {}

    public record QuestionComparisonDTO(
            @NonNull String key,
            @NonNull String question,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean askedBefore,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean askedNow,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean questionChanged,
            @Schema(requiredMode = RequiredMode.REQUIRED) int unchanged,
            @Schema(requiredMode = RequiredMode.REQUIRED) int newAnswers,
            @Schema(requiredMode = RequiredMode.REQUIRED) int changedAnswers,
            @Schema(requiredMode = RequiredMode.REQUIRED) int notChecked,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "How many changes did not fit in the list")
            int omitted,

            @NonNull List<@NonNull AnswerChangeDTO> changes) {
        public QuestionComparisonDTO {
            changes = List.copyOf(changes);
        }
    }

    @Schema(name = "AnswerChangeKind")
    public enum AnswerChange {
        NEW,
        ANSWER_CHANGED,
        NOT_CHECKED
    }

    public record AnswerChangeDTO(
            @NonNull AnswerChange change,
            @Nullable UUID checkId,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String requirement,
            @Nullable ComparedAnswerDTO before,
            @Nullable ComparedAnswerDTO after,
            @Nullable AnswerEnd endReason) {}

    /** Each side uses the option text and interpretation from its own criterion version. */
    public record ComparedAnswerDTO(
            @NonNull AnswerStatus status,
            @Nullable String optionKey,
            @Nullable String label,
            @Nullable Interpretation interpretation,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total) {}

    @Schema(name = "FindingChangeKind")
    public enum FindingChange {
        NEW,
        STILL_THERE,
        RESOLVED,
        WITHDRAWN,
        NOT_CHECKED
    }

    public record FindingChangeDTO(
            @NonNull UUID id,
            @NonNull FindingKind kind,
            @Nullable FindingSeverity severity,
            @NonNull String statement,
            @Nullable String partType,
            @Nullable String partKey,
            @NonNull FindingChange change) {}
}
