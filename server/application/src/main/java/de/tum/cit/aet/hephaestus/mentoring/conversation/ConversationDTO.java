package de.tum.cit.aet.hephaestus.mentoring.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The developer's Hephaestus conversation in a workspace at one moment: what runs now and how far each part reached. The
 * live stream sends it on every connect, so a client can tell which of its cached pages moved.
 */
@Schema(description = "The developer's Hephaestus conversation in a workspace at one moment")
public record ConversationDTO(
        @Schema(description = "The main conversation; absent until the developer writes to Hephaestus") @Nullable
        UUID id,

        @Schema(
                description = "Sequence number of the newest top-level message shown; 0 when there is none",
                requiredMode = RequiredMode.REQUIRED)
        long latestSeq,

        @Schema(
                description =
                        "The conversation tree generation. A removal advances it and invalidates older partial answers.",
                requiredMode = RequiredMode.REQUIRED)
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
                description = "How far the developer read the conversation on any device; absent before the first"
                        + " read. Hephaestus has an unread answer when lastAnswerAt is later.")
        @Nullable
        Instant lastReadAt,

        @Schema(
                description =
                        "Mentor session position of this snapshot. Zero before the first event or outside the session.",
                requiredMode = RequiredMode.REQUIRED)
        long position) {

    static final ConversationDTO NONE = new ConversationDTO(null, 0, 0, List.of(), List.of(), null, null, 0);
}
