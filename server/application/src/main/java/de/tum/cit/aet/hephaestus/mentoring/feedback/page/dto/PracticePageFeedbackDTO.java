package de.tum.cit.aet.hephaestus.mentoring.feedback.page.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * A card whose words the page shows. {@code REPLACED} is replaced feedback that the page keeps for its answer: the
 * card shows its words and that answer, and offers no answer controls.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticePageFeedbackDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"FEEDBACK", "REPLACED"})
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String headline,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String body,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String nextStep,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String groupSlug,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String groupName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String whyItMatters,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String whatGoodLooksLike,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PracticePageEvidenceDTO> evidence,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant preparedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant readAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int cleanNeeded,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PracticePageCleanWorkDTO> cleanWork,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant closedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackClosedBy closedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackResponseDTO response,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean withdrawn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean unverifiedHistory,

        /* The copy on the work, or null when the card read knows no copy of this feedback for the reader. */
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackCopySummaryDTO copy)
        implements PracticePageCardDTO {
    public PracticePageFeedbackDTO {
        evidence = List.copyOf(evidence);
        cleanWork = List.copyOf(cleanWork);
    }

    /** The card with its headline, message and next step as {@code shown} gives them. */
    public PracticePageFeedbackDTO withWords(UnaryOperator<String> shown) {
        return new PracticePageFeedbackDTO(
                kind,
                id,
                shown.apply(headline),
                body == null ? null : shown.apply(body),
                nextStep == null ? null : shown.apply(nextStep),
                practiceSlug,
                practiceName,
                groupSlug,
                groupName,
                whyItMatters,
                whatGoodLooksLike,
                evidence,
                preparedAt,
                readAt,
                cleanNeeded,
                cleanWork,
                closedAt,
                closedBy,
                response,
                withdrawn,
                unverifiedHistory,
                copy);
    }
}
