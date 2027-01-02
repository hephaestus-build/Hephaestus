package de.tum.cit.aet.hephaestus.profile;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person shares with Hephaestus about their learning across workspaces. */
@Schema(description = "Your profile: your learning goals, how you want feedback, and what you wrote about yourself")
public record ProfileDTO(
        @NonNull List<LearningGoalDTO> goals,
        @NonNull List<FeedbackPreferenceDTO> preferences,
        @Nullable OwnNoteDTO note) {

    public record LearningGoalDTO(
            @NonNull UUID id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            LearningGoal.@NonNull StartedBy startedBy,
            LearningGoal.@NonNull State state,

            @Schema(description = "Absent when the goal only names an outcome") @Nullable
            String words,

            @Schema(
                    description = "The name that the outcome had when you chose it. If its workspace is deleted,"
                            + " a goal without words keeps this name as its words")
            @Nullable
            String outcomeChosenAs,

            @Nullable LearningGoalOutcomeDTO outcome,

            @Schema(description = "The only workspace that shows this goal. Absent when the goal is yours everywhere")
            @Nullable
            LearningGoalWorkspaceDTO workspace) {}

    @Schema(
            description = "The workspace that a goal belongs to. Your goal stays there without its outcome, also when"
                    + " the workspace is deleted, until you keep it as your own")
    public record LearningGoalWorkspaceDTO(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "The workspace no longer exists. Then it has no slug and no name here")
            boolean deleted,

            @Nullable String slug,
            @Nullable String name) {}

    @Schema(description = "The competency or learning outcome that a goal is about")
    public record LearningGoalOutcomeDTO(
            @NonNull String key,
            @NonNull LearningType type,
            @NonNull String name) {}

    public record FeedbackPreferenceDTO(
            @NonNull UUID id,

            @Schema(description = "The kind of what it applies to, such as a practice. Absent when it applies always")
            @Nullable
            String onKind,

            @Nullable String onId,
            @NonNull String words) {}

    public record OwnNoteDTO(
            @NonNull UUID id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull String text) {}

    boolean isEmpty() {
        return goals.isEmpty() && preferences.isEmpty() && note == null;
    }
}
