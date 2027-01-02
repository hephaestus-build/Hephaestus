package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDecisionReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackDecisionDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID feedbackId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackDecisionAction action,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        AccountRefDTO actor,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackDecisionReason reasonCode,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String note,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String contentDigest,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant decidedAt) {}
