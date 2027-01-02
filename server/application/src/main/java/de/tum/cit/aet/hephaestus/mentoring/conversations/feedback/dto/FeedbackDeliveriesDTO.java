package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What Hephaestus plans to say on a piece of work, and what it said there. */
@Schema(name = "FeedbackDeliveries")
public record FeedbackDeliveriesDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "It grows with each piece of news about the work")
        long n,

        @NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<Entry> entries,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether you can say if a comment that nobody could confirm is on the work")
        boolean canDecide) {
    @Schema(name = "FeedbackDelivery")
    public record Entry(
            @NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID problemId,

            @Nullable
            @Schema(
                    description =
                            "The account of the person whom the feedback is for. Absent for a tool account that no"
                                    + " person has claimed")
            Long person,

            @NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            State state,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether nobody could confirm that the comment is on the work")
            boolean unsure,

            @Nullable
            @Schema(description = "The key of the comment that Hephaestus sends now or that nobody could confirm")
            String sendKey,

            @Nullable @Schema(description = "Why Hephaestus did not say it, or did not say it yet")
            String reason,

            @Nullable @Schema(description = "Who said last whether an unconfirmed comment is on the work")
            String decidedBy,

            @Nullable @Schema(description = "When they said it")
            Instant decidedAt,

            @Nullable
            @Schema(
                    description =
                            "The key of the comment that says it. Only the author of the work gets it, to ask for the"
                                    + " removal of the comment")
            String commentKey,

            @Nullable
            @Schema(
                    description =
                            "What the author of the work can do about the comment, or what became of their request."
                                    + " Absent when there is no comment that Hephaestus can remove")
            Removal removal) {}

    @Schema(name = "FeedbackDeliveryRemoval")
    public enum Removal {
        /** The author can ask for it. */
        AVAILABLE,
        /** Asked for, and not done yet. */
        ASKED,
        /** Asked for, and it waits because Hephaestus sends nothing now. */
        HELD,
        /** The comment is still there. The author can ask again. */
        FAILED,
        REMOVED
    }

    @Schema(name = "FeedbackDeliveryState")
    public enum State {
        PLANNED,
        SAYING,
        SAID,
        CLOSED
    }
}
