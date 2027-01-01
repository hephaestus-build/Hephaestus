package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What Hephaestus plans to say on a piece of work, and what it said there. */
@Schema(name = "FeedbackPlan")
public record FeedbackPlanDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The number of the plan. It grows with each piece of news")
        long n,

        @NonNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<Entry> entries,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether you can say if a comment that nobody could confirm is on the work")
        boolean canDecide) {
    @Schema(name = "FeedbackPlanEntry")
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
            Instant decidedAt) {}

    @Schema(name = "FeedbackPlanEntryState")
    public enum State {
        PLANNED,
        SAYING,
        SAID,
        CLOSED
    }
}
