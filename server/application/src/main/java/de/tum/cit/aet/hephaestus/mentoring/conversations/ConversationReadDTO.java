package de.tum.cit.aet.hephaestus.mentoring.conversations;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * How far the developer read their conversation. The answer to marking it read, and the {@code read} event of the
 * live stream when another device moved it.
 */
@Schema(description = "How far the developer read their Hephaestus conversation")
public record ConversationReadDTO(
        @Schema(description = "The read marker; absent when the developer has no conversation yet") @Nullable
        Instant lastReadAt,

        @Schema(
                description =
                        "Personal session position of this read marker snapshot. Zero before the first event or outside the session.",
                requiredMode = RequiredMode.REQUIRED)
        long position) {}
