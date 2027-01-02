package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param name the name that the practice had when the review concluded the finding */
public record FeedbackFindingPracticeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String slug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name) {}
