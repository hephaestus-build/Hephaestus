package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import de.tum.cit.aet.hephaestus.reviews.workflows.contract.AnswerForm;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What one review answered about its work, by question, and what it concluded. */
@Schema(description = "The questions of a review with their answers, and the findings of the review")
public record ReviewAnswersDTO(
        @NonNull List<@NonNull AskedCriterionDTO> criteria,
        @NonNull List<@NonNull WorkFindingDTO> findings) {
    public ReviewAnswersDTO {
        criteria = List.copyOf(criteria);
        findings = List.copyOf(findings);
    }

    @Schema(name = "AnswerStatus")
    public enum AnswerStatus {
        ANSWERED,
        NOT_APPLICABLE,
        INCONCLUSIVE
    }

    @Schema(name = "InconclusiveReason")
    public enum InconclusiveReason {
        NOT_ENOUGH_EVIDENCE,
        EVALUATORS_DISAGREE,
        BELOW_THRESHOLD,
        REFUSED
    }

    @Schema(name = "AnswerEnd")
    public enum AnswerEnd {
        REPLACED,
        CORRECTED,
        SUBJECT_CHANGED,
        NO_LONGER_ASKED
    }

    @Schema(name = "FindingKind")
    public enum FindingKind {
        POSITIVE,
        NEGATIVE
    }

    @Schema(name = "FindingSeverity")
    public enum FindingSeverity {
        CRITICAL,
        MAJOR,
        MINOR
    }

    @Schema(name = "FindingState")
    public enum FindingState {
        ACTIVE,
        RESOLVED,
        WITHDRAWN
    }

    @Schema(name = "EvidenceForm")
    public enum EvidenceForm {
        LOCATION,
        SEARCH
    }

    @Schema(name = "EvidenceSide")
    public enum EvidenceSide {
        OLD,
        NEW
    }

    @Schema(name = "Interpretation")
    public enum Interpretation {
        MET,
        PARTLY_MET,
        NOT_MET
    }

    /** One question of the workflow version that the review used, with its words at that time. */
    public record AskedCriterionDTO(
            @NonNull String key,
            @NonNull String question,

            @Schema(description = "What the workspace wants to see. Without it the question only informs.") @Nullable
            String expectation,

            @Nullable String appliesWhen,

            @Schema(description = "The type of the parts that it asks about. Without it: the whole work.") @Nullable
            String subjectType,

            @Nullable String responsibleRole,
            @NonNull AnswerForm form,
            @Nullable String unit,
            @NonNull List<@NonNull AnswerOptionDTO> options,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether the review could list every subject")
            boolean complete,

            @NonNull List<@NonNull RecordedCheckDTO> checks,
            @NonNull List<@NonNull NotCheckedDTO> notChecked) {
        public AskedCriterionDTO {
            options = List.copyOf(options);
            checks = List.copyOf(checks);
            notChecked = List.copyOf(notChecked);
        }
    }

    public record AnswerOptionDTO(
            @NonNull String key,
            @NonNull String label,
            @NonNull String description,

            @Schema(description = "How the answer stands to the expectation") @Nullable
            Interpretation interpretation) {}

    /** How many subjects have no answer, by reason. A reason that would tell something about a person is NOT_REVIEWED. */
    public record NotCheckedDTO(
            @NonNull NotCheckedReason reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) int count) {}

    @Schema(name = "NotCheckedReason")
    public enum NotCheckedReason {
        NOT_SELECTED,
        TOO_LARGE,
        UNREADABLE,
        NO_ACCESS,
        LIMIT,
        FAILED,
        CORRECTION_STANDS,
        NOT_REVIEWED
    }

    /** One answer about one piece of work. Exactly one of option and value is set when it is answered. */
    public record RecordedCheckDTO(
            @NonNull UUID id,
            @Nullable String partType,
            @Nullable String partKey,

            @Schema(
                    description =
                            "The words that the answer is measured against. Absent when the reader cannot open their source")
            @Nullable
            String requirement,

            @NonNull AnswerStatus status,
            @Nullable InconclusiveReason inconclusiveReason,
            @Nullable String optionKey,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String explanation,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether a person gave this answer")
            boolean fromPerson,

            @NonNull Instant recordedAt,
            @Nullable Instant endedAt,
            @Nullable AnswerEnd endReason,

            @Schema(description = "The answer that this one took the place of") @Nullable
            EarlierAnswerDTO before,

            @NonNull List<@NonNull ConcernedPersonDTO> people,
            @NonNull List<@NonNull WorkEvidenceDTO> evidence,
            @NonNull List<@NonNull DisputeDTO> disputes) {
        public RecordedCheckDTO {
            people = List.copyOf(people);
            evidence = List.copyOf(evidence);
            disputes = List.copyOf(disputes);
        }
    }

    public record EarlierAnswerDTO(
            @NonNull AnswerStatus status,
            @Nullable String optionKey,

            @Schema(description = "The name that the option had then. This review can name it another way") @Nullable
            String label,

            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable AnswerEnd endReason) {}

    /** @param id names the person in a correction. It is absent for work that was made in Hephaestus */
    public record ConcernedPersonDTO(
            @Nullable Long id,
            @Nullable String name,
            @Nullable String login,
            @Nullable String avatarUrl,
            @Nullable String url) {}

    public record NamedPracticeDTO(
            @NonNull String slug, @NonNull String name) {}

    /**
     * A conclusion about the work, as this review said it. It can explain answers of this review, and it can stand
     * alone.
     */
    public record WorkFindingDTO(
            @NonNull UUID id,
            @NonNull UUID versionId,

            @Schema(description = "What it says now, when a later review or a later decision changed it") @Nullable
            NewerFindingDTO now,

            @NonNull FindingKind kind,
            @NonNull FindingState state,
            @NonNull String statement,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the statement leaves out a quote from work that the reader cannot open")
            boolean quoteHidden,

            @Nullable FindingSeverity severity,
            @Nullable String explanation,
            @NonNull List<@NonNull NamedPracticeDTO> basis,
            @NonNull List<@NonNull NamedPracticeDTO> learning,
            @Nullable String partType,
            @Nullable String partKey,

            @Schema(
                    description =
                            "The checks that it explains, and for a withdrawn finding also their corrected answers")
            @NonNull
            List<@NonNull UUID> explains,

            @NonNull List<@NonNull WorkEvidenceDTO> evidence,
            @NonNull List<@NonNull DisputeDTO> disputes) {
        public WorkFindingDTO {
            basis = List.copyOf(basis);
            learning = List.copyOf(learning);
            explains = List.copyOf(explains);
            evidence = List.copyOf(evidence);
            disputes = List.copyOf(disputes);
        }
    }

    public record NewerFindingDTO(
            @NonNull UUID versionId,
            @NonNull FindingState state,
            @NonNull String statement,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the statement leaves out a quote from work that the reader cannot open")
            boolean quoteHidden) {}

    /** A place without words was named without a quote, is in work that the reader cannot open now, or lost its words. */
    public record WorkEvidenceDTO(
            @NonNull EvidenceForm kind,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the source is the reviewed work, and not work that it links to")
            boolean ofReviewedWork,

            @Schema(description = "The revision that identifies the source in its tool") @Nullable
            String version,

            @Schema(description = "The side of a change that the lines count on") @Nullable
            EvidenceSide side,

            @Nullable String partType,
            @Nullable String partKey,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable String quote,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the place had a quote that was erased. False without access to the source")
            boolean quoteErased,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether the reader can open the source now")
            boolean open,

            @Nullable String url,
            @Nullable String searchedFor,
            @Nullable Integer searchedCount) {}

    @Schema(name = "DisputeAbout")
    public enum DisputeAbout {
        ANSWER,
        CRITERION,
        COVERAGE,
        PERSON,
        CLAIM,
        EVIDENCE
    }

    @Schema(name = "DisputeDecision")
    public enum DisputeDecision {
        CORRECTED,
        STANDS,
        CRITERION_UNCLEAR,
        WITHDRAWN
    }

    public record DisputeDTO(
            @NonNull UUID id,
            @NonNull DisputeAbout about,

            @Schema(description = "Null if the writer gave none, and after an erasure") @Nullable
            String reason,

            @Schema(description = "The name of the writer. Null after an erasure") @Nullable
            String author,

            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Whether the reader wrote it")
            boolean own,

            @NonNull Instant createdAt,
            @Nullable DisputeDecision decision,
            @Nullable String decisionReason,
            @Nullable Instant decidedAt) {}
}
