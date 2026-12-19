package de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "result", propagate = false)
public record FeedbackResponseDTO(
        @Nullable FeedbackResolution resolution,

        @Nullable FeedbackUsefulness usefulness,

        @Nullable String comment,

        @Nullable Instant createdAt) {

    public static FeedbackResponseDTO empty() {
        return new FeedbackResponseDTO(null, null, null, null);
    }
}
