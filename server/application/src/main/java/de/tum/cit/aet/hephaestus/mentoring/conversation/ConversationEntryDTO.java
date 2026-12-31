package de.tum.cit.aet.hephaestus.mentoring.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One message of a Hephaestus conversation as the app shows it. Tool results, summaries and other internal entries are
 * never sent.
 */
@Schema(description = "One message of a Hephaestus conversation")
public record ConversationEntryDTO(
        @NonNull UUID id,
        @NonNull UUID conversationId,

        @Schema(description = "Set when the message is in a thread: the top-level message the thread replies to")
        @Nullable
        UUID parentEntryId,

        @Schema(description = "Order within its conversation", requiredMode = RequiredMode.REQUIRED)
        long seq,

        @NonNull Kind kind,

        @Schema(description = "Where the message was written") @NonNull
        Surface surface,

        @Schema(description = "The developer's words or Hephaestus's answer; empty when the message was deleted")
        @NonNull
        String text,

        @Schema(description = "What this question is about; only on the developer's messages") @Nullable
        ConversationShownSubjectDTO about,

        @Schema(description = "The submission that wrote the message; the app matches its own optimistic message by it")
        @Nullable
        String requestId,

        @Schema(description = "The turn the message asked or answered") @Nullable
        UUID turnId,

        @Schema(description = "The status of the turn this question asked; only on the developer's messages")
        ConversationTurnDTO.@Nullable Status turnStatus,

        @Schema(
                description =
                        "Why the turn this question asked failed, in words for the developer; only when it" + " FAILED")
        @Nullable
        String turnError,

        @NonNull Instant createdAt,

        @Schema(description = "Set when the developer edited the message in Slack") @Nullable
        Instant editedAt,

        @Schema(
                description =
                        "Only on a question asked in Slack: whether Hephaestus's reply reached Slack. FAILED means"
                                + " Slack does not show the whole reply: it is not there, or a stream showed only part of it"
                                + " before Slack or Silent Mode refused the rest; the full reply is in the app. UNCERTAIN means"
                                + " Slack cannot tell.")
        @Nullable
        SlackDelivery slackDelivery,

        @Schema(description = "The message was deleted; its text is gone", requiredMode = RequiredMode.REQUIRED)
        boolean deleted,

        @Schema(description = "The developer's vote; only on Hephaestus's messages") @Nullable
        Vote vote,

        @Schema(description = "The results, problems and prepared feedback Hephaestus showed in this message, in order")
        @NonNull
        List<ConversationLinkDTO> links,

        @Schema(description = "The thread on this message; only on top-level messages that have one") @Nullable
        ConversationThreadSummaryDTO thread,

        @Schema(
                description = "What Hephaestus opened for this answer and what it could not open; only on the last"
                        + " message of an answer. Its links are what it cited.")
        @Nullable
        ConversationAnswerUseDTO used,

        @Schema(
                description =
                        "Mentor session position of the last change to this message, its turn or its thread. Zero before the first event or outside the session.",
                requiredMode = RequiredMode.REQUIRED)
        long position) {

    /** Who wrote a message the app shows. */
    public enum Kind {
        USER,
        ANSWER,
    }

    /** Where a message was written. */
    public enum Surface {
        APP,
        SLACK,
        /** Written by the server, not by the developer or by Hephaestus on their behalf. */
        SYSTEM;

        /** The session says only that a connected tool carried it. One tool has a direct message to the Mentor. */
        public static Surface ofSession(String surface) {
            return "TOOL".equals(surface) ? SLACK : valueOf(surface);
        }
    }

    public enum SlackDelivery {
        PENDING,
        DELIVERED,
        /** The post may have reached Slack; a read of the Slack history decides. */
        UNCERTAIN,
        /** Slack refused the post, there was nothing to post, or complete history proved it absent. */
        FAILED,
    }

    public enum Vote {
        HELPFUL,
        NOT_HELPFUL,
    }
}
