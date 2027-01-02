package de.tum.cit.aet.hephaestus.profile;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a person shares with Hephaestus about themself across workspaces. */
@Schema(description = "Your profile: how you want feedback, and what you wrote about yourself")
public record ProfileDTO(
        @NonNull List<FeedbackPreferenceDTO> preferences,
        @Nullable OwnNoteDTO note) {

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
        return preferences.isEmpty() && note == null;
    }
}
