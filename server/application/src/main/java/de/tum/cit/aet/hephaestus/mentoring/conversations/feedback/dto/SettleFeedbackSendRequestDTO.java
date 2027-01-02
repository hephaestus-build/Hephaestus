package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

/** What a person saw on the work. */
@Schema(name = "SettleFeedbackSendRequest")
public record SettleFeedbackSendRequestDTO(
        // A primitive would read a missing answer as no.
        @NonNull
        @NotNull
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the comment is on the work. If it is not, Hephaestus may write it again")
        Boolean posted) {}
