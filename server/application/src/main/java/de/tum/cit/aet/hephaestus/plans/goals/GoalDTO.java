package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "goals", propagate = false)
@Schema(description = "What you want to reach: a goal in your own words, an outcome of a workspace, or both")
public record GoalDTO(
        @NonNull UUID id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long revision,

        Goal.@NonNull StartedBy startedBy,
        Goal.@NonNull State state,

        @Schema(description = "Absent when the goal only names an outcome") @Nullable
        String words,

        @Schema(
                description = "The name that the outcome had when you chose it. If its workspace is deleted,"
                        + " a goal without words keeps this name as its words")
        @Nullable
        String outcomeChosenAs,

        @Nullable GoalOutcomeDTO outcome,

        @Schema(
                description =
                        "The workspace where the goal was written. Absent for a goal from the page of your account")
        @Nullable
        GoalWorkspaceDTO workspace,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Whether every workspace shows the goal to you and your Mentor uses it there. Otherwise only"
                                + " the workspace where it was written does, and no workspace if it has none")
        boolean everywhere) {

    @Schema(
            description =
                    "The workspace where a goal was written. The goal keeps it when the workspace is deleted, so no"
                            + " other workspace shows the goal")
    public record GoalWorkspaceDTO(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "The workspace no longer exists. Then it has no slug and no name here")
            boolean deleted,

            @Nullable String slug,
            @Nullable String name) {}

    @NamedInterface(name = "goals", propagate = false)
    @Schema(description = "The competency or learning outcome that a goal is about")
    public record GoalOutcomeDTO(
            @NonNull String key,
            @NonNull LearningType type,
            @NonNull String name) {}
}
