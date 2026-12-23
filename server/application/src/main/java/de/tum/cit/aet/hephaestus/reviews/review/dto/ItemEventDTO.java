package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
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

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When Hephaestus last decided the event. Null when the reason is NO_ACTIVE_PRACTICE.")
        @Nullable
        Instant decidedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID reviewId) {

    /**
     * The event as staff read it. What a person set for themselves is private (ADR 0125 decision 1), so an AI choice and
     * a consent that is not in place read as an event that no practice could review. Such an event is withheld at once,
     * and one without consent waits, tries again and expires. So all three show one state and no time of the decision.
     */
    public ItemEventDTO shownToStaff() {
        if (reason != ReviewRequestReason.MEMBER_AI_DECLINED
                && reason != ReviewRequestReason.CONSENT_WITHHELD
                && reason != ReviewRequestReason.NO_ACTIVE_PRACTICE) return this;
        return new ItemEventDTO(
                id,
                itemId,
                name,
                itemVersion,
                occurredAt,
                foundBy,
                ItemEventState.WITHHELD,
                ReviewRequestReason.NO_ACTIVE_PRACTICE,
                null,
                reviewId);
    }
}
