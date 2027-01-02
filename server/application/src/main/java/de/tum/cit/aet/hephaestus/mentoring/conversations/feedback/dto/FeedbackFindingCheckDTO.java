package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackFindingCheckDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String question,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Null when the question did not apply or the review could not answer it")
        @Nullable
        String answer) {}
