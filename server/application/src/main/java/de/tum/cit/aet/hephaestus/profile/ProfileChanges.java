package de.tum.cit.aet.hephaestus.profile;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person sends to change one part of their profile. The server chooses the ID of a new part. */
public final class ProfileChanges {
    private ProfileChanges() {}

    /** At least one of the two. */
    public record AddLearningGoalDTO(
            @Schema(description = "The goal in your own words") @Storable @Nullable
            String words,

            @Schema(description = "The key of a competency or learning outcome in use of this workspace")
            @Size(max = 64)
            @Storable
            @Nullable
            String outcome) {}

    public record AddOwnNoteDTO(@NonNull @NotBlank @Storable String text) {}

    public record SaveLearningGoalDTO(
            @Positive @Schema(description = "The revision that you change", requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            LearningGoal.@NonNull @NotNull State state,

            @Schema(
                    description =
                            "The goal in your own words. Without this field they stay. An empty text removes them")
            @Storable
            @Nullable
            String words,

            @Schema(description = "The key of the outcome. Without this field it stays. An empty text removes it")
            @Size(max = 64)
            @Storable
            @Nullable
            String outcome) {}

    public record SaveFeedbackPreferenceDTO(
            @Storable @Nullable String onKind,
            @Storable @Nullable String onId,
            @NonNull @NotBlank @Storable String words) {}

    public record SaveOwnNoteDTO(
            @Positive @Schema(description = "The revision that you change", requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull @NotBlank @Storable String text) {}
}
