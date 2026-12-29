package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ItemEventDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$")
        String itemId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant occurredAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FoundBy foundBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemEventState state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewRequestReason reason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant decidedAt,

        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
        Instant retryAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID reviewId) {

    /**
     * The reason as staff read it. A member's AI choice and a consent that is not in place are private (ADR 0125
     * decision 1). A document that a person's choice closes is stored as not visible, as after a lost connection. So
     * each of these reads as an event that no practice could review.
     */
    public static @Nullable ReviewRequestReason shownToStaff(@Nullable ReviewRequestReason stored) {
        return switch (stored) {
            case MEMBER_AI_DECLINED, CONSENT_WITHHELD, ITEM_NOT_VISIBLE -> ReviewRequestReason.NO_ACTIVE_PRACTICE;
            case null, default -> stored;
        };
    }

    /** The state beside that reason. An event without consent waits, but one that no practice could review never does. */
    public static ItemEventState stateShownToStaff(ItemEventState stored, @Nullable ReviewRequestReason reason) {
        return reason == ReviewRequestReason.CONSENT_WITHHELD ? ItemEventState.WITHHELD : stored;
    }
}
