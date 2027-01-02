package de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "check", propagate = false)
public record FeedbackResponseDTO(
        @Nullable
        @Schema(
                description =
                        "The id of this response, which a change of it names as replacesId. Absent when there is no"
                                + " response.")
        UUID id,

        @Nullable FeedbackResolution resolution,

        @Nullable FeedbackUsefulness usefulness,

        @Nullable String comment,

        @Nullable
        @Schema(
                description =
                        "Whether the workspace admins can read this response. A change never opens one. Absent when there is no"
                                + " response.")
        Boolean adminsMayRead,

        @Nullable Instant createdAt) {

    public static FeedbackResponseDTO empty() {
        return new FeedbackResponseDTO(null, null, null, null, null, null);
    }

    /** A stored response. One that the person cleared has no id: there is nothing left to change. */
    public static FeedbackResponseDTO stored(
            UUID id,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            @Nullable Boolean adminsMayRead,
            Instant createdAt) {
        boolean cleared = resolution == null && usefulness == null && comment == null;
        return new FeedbackResponseDTO(cleared ? null : id, resolution, usefulness, comment, adminsMayRead, createdAt);
    }
}
