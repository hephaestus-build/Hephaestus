package de.tum.cit.aet.hephaestus.reviews.workflows.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A Workflow of the workspace, whether it is on, and which events start it. */
public record WorkflowSettingDTO(
        @NonNull String key,
        @NonNull String name,

        @Schema(description = "The kind of work in the words that the tools share, such as pull_request") @NonNull
        String itemKind,

        @Schema(requiredMode = RequiredMode.REQUIRED) boolean on,

        @Schema(description = "When an admin last turned it off, also after it is on again") @Nullable
        Instant turnedOffAt,

        @NonNull List<WorkflowEventDTO> events,

        @Schema(
                description = "The practices that its questions come from. While each of them is archived, it reviews"
                        + " nothing")
        @NonNull
        List<WorkflowPracticeDTO> practices,

        @Schema(
                description = "The key of the practice of an admin that it was made from. Until an admin edits it by"
                        + " hand, it gets a new version with each version of that practice")
        @Nullable
        String madeFrom,

        @Schema(
                description =
                        "Whether an admin edited it by hand after it was made from a practice. It no longer follows"
                                + " the practice until an admin asks for the practice again",
                requiredMode = RequiredMode.REQUIRED)
        boolean editedByHand) {
    /** A practice by whose right the Workflow asks. */
    public record WorkflowPracticeDTO(
            @NonNull String key,
            @NonNull String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean archived) {}

    /** An event that the Workflow names, and whether it starts a Review. */
    public record WorkflowEventDTO(
            @NonNull String event,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean on) {}
}
