package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person sends to change one part of their profile. The client chooses the ID of a new part. */
public final class SaveMentorProfileDTO {
    private SaveMentorProfileDTO() {}

    public record SaveLearningGoalDTO(
            @PositiveOrZero
            @Schema(
                    description = "The revision that you change, or 0 for a new goal",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull @NotBlank @Storable String words,
            LearningGoal.@NonNull @NotNull State state) {}

    public record SaveFeedbackPreferenceDTO(
            @Storable @Nullable String onKind,
            @Storable @Nullable String onId,
            @NonNull @NotBlank @Storable String words) {}

    public record SaveOwnNoteDTO(
            @PositiveOrZero
            @Schema(
                    description = "The revision that you change, or 0 for a new note",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull @NotBlank @Storable String text) {}
}
