package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response;

import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the person answered last. An answer to a comment comes once for each Finding of the comment.
 *
 * @param target the Finding, or the feedback on the practice page
 */
public record CurrentResponse(
        UUID target,
        UUID id,
        @Nullable String resolution,
        @Nullable String usefulness,
        @Nullable String comment,
        boolean adminsMayRead,
        Instant createdAt) {

    public boolean cleared() {
        return resolution == null && usefulness == null && comment == null;
    }

    public FeedbackResponseDTO dto() {
        return FeedbackResponseDTO.stored(
                id,
                resolution == null ? null : FeedbackResolution.valueOf(resolution),
                usefulness == null ? null : FeedbackUsefulness.valueOf(usefulness),
                comment,
                adminsMayRead,
                createdAt);
    }
}
