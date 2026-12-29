package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "What a page shows of a review while it runs, for this reader only. Repeat the read to follow the"
                + " review and its feedback outcome.")
public record ReviewLiveDTO(
        @NonNull ReviewStatus status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Someone asked to cancel the review, and it has not ended yet")
        boolean stopping,

        @Schema(
                description =
                        "Why the review stopped, for a reader who sees all its practices. Absent while it is open and after"
                                + " a complete review. A person reads the reason of each of their own practices")
        @Nullable
        ReviewStopReason stopReason,

        @Schema(description = "The practices that the reader may see. A person sees those that review their own work")
        @NonNull
        List<ReviewLivePracticeDTO> practices,

        @Nullable FeedbackWriting feedbackWriting) {
    public ReviewLiveDTO {
        practices = List.copyOf(practices);
    }

    /** The same state without its content, for a review whose content became unavailable after this was read. */
    public ReviewLiveDTO statusOnly() {
        return new ReviewLiveDTO(status, stopping, null, List.of(), feedbackWriting);
    }
}
