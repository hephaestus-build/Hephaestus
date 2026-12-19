package de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record OwnFeedbackRefDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackDestination destination,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackState state,

        @Nullable Instant deliveredAt,

        @Nullable FeedbackResponseDTO response,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnFeedbackCopyRefDTO> copies) {
    public OwnFeedbackRefDTO {
        copies = List.copyOf(copies);
    }
}
