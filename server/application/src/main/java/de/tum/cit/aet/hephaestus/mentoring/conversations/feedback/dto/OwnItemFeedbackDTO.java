package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** Feedback that reached the reader about one item, with the review that it is about. */
public record OwnItemFeedbackDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OwnFeedbackRefDTO feedback) {}
