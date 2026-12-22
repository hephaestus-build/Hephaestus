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
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * The trials that Reviews stores for Calibration. Calibration checks the origin and requester before it reads a trial's
 * practices or items.
 */
@NamedInterface(name = "review", propagate = false)
public interface TrialReviews {
    Optional<Trial> find(long workspaceId, UUID reviewId);

    /** In practice id order. */
    List<TrialPractice> practices(long workspaceId, UUID reviewId);

    /** In practice id order, then item id order. */
    List<TrialItem> items(long workspaceId, UUID reviewId);

    /** Of these versions, the ones that a trial completed, also after the trial's report expired. */
    List<TriedVersion> finished(long workspaceId, Set<Long> versionIds, long requesterId);

    /** Whether a trial produced a candidate for any of these versions, also one that admission refused. */
    boolean ranToTheEnd(long workspaceId, Set<Long> versionIds);

    /** Deletes the trials of a practice with everything that they hold, in the caller's transaction. */
    void deleteAll(long workspaceId, long practiceId);

    /** @param requesterTrialId the requester's latest completed trial of the version; null when only others tried it */
    @NamedInterface(name = "review", propagate = false)
    record TriedVersion(long versionId, @Nullable UUID requesterTrialId) {}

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
