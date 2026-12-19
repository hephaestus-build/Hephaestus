package de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record FeedbackResponseDTO(
        @Nullable FeedbackResolution resolution,

        @Nullable FeedbackUsefulness usefulness,

        @Nullable String comment,

        @Nullable Instant createdAt) {

    public static FeedbackResponseDTO from(FeedbackResponse response) {
        return new FeedbackResponseDTO(
                response.getResolution(), response.getUsefulness(), response.getComment(), response.getCreatedAt());
    }

    public static FeedbackResponseDTO empty() {
        return new FeedbackResponseDTO(null, null, null, null);
    }
}
