package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Clock;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewFreshnessService implements ReviewFreshness {
    private static final Logger log = LoggerFactory.getLogger(ReviewFreshnessService.class);

    private final ReviewRepository reviews;
    private final ReviewItemRepository items;
    private final ReviewPracticeRepository practices;
    private final ReviewInvocationFence fence;
    private final Clock clock;
    private final JsonMapper json;
    private final ResultFreshness freshness;
    private final ResultRepository results;
    private final ProductItemQuery work;

    @Override
    @Transactional(readOnly = true)
    public Currentness capturedCurrentness(long workspaceId, UUID reviewId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (readsCommit(review)) return Currentness.CURRENT;
        var combined = json.createObjectNode();
        var fingerprints = combined.putObject(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
        for (var assignment : practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId)) {
            var facts = assignment.getCaptureDecision();
            if (facts == null) continue;
            var sources = facts.path(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
            if (!sources.isObject()) continue;
            for (var entry : sources.properties()) {
                var previous = fingerprints.get(entry.getKey());
                if (previous != null && !previous.equals(entry.getValue())) return Currentness.UNVERIFIABLE;
                fingerprints.set(entry.getKey(), entry.getValue());
            }
        }
        return freshness
                .check(workspaceId, review.getItemId(), occasion(review), submittedVersion(review), combined)
                .currentness();
    }

    @Override
    @Transactional(readOnly = true)
    public PracticeStartCheck startCurrentness(long workspaceId, ReviewAssignmentId id) {
        var review = reviews.findByIdAndWorkspaceId(id.reviewId(), workspaceId).orElseThrow();
        // A saved trial checked its own immutable bytes at preparation. ReviewPermission checks its access.
        if (readsCommit(review) || review.isSavedTrial()) return PracticeStartCheck.current();
        var assignment = practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, id.reviewId()).stream()
                .filter(row -> row.getPracticeId() == id.practiceId())
                .findFirst()
                .orElseThrow();
        var check = freshness.check(
                workspaceId, id.itemId(), occasion(review), submittedVersion(review), assignment.getCaptureDecision());
        log.info(
                "Practice start: reviewId={}, practiceId={}, currentness={}, changedSources={}, unreadSources={},"
                        + " unreadReason={}",
                id.reviewId(),
                id.practiceId(),
                check.currentness(),
                check.changed(),
                check.unread(),
                check.unreadReason());
        // While the provider pauses the tool, nobody can read the sources: the attempt waits, and no practice ends.
        if (check.currentness() == Currentness.UNVERIFIABLE
                && work.find(workspaceId, id.itemId()).filter(work::toolPaused).isPresent())
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.UNAVAILABLE, "The provider paused access to the tool");
        return new PracticeStartCheck(check.currentness(), check.unreadReason());
    }

    @Override
    @Transactional
    public boolean start(long workspaceId, ReviewAssignmentId id, UUID jobId, int attempt, PracticeStartCheck checked) {
        var review = fence.lock(workspaceId, id.reviewId(), jobId, attempt);
        var assignment = practices.lockAssignments(workspaceId, id.reviewId()).stream()
                .filter(row -> row.getPracticeId() == id.practiceId())
                .findFirst()
                .orElseThrow();
        var member = items.lockAssignment(workspaceId, id.reviewId(), id.practiceId(), id.itemId())
                .orElseThrow();
        if (!jobId.equals(member.getJobId()))
            throw new IllegalArgumentException("The invocation does not own this practice");
        if (member.getState() != ReviewItemState.LISTED) return false;
        if (review.getKind() == ReviewKind.SCAN) return true;
        var state = checked.currentness();
        if (state == Currentness.CURRENT) {
            assignment.start();
            return true;
        }
        // REPLACED only when a newer review measured this practice or can still measure it; otherwise its own sources
        // moved. Either way the last review of the version to end asks for its follow-up: see ReviewFollowUp.
        var reason = state != Currentness.STALE
                ? ReviewStopReason.READINESS_REFUSED
                : reviews.existsNewerReviewTakingOverPractice(workspaceId, review.getId(), id.practiceId())
                        ? ReviewStopReason.REPLACED
                        : ReviewStopReason.SOURCES_MOVED;
        member.withhold(
                reason.name(),
                switch (reason) {
                    case REPLACED -> "A newer review of the work replaces this practice.";
                    case SOURCES_MOVED -> "A source that this practice reads changed before it started.";
                    default ->
                        "The current sources could not be verified before this practice started: "
                                + checked.unreadReason() + ".";
                },
                clock.instant());
        assignment.withhold(reason.name());
        return false;
    }

    @Override
    public void syncSources(long workspaceId, ReviewAssignmentId id) {
        var review = reviews.findByIdAndWorkspaceId(id.reviewId(), workspaceId).orElse(null);
        if (review == null || readsCommit(review) || review.isSavedTrial()) return;
        practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, id.reviewId()).stream()
                .filter(row -> row.getPracticeId() == id.practiceId())
                .findFirst()
                .ifPresent(assignment ->
                        freshness.sync(workspaceId, id.itemId(), occasion(review), assignment.getCaptureDecision()));
    }

    @Override
    public void syncResults(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return;
        freshness.sync(workspaceId, results.findByWorkspaceIdAndIdIn(workspaceId, resultIds));
    }

    /** A scan, or a trial of a repository or a file: the commit that it reads never changes, so no source can move. */
    private static boolean readsCommit(Review review) {
        return review.getKind() == ReviewKind.SCAN || new ItemKind(review.getItemKind()).isReadAtCommit();
    }

    private static @Nullable UUID occasion(Review review) {
        return ReviewSnapshot.occasion(review.getKind(), review.getOrigin(), review.getEventId());
    }

    private static @Nullable ItemVersion submittedVersion(Review review) {
        var value = review.getItemVersion();
        return review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION && value != null
                ? new ItemVersion(value, null)
                : null;
    }
}
