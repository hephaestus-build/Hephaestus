package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.practices.weeklydigest.WeeklyDigestDTO;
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

        @Schema(description = "Where the message was written; SYSTEM for a weekly digest")
        ConversationEntry.@NonNull Surface surface,

        @Schema(
                description =
                        "The developer's words or Hephaestus's answer; for a weekly digest, the note that points Hephaestus to it; empty when the message was deleted")
        @NonNull
        String text,

        @Schema(description = "The submission that wrote the message; the app matches its own optimistic message by it")
        @Nullable
        String requestId,

        @Schema(
                description =
                        "Only on the developer's question: the page it was asked from, as sent. Try again sends it"
                                + " with a new requestId. Absent on Hephaestus's messages and when no page was sent")
        @Nullable
        String pageContext,

        @Schema(description = "The turn the message asked or answered") @Nullable
        UUID turnId,

        @Schema(description = "The status of the turn this question asked; only on the developer's messages")
        ConversationTurn.@Nullable Status turnStatus,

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
        ConversationEntry.@Nullable SlackDelivery slackDelivery,

        @Schema(description = "The message was deleted; its text is gone", requiredMode = RequiredMode.REQUIRED)
        boolean deleted,

        @Schema(description = "The developer's vote; only on Hephaestus's messages")
        ConversationEntry.@Nullable Vote vote,

        @Schema(description = "The results, problems and prepared feedback Hephaestus showed in this message, in order")
        @NonNull
        List<ConversationLinkDTO> links,

        @Schema(description = "The thread on this message; only on top-level messages that have one") @Nullable
        ConversationThreadSummaryDTO thread,

        @Schema(description = "The weekly digest as it reads now; only on a weekly digest that was not erased")
        @Nullable
        WeeklyDigestDTO digest,

        @Schema(
                description = "What Hephaestus opened for this answer and what it could not open; only on the last"
                        + " message of an answer. Its links are what it cited.")
        @Nullable
        ConversationAnswerUseDTO used) {

    /** Who wrote a message the app shows. */
    public enum Kind {
        USER,
        ANSWER,
        DIGEST,
    }
}
