package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackDestinationCountDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackDestination destination,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The tool of the work, for example GITHUB. Null for work that no tool holds, and for"
                        + " feedback that is not on the work")
        @Nullable
        String tool,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int count) {}
