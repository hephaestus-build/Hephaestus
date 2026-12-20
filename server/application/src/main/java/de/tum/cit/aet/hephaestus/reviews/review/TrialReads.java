package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** Calibration checks the origin and requester before it reads the trial's practices or items. */
@NamedInterface(name = "review", propagate = false)
public interface TrialReads {
    Optional<Trial> find(long workspaceId, UUID reviewId);

    /** In practice id order. */
    List<TrialPractice> practices(long workspaceId, UUID reviewId);

    /** In practice id order, then item id order. */
    List<TrialItem> items(long workspaceId, UUID reviewId);

    @NamedInterface(name = "review", propagate = false)
    @RawObservationAccess
    record Trial(
            UUID id,
            ReviewOrigin origin,
            @Nullable Long requestedById,
            ReviewAudience audience,
            @Nullable UUID audienceTeamId,
            long itemId,
            @Nullable String itemVersion,
            ReviewVersionKind versionKind,
            ReviewStatus status,
            @Nullable ReviewStopReason stopReason,
            Instant createdAt,
            @Nullable Instant completedAt,
            @Nullable JsonNode report) {
        public Trial {
            report = report == null ? null : report.deepCopy();
        }

        @Override
        public @Nullable JsonNode report() {
            return report == null ? null : report.deepCopy();
        }
    }

    @NamedInterface(name = "review", propagate = false)
    record TrialPractice(long practiceId, @Nullable Long practiceVersionId) {}

    @NamedInterface(name = "review", propagate = false)
    @RawObservationAccess
    record TrialItem(
            ReviewItemState state,
            @Nullable String reason,
            @Nullable JsonNode detail) {
        public TrialItem {
            detail = detail == null ? null : detail.deepCopy();
        }

        @Override
        public @Nullable JsonNode detail() {
            return detail == null ? null : detail.deepCopy();
        }
    }
}
