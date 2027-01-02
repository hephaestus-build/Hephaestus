package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.MarkedCommentState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision.dto.FeedbackDecisionDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewFeedbackDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ItemRefDTO item,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The developer whom the feedback is for. Null for feedback in a conversation, and for a"
                        + " developer who is no longer a member")
        @Nullable
        ReviewPersonDTO person,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackDestination destination,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackState state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackStopReason stopReason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackLocation location,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID replacesId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant deliveredAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String bodyPreview,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean bodyTruncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean textHidden,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int checkCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopyCountsDTO copyCounts,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean withdrawn,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Where the comments stand that rest on a result marked as incorrect. Null without one, and"
                                + " for withdrawn feedback")
        @Nullable
        MarkedCommentState markedComment,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String body,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The developer's answer, rating and note. Null without one, for feedback in a"
                        + " conversation, and for a response given before its page said that admins can read it")
        @Nullable
        FeedbackResponseDTO response,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackBasisDTO> basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackCopyDTO> copies,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackSendDTO> sends,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackDecisionDTO> decisions,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackCheckDTO> checks) {
    public ReviewFeedbackDetailDTO {
        basis = List.copyOf(basis);
        copies = List.copyOf(copies);
        sends = List.copyOf(sends);
        decisions = List.copyOf(decisions);
        checks = List.copyOf(checks);
    }
}
