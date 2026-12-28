package de.tum.cit.aet.hephaestus.reviews.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "result", propagate = false)
public record FeedbackResponseDTO(
        @Nullable FeedbackResolution resolution,

        @Nullable FeedbackUsefulness usefulness,

        @Nullable String comment,

        @Nullable Instant createdAt,

        @Nullable UUID answerId,

        @Nullable Instant answeredAt,

        @Nullable Instant ratedAt,

        @Nullable String ratingNote) {

    public FeedbackResponseDTO(
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            @Nullable Instant createdAt) {
        this(resolution, usefulness, comment, createdAt, null, null, null, null);
    }

    public static FeedbackResponseDTO empty() {
        return new FeedbackResponseDTO(null, null, null, null);
    }
}
