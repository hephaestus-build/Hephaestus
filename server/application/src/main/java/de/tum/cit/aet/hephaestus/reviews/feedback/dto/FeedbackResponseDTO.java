package de.tum.cit.aet.hephaestus.reviews.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "result", propagate = false)
public record FeedbackResponseDTO(
        @Nullable FeedbackResolution resolution,

        @Nullable FeedbackUsefulness usefulness,

        @Nullable String comment,

        @Nullable
        @Schema(
                description =
                        "Whether the workspace admins can read this response. A change keeps it. Absent when there is no"
                                + " response.")
        Boolean adminsMayRead,

        @Nullable Instant createdAt) {

    public static FeedbackResponseDTO empty() {
        return new FeedbackResponseDTO(null, null, null, null, null);
    }
}
