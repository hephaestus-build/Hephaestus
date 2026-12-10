package de.tum.cit.aet.hephaestus.practices.review.dto;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLabels;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewRefDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,

        @Nullable String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Nullable Instant completedAt,
        LabelDTO originLabel,
        LabelDTO statusLabel) {

    public ReviewRefDTO(
            UUID id,
            ReviewKind kind,
            ItemRefDTO item,
            @Nullable String itemVersion,
            ReviewOrigin origin,
            ReviewStatus status,
            Instant createdAt,
            @Nullable Instant completedAt) {
        this(
                id,
                kind,
                item,
                itemVersion,
                origin,
                status,
                createdAt,
                completedAt,
                PracticeLabels.reviewOrigin(origin),
                PracticeLabels.reviewStatus(status));
    }
}
