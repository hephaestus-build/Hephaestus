package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** The trials that Reviews stores for Calibration. */
@NamedInterface(name = "review", propagate = false)
public interface TrialReviews {
    Optional<UUID> replay(long workspaceId, UUID key, String digest);

    /** The trial, if this account may read it. */
    Optional<Trial> find(long workspaceId, UUID reviewId, long accountId);

    /** Cancel only the caller's saved trial, with the case and the owner held for that trial. */
    void cancelSaved(PersonAct act, long workspaceId, UUID trial);

    /** In practice id order. */
    List<TrialPractice> practices(long workspaceId, UUID reviewId);

    /** In practice id order, then item id order. */
    List<Long> people(long workspaceId, UUID reviewId);

    List<TrialItem> items(long workspaceId, UUID reviewId);

    /** The trials of these versions, also after a trial's report expired. */
    List<TrialRun> runs(long workspaceId, Set<Long> versionIds);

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
    enum DetailWithheldReason {
        SOURCE_REMOVED,
        ACCESS_REQUIRED
    }

    @NamedInterface(name = "review", propagate = false)
    @RawCheckAccess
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
            @Nullable JsonNode report,
            @Nullable DetailWithheldReason detailWithheldReason) {
        public Trial {
            report = report == null ? null : report.deepCopy();
        }

        @Override
        public @Nullable JsonNode report() {
            return report == null ? null : report.deepCopy();
        }
    }

    @NamedInterface(name = "review", propagate = false)
    @RawCheckAccess
    record TrialPractice(
            long practiceId,
            @Nullable Long practiceVersionId,
            @Nullable String notRead) {}

    @NamedInterface(name = "review", propagate = false)
    @RawCheckAccess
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
