package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The original stored text, or the reason it can no longer be opened. */
public record RunDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String state,

        @Nullable String value,
        @Nullable RunFailureDTO failure,

        @Schema(
                description =
                        "Linked work that the read of this step could not open, for staff only. Absent if it opened"
                                + " everything, if the step reads no linked work, or if the read recorded no reasons."
                                + " So an absent list does not say that everything was read.")
        @Nullable
        List<RunUnreadDTO> unread) {
    public RunDetailDTO(String state, @Nullable String value) {
        this(state, value, null);
    }

    public RunDetailDTO(String state, @Nullable String value, @Nullable RunFailureDTO failure) {
        this(state, value, failure, null);
    }
}
