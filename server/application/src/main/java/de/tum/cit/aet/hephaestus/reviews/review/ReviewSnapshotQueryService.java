package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
@Primary
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewSnapshotQueryService implements ReviewSnapshotQuery {
    private static final TypeReference<List<WorkflowInvocation>> INVOCATIONS = new TypeReference<>() {};

    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewPracticeQueries practices;
    private final ProductItemQuery items;
    private final WorkItems itemRows;
    private final JsonMapper json;

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> requestedAt(long workspaceId, UUID reviewId) {
        return reviews.findRequestedAt(workspaceId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean requestedByComment(long workspaceId, UUID reviewId, long itemId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review ->
                        review.getItemId() == itemId && review.command().isPresent())
                .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> audienceTeamId(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> review.getAudience() == ReviewAudience.TEAM)
                .flatMap(review -> Optional.ofNullable(review.getAudienceTeamId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AudienceFacts> audienceFacts(long workspaceId, UUID reviewId) {
        return reviews.findAudienceRow(workspaceId, reviewId)
                .flatMap(row -> items.find(workspaceId, row.itemId())
                        .map(item -> new AudienceFacts(
                                row.kind(),
                                row.origin(),
                                item,
                                row.audience() == ReviewAudience.TEAM ? row.audienceTeamId() : null)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BigDecimal> budgetUsd(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .flatMap(review -> Optional.ofNullable(review.getBudgetUsd()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReviewSnapshot> find(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .flatMap(review -> items.find(workspaceId, review.getItemId()).map(item -> snapshot(review, item)));
    }

    /**
     * {@link #find}, also for a review whose item was removed. Only the end of such a review may use it, so the shared
     * query does not offer it.
     */
    @Transactional(readOnly = true)
    public Optional<ReviewSnapshot> findAlsoRemoved(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .flatMap(review ->
                        items.findAlsoRemoved(workspaceId, review.getItemId()).map(item -> snapshot(review, item)));
    }

    private ReviewSnapshot snapshot(Review review, ItemRef item) {
        long workspaceId = review.getWorkspaceId();
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId());
        var eventId = review.getOrigin() == ReviewOrigin.EVENT ? review.getEventId() : null;
        return new ReviewSnapshot(
                review.getId(),
                workspaceId,
                item,
                review.getKind(),
                review.getItemVersion() == null
                        ? null
                        : new ItemVersion(review.getItemVersion(), review.getBaseVersion()),
                review.getOrigin(),
                review.getRolloutRevision(),
                pinned(rows, versionsOf(workspaceId, rows)),
                invocations(review),
                eventId,
                eventId == null
                        ? null
                        : itemRows.event(workspaceId, review.getItemId(), eventId)
                                .evidenceExpiresAt());
    }

    private List<WorkflowInvocation> invocations(Review review) {
        var stored = review.getChecks().path(Review.INVOCATIONS);
        return stored.isMissingNode() ? List.of() : json.convertValue(stored, INVOCATIONS);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<KindAndOrigin> kindAndOrigin(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> new KindAndOrigin(review.getKind(), review.getOrigin()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<PinnedPractice>> findPinned(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        var found = reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds);
        // find finds a review only while its work is active.
        var active = items.findAll(
                        workspaceId,
                        found.stream().map(Review::getItemId).distinct().toList())
                .keySet();
        var shown = found.stream()
                .filter(review -> active.contains(review.getItemId()))
                .map(Review::getId)
                .toList();
        if (shown.isEmpty()) return Map.of();
        var rows = assignments.findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(workspaceId, shown);
        var versionById = versionsOf(workspaceId, rows);
        var byReview = rows.stream().collect(Collectors.groupingBy(ReviewPractice::getReviewId));
        Map<UUID, List<PinnedPractice>> pinned = new HashMap<>();
        shown.forEach(id -> pinned.put(id, pinned(byReview.getOrDefault(id, List.of()), versionById)));
        return pinned;
    }

    String scanItemKind(long workspaceId, ReviewPractice practice) {
        var pin = PracticeVersionFacts.pinned(
                versionsOf(workspaceId, List.of(practice)), practice.getPracticeId(), practice.getPracticeVersionId());
        if (pin == null) throw new IllegalArgumentException("The selected practice version is unavailable.");
        return pin.definition().path("scan").path("itemKind").asString("");
    }

    private Map<Long, PracticeVersionFacts> versionsOf(long workspaceId, List<ReviewPractice> rows) {
        var ids = rows.stream()
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return practices.versions(workspaceId, ids);
    }

    /** A review's executable assignments: a pinned version of the same practice and a recorded method. */
    private List<PinnedPractice> pinned(List<ReviewPractice> rows, Map<Long, PracticeVersionFacts> versionById) {
        var pinned = new ArrayList<PinnedPractice>();
        for (var assignment : rows) {
            var v = PracticeVersionFacts.pinned(
                    versionById, assignment.getPracticeId(), assignment.getPracticeVersionId());
            if (v != null && assignment.getMethod() != null) {
                pinned.add(new PinnedPractice(
                        assignment.getPracticeId(),
                        v.id(),
                        json.convertValue(v.definition(), PracticeDefinition.class),
                        v.reviewDigest(),
                        assignment.getMethod(),
                        assignment.getLevel()));
            }
        }
        return List.copyOf(pinned);
    }
}
