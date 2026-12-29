package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * The trials that Reviews stores for Calibration. Calibration checks the origin and the reader before it reads a trial's
 * practices or items.
 */
@NamedInterface(name = "review", propagate = false)
public interface TrialReviews {
    Optional<UUID> replay(long workspaceId, UUID key, String digest);

    Optional<Trial> find(long workspaceId, UUID reviewId);

    /** The admin who started the trial, and every admin who may read the repository of the work that it read. */
    boolean mayRead(long workspaceId, Trial trial, long accountId);

    /** In practice id order. */
    List<TrialPractice> practices(long workspaceId, UUID reviewId);

    /** In practice id order, then item id order. */
    List<TrialItem> items(long workspaceId, UUID reviewId);

    /** The trials of these versions, also after a trial's report expired. */
    List<TrialRun> runs(long workspaceId, Set<Long> versionIds);

    @NamedInterface(name = "review", propagate = false)
    record HistoryEntry(
            long versionId, UUID reviewId, boolean canOpenOwnTest, ReviewStatus status, Instant createdAt) {}

    Page<HistoryEntry> history(long workspaceId, long practiceId, Pageable page);

    /** A tag for each draft, computed from its trials in review ID order. */
    Map<Long, String> trialTags(long workspaceId, Set<Long> practiceIds);

    record TrialState(long practiceId, UUID reviewId, ReviewStatus status, ReviewPracticeStatus practiceStatus) {}

    /** Deletes the trials of a practice with everything that they hold, in the caller's transaction. */
    void deleteAll(long workspaceId, long practiceId);

    /** How far a trial of one version got. A saved trial shows its ID only in its comparison. */
    @NamedInterface(name = "review", propagate = false)
    record TrialRun(
            long versionId,
            UUID reviewId,
            boolean saved,
            ReviewStatus status,
            ReviewPracticeStatus practiceStatus,
            Instant createdAt) {}

    @NamedInterface(name = "review", propagate = false)
    @RawObservationAccess
    record Trial(
            UUID id,
            ReviewOrigin origin,
            @Nullable Long requestedById,
            ReviewAudience audience,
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

    /** @param captureDecision the facts that the trial's capture recorded for the practice */
    @NamedInterface(name = "review", propagate = false)
    @RawObservationAccess
    record TrialPractice(
            long practiceId,
            @Nullable Long practiceVersionId,
            @Nullable JsonNode captureDecision) {
        public TrialPractice {
            captureDecision = captureDecision == null ? null : captureDecision.deepCopy();
        }

        @Override
        public @Nullable JsonNode captureDecision() {
            return captureDecision == null ? null : captureDecision.deepCopy();
        }
    }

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
