package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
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
                description = "The developer whom the feedback is for. Null for a developer who is no longer a member")
        @Nullable
        ReviewPersonDTO person,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant deliveredAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean withdrawn,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The text on the work now. Null for withdrawn feedback, and while textHidden is true")
        @Nullable
        String body,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The comment is still on the work, but this reader cannot get its text")
        boolean textHidden,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "The address of the comment. Null for withdrawn feedback, and where the provider gives none")
        @Nullable
        String externalUrl,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The ID of the comment at its provider")
        String externalRef,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The developer's answer, rating and note. Null without one, and for a response given"
                        + " before its page said that admins can read it")
        @Nullable
        FeedbackResponseDTO response,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackFindingDTO finding) {}
