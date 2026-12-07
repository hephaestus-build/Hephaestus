package de.tum.cit.aet.hephaestus.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The developer's Hephaestus conversation at one moment: what runs now and how far each part reached. The
 * live stream sends it on every connect, so a client can tell which of its cached pages moved.
 */
@Schema(description = "The developer's Hephaestus conversation at one moment")
public record ConversationDTO(
        @Schema(
                description =
                        "The main conversation; absent until the developer writes to Hephaestus or gets a weekly digest")
        @Nullable
        UUID id,

        @Schema(
                description = "Sequence number of the newest top-level message shown; 0 when there is none",
                requiredMode = RequiredMode.REQUIRED)
        long latestSeq,

        @Schema(
                description =
                        "The conversation tree generation. A removal advances it and invalidates older partial answers.")
        long scopeEpoch,

        @Schema(description = "Queued and running turns in the conversation and its threads, oldest first") @NonNull
        List<ConversationTurnDTO> activeTurns,

        @Schema(description = "The newest threads, latest activity first") @NonNull
        List<ConversationThreadSummaryDTO> threads,

        @Schema(
                description =
                        "When Hephaestus's newest shown answer in the conversation or any of its threads was written; absent"
                                + " before the first. Compare it with the newest answer the client has seen.")
        @Nullable
        Instant lastAnswerAt,

        @Schema(
                description =
                        "How far the developer read the workspace conversation on any device; absent on the personal"
                                + " mount and before the first"
                                + " read. Hephaestus has an unread answer when lastAnswerAt is later.")
        @Nullable
        Instant lastReadAt) {

    public static final ConversationDTO NONE = new ConversationDTO(null, 0, 0, List.of(), List.of(), null, null);

    static ConversationDTO emptyAt(long scopeEpoch) {
        return scopeEpoch == 0 ? NONE : new ConversationDTO(null, 0, scopeEpoch, List.of(), List.of(), null, null);
    }
}
