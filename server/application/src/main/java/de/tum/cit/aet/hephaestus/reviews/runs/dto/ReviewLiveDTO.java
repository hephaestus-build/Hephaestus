package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@Schema(
        description = "What a page shows of a review while it runs, for this reader only. Repeat the read to follow the"
                + " review.")
@NamedInterface(name = "run-records", propagate = false)
public record ReviewLiveDTO(
        @NonNull ReviewStatus status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Someone asked to cancel the review, and it has not ended yet")
        boolean stopping,

        @Schema(
                description =
                        "Why the review stopped, for an admin. Absent while it is open and after a complete review. A person"
                                + " reads the reason of each Workflow")
        @Nullable
        ReviewStopReason stopReason,

        @Schema(description = "The Workflows of the review. Empty for a test, and where the reader sees only the state")
        @NonNull
        List<ReviewWorkflowDTO> workflows,

        @Schema(description = "The practices that a test tries. Empty for a review of work") @NonNull
        List<ReviewLivePracticeDTO> practices) {
    public ReviewLiveDTO {
        workflows = List.copyOf(workflows);
        practices = List.copyOf(practices);
    }

    /** The same state without its content, for a review whose content became unavailable after this was read. */
    public ReviewLiveDTO statusOnly() {
        return new ReviewLiveDTO(status, stopping, null, List.of(), List.of());
    }
}
