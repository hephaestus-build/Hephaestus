package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.InconclusiveReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What the reviews answered over several pieces of work, by their question. */
public record ReviewQuestionsDTO(
        @Schema(
                description =
                        "Each learning entry that a question or a finding names, and each outcome that it counts for")
        @NonNull
        List<@NonNull ReviewedEntryDTO> entries,

        @NonNull List<@NonNull ReviewQuestionDTO> questions,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "How many open findings name no learning entry")
        int otherFindings) {
    public ReviewQuestionsDTO {
        entries = List.copyOf(entries);
        questions = List.copyOf(questions);
    }

    public record ReviewedEntryDTO(
            @NonNull String key,
            @NonNull LearningType type,
            @NonNull String name,
            @Nullable String icon,
            @Nullable String color,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "How many open findings name it. An outcome also has those that count for it")
            int findings) {}

    /** Only answers to the same question compare, so a status belongs to one question. */
    public record ReviewQuestionDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Stays the same when its words change")
            long id,

            @NonNull String question,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether a workflow in use asks it now")
            boolean asked,

            @Schema(description = "The keys of the practices that it rests on") @NonNull
            List<@NonNull String> basedOn,

            @Schema(description = "The keys of the learning entries that it also says something about") @NonNull
            List<@NonNull String> relevantTo,

            @Schema(description = "The keys of the outcomes that an answer counts for") @NonNull
            List<@NonNull String> outcomes,

            @NonNull QuestionCountsDTO work,

            @Schema(description = "Only for the work of the reader")
            CheckSummaries.@Nullable Status status,

            @Schema(description = "Only for the work of the reader, when it is clear")
            CheckSummaries.@Nullable Change change) {
        public ReviewQuestionDTO {
            basedOn = List.copyOf(basedOn);
            relevantTo = List.copyOf(relevantTo);
            outcomes = List.copyOf(outcomes);
        }
    }

    /** Pieces of work. Each counts once for a question, whatever its size. */
    public record QuestionCountsDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int met,
            @Schema(requiredMode = RequiredMode.REQUIRED) int partlyMet,
            @Schema(requiredMode = RequiredMode.REQUIRED) int notMet,
            @Schema(requiredMode = RequiredMode.REQUIRED) int inconclusive,
            @Schema(requiredMode = RequiredMode.REQUIRED) int notApplicable,

            @Schema(description = "Work that a review left out as a whole. Absent for the work of the reader") @Nullable
            Integer notChecked) {}

    /** One answer to a question, in the words of its time. */
    public record QuestionCheckDTO(
            @NonNull UUID id,
            @NonNull UUID reviewId,
            @NonNull Instant reviewedAt,
            @NonNull ItemRefDTO work,
            @Nullable String partType,
            @Nullable String partKey,
            @NonNull String question,
            @NonNull AnswerStatus status,
            @Nullable InconclusiveReason inconclusiveReason,

            @Schema(description = "The name of the chosen option") @Nullable
            String answer,

            @Nullable Interpretation interpretation,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String unit,

            @Schema(description = "When the work happened that it is about") @NonNull
            Instant occurredAt,

            @Schema(description = "Why it does not count any more. Absent while it counts") @Nullable
            AnswerEnd endReason) {}

    /** A conclusion that stands now. */
    public record OpenFindingDTO(
            @NonNull UUID id,
            @NonNull UUID versionId,
            @NonNull UUID reviewId,
            @NonNull ItemRefDTO work,
            @NonNull FindingKind kind,
            @NonNull String statement,
            @Nullable FindingSeverity severity,

            @Schema(description = "The keys of the learning entries that it, or an answer that it explains, names")
            @NonNull
            List<@NonNull String> entries,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether it explains an answer. One that explains none is in no count of a question")
            boolean explainsCheck,

            @NonNull Instant recordedAt) {
        public OpenFindingDTO {
            entries = List.copyOf(entries);
        }
    }
}
