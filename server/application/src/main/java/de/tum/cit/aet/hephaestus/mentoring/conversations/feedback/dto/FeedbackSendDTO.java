package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSend;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackSendDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID feedbackId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackSendAction action,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackSendState state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant nextAttemptAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String lastError,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean awaitingWriteProof) {

    public static FeedbackSendDTO from(FeedbackSend send, boolean awaitingWriteProof) {
        return new FeedbackSendDTO(
                send.getFeedbackId(),
                send.getAction(),
                send.getState(),
                send.getAttempts(),
                send.getNextAttemptAt(),
                send.getLastError(),
                send.getCreatedAt(),
                send.getUpdatedAt(),
                awaitingWriteProof);
    }

    /** This send as one that did not exist before {@code start}. */
    public FeedbackSendDTO notBefore(Instant start) {
        return new FeedbackSendDTO(
                feedbackId,
                action,
                state,
                attemptCount,
                nextAttemptAt.isBefore(start) ? start : nextAttemptAt,
                lastError,
                createdAt.isBefore(start) ? start : createdAt,
                updatedAt.isBefore(start) ? start : updatedAt,
                awaitingWriteProof);
    }
}
