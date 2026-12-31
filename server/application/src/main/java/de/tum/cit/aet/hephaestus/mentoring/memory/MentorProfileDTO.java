package de.tum.cit.aet.hephaestus.mentoring.memory;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person's Mentor knows about them from themselves. It goes with the person to every workspace. */
@Schema(description = "Your profile: your learning goals, how you want feedback, and what you wrote about yourself")
public record MentorProfileDTO(
        @NonNull List<LearningGoalDTO> goals,
        @NonNull List<FeedbackPreferenceDTO> preferences,
        @Nullable OwnNoteDTO note) {

    public record LearningGoalDTO(
            @NonNull UUID id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull String words,
            LearningGoal.@NonNull StartedBy startedBy,
            LearningGoal.@NonNull State state) {}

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
