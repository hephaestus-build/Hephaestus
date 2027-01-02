package de.tum.cit.aet.hephaestus.reviews.requests.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewRequestStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewRequestOutcomeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRequestStatus status,

        @Nullable UUID reviewId,

        @Nullable ReviewRequestReason reason,
        LabelDTO statusLabel,
        @Nullable LabelDTO reasonLabel) {

    public ReviewRequestOutcomeDTO(
            ReviewRequestStatus status, @Nullable UUID reviewId, @Nullable ReviewRequestReason reason) {
        this(
                status,
                reviewId,
                reason,
                PracticeLabels.reviewRequestStatus(status),
                reason == null ? null : PracticeLabels.reviewRequestReason(reason));
    }
}
