package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person sends to change one part of their profile. The server chooses the ID of a new part. */
public final class MentorProfileChanges {
    private MentorProfileChanges() {}

    public record AddLearningGoalDTO(
            @NonNull @NotBlank @Storable String words) {}

    public record AddOwnNoteDTO(@NonNull @NotBlank @Storable String text) {}

    public record SaveLearningGoalDTO(
            @Positive @Schema(description = "The revision that you change", requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull @NotBlank @Storable String words,
            LearningGoal.@NonNull @NotNull State state) {}

    public record SaveFeedbackPreferenceDTO(
            @Storable @Nullable String onKind,
            @Storable @Nullable String onId,
            @NonNull @NotBlank @Storable String words) {}

    public record SaveOwnNoteDTO(
            @Positive @Schema(description = "The revision that you change", requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull @NotBlank @Storable String text) {}
}
