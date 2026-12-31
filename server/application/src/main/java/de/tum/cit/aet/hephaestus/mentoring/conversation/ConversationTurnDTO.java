package de.tum.cit.aet.hephaestus.mentoring.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One conversation turn: a requested answer")
public record ConversationTurnDTO(
        @NonNull UUID id,
        @NonNull UUID conversationId,

        @Schema(description = "Set when the turn runs in a thread: the top-level message the thread replies to")
        @Nullable
        UUID parentEntryId,

        @Schema(description = "The submission or schedule key; the stimulus entry carries the same value") @NonNull
        String requestId,

        @NonNull Status status,

        @Schema(
                description =
                        "Why a queued turn has not started. CAPACITY: a server may start it, and every conversation"
                                + " slot of the deployment is taken, so it starts when one is free. Absent when the turn does"
                                + " not wait, waits for an earlier question of its conversation, or waits for a reason that"
                                + " the server does not know, such as a server without a configured conversation turn capacity.")
        @Nullable
        WaitingFor waitingFor,

        @Schema(
                description = "Attempts started so far; 0 while the turn waits for its first start. A lost lease"
                        + " queues the turn again with the same attempt, and the next start counts up. Thus, with the"
                        + " same attempt, RUNNING comes before QUEUED or an end.",
                requiredMode = RequiredMode.REQUIRED)
        int attempt,

        @Schema(
                description =
                        "The conversation tree generation. A removal advances it and invalidates older partial answers.",
                requiredMode = RequiredMode.REQUIRED)
        long scopeEpoch,

        @NonNull Surface surface,

        @Schema(
                description =
                        "Where the running attempt stands. STARTING: it prepares, and the server admitted none of its"
                                + " model calls yet. WORKING: the server admitted a model call of the attempt. Only while the"
                                + " turn runs.")
        @Nullable
        Phase phase,

        @Schema(
                description = "The attempts the turn may take: its first and its retries after a lost holder",
                requiredMode = RequiredMode.REQUIRED)
        int maxAttempts,

        @Schema(description = "Hephaestus's answer in progress; only while the turn runs") @Nullable
        ConversationTurnPartialDTO partial,

        @Schema(description = "Why the turn failed, worded for the developer; only on a failed turn") @Nullable
        String error,

        @Schema(description = "Why the turn failed, for a client to act on; only on a failed turn") @Nullable
        FailureReason failureReason,

        @NonNull Instant createdAt,
        @Nullable Instant finishedAt,

        @Schema(
                description =
                        "Mentor session position of the last change to this turn. Zero before the first event or outside the session.",
                requiredMode = RequiredMode.REQUIRED)
        long position) {

    public enum Status {
        QUEUED,
        RUNNING,
        DONE,
        FAILED,
        STOPPED;

        public boolean isTerminal() {
            return this != QUEUED && this != RUNNING;
        }
    }

    public enum Phase {
        /** The attempt prepares: the server has admitted none of its model calls yet. */
        STARTING,
        /** The server admitted a model call of the attempt. */
        WORKING,
    }

    public enum FailureReason {
        /** The turn waited past its start window for a free Hephaestus. */
        START_WAIT_EXPIRED,
        /** The turn's holder was lost on its last attempt. */
        ATTEMPTS_EXHAUSTED,
        /** The model or its provider stopped answering. */
        MODEL_UNAVAILABLE,
        /** Some information the turn needed was no longer available. */
        CONTEXT_ERASED,
        /** Any other failure, or one whose cause was not recorded. */
        UNKNOWN,
    }

    public enum WaitingFor {
        /** A server may start it, and every Hephaestus slot of the deployment is taken. */
        CAPACITY,
    }

    public enum Surface {
        APP,
        /** A direct message in a connected tool. */
        TOOL,
        /** Proactive work starts from a real system entry, never a developer's fabricated question. */
        SYSTEM,
    }
}
