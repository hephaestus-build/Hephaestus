package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewAssignmentQueryService implements ReviewAssignmentQuery {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository items;
    private final LearningEntries learning;
    private final ProductItemQuery itemQuery;
    private final TrialGate gate;
    private final AccountMembershipQuery memberships;
    private final CheckSourceAuthorization sourceAccess;

    @Override
    public List<ReviewAssignmentSnapshot> executable(long workspaceId, UUID reviewId, long itemId) {
        var practiceIds = items.executablePracticeIds(workspaceId, reviewId, itemId);
        var available = findForItem(workspaceId, reviewId, itemId, practiceIds);
        return practiceIds.stream()
                .filter(available::containsKey)
                .map(available::get)
                .toList();
    }

    @Override
    public List<Long> people(long workspaceId, UUID reviewId) {
        return items.people(workspaceId, reviewId);
    }

    @Override
    public Optional<ReviewAssignmentSnapshot> find(long workspaceId, ReviewAssignmentId id) {
        return Optional.ofNullable(findForItem(workspaceId, id.reviewId(), id.itemId(), List.of(id.practiceId()))
                .get(id.practiceId()));
    }

    @Override
    public Map<Long, ReviewAssignmentSnapshot> findForItem(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId);
        var ref = itemQuery.find(workspaceId, itemId);
        if (review.isEmpty() || ref.isEmpty()) return Map.of();
        var parent = review.orElseThrow();
        var item = ref.orElseThrow();
        if (parent.getKind() != ReviewKind.TRIAL || parent.getItemId() != itemId) return Map.of();
        var pinned = assignments.findByWorkspaceIdAndReviewIdAndPracticeIdIn(workspaceId, reviewId, practiceIds);
        var pins = pinned.stream().collect(Collectors.toMap(ReviewPractice::getPracticeId, Function.identity()));
        var versionIds = pinned.stream()
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (versionIds.isEmpty()) return Map.of();
        var people = holders(workspaceId, List.of(reviewId));
        var byVersion = learning.versions(workspaceId, versionIds);
        Map<Long, ReviewAssignmentSnapshot> check = new HashMap<>();
        for (var member : items.findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(
                workspaceId, reviewId, itemId, practiceIds)) {
            long practiceId = member.getPracticeId();
            var pin = pins.get(practiceId);
            if (pin == null || pin.getPracticeVersionId() == null) continue;
            var version = byVersion.get(pin.getPracticeVersionId());
            if (version == null || version.type() != LearningType.PRACTICE || version.entryId() != practiceId) continue;
            snapshot(
                            new ReviewAssignmentId(reviewId, practiceId, itemId),
                            parent,
                            pin,
                            member,
                            version,
                            item,
                            people.getOrDefault(new Key(reviewId, practiceId), List.of()))
                    .ifPresent(value -> check.put(practiceId, value));
        }
        return Map.copyOf(check);
    }

    private Optional<ReviewAssignmentSnapshot> snapshot(
            ReviewAssignmentId id,
            Review parent,
            ReviewPractice pinned,
            ReviewItem member,
            LearningEntries.Version version,
            ItemRef ref,
            List<Long> people) {
        var method = pinned.getMethod();
        String itemVersion = member.getItemVersion();
        if (method == null
                || itemVersion == null
                || parent.getItemId() != id.itemId()
                || ref.workspaceId() != parent.getWorkspaceId()
                || ref.itemId() != id.itemId()) return Optional.empty();
        long workflow = parent.getChecks().path("trialWorkflowVersion").asLong(-1);
        if (workflow <= 0) return Optional.empty();
        var questions = gate.select(parent.getWorkspaceId(), ref.kind(), version.id(), workflow, null)
                .questions();
        if (questions.about() != pinned.getAbout() || (questions.about() != null && people.isEmpty()))
            return Optional.empty();
        return Optional.of(new ReviewAssignmentSnapshot(
                id,
                ref,
                new ItemVersion(itemVersion, parent.getBaseVersion()),
                people,
                version.key(),
                new PinnedPractice(id.practiceId(), version.id(), version.name(), questions, method)));
    }

    /**
     * Reads the asked reviews and the rows of exactly the asked pairs, in one scoped query each. A pair is answered only
     * where its review has a row for its item.
     */
    @Override
    public Map<ReviewedItem, Recorded> recorded(long workspaceId, long developerId, Collection<ReviewedItem> reviewed) {
        return recorded(workspaceId, developerId, reviewed, false);
    }

    @Override
    public Map<ReviewedItem, Recorded> recordedForDeveloper(
            long workspaceId, long developerId, Collection<ReviewedItem> reviewed) {
        if (reviewed.isEmpty() || !memberships.isActiveVisibleMember(workspaceId, developerId)) return Map.of();
        return recorded(workspaceId, developerId, reviewed, true);
    }

    private Map<ReviewedItem, Recorded> recorded(
            long workspaceId, long developerId, Collection<ReviewedItem> reviewed, boolean requireReadableOwner) {
        if (reviewed.isEmpty()) return Map.of();
        var asked = List.copyOf(Set.copyOf(reviewed));
        Map<UUID, Review> parents = reviews
                .findByWorkspaceIdAndIdIn(
                        workspaceId, asked.stream().map(ReviewedItem::reviewId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(Review::getId, Function.identity()));
        Map<ReviewedItem, List<ReviewItem>> rows = items
                .findByWorkspaceIdAndReviewedItems(
                        workspaceId,
                        asked.stream().map(ReviewedItem::reviewId).toArray(UUID[]::new),
                        asked.stream().map(ReviewedItem::itemId).toArray(Long[]::new))
                .stream()
                .collect(Collectors.groupingBy(row -> new ReviewedItem(row.getReviewId(), row.getItemId())));
        var people = holders(workspaceId, parents.keySet());
        var recorded = new HashMap<ReviewedItem, Recorded>();
        var permitted = new HashMap<Long, Boolean>();
        for (var key : asked) {
            var review = parents.get(key.reviewId());
            var members = rows.get(key);
            if (review == null || members == null) continue;
            var own = members.stream()
                    .filter(row -> people.getOrDefault(new Key(key.reviewId(), row.getPracticeId()), List.of())
                            .contains(developerId))
                    .toList();
            if (requireReadableOwner
                    && (review.getKind() != ReviewKind.ITEM
                            || own.isEmpty()
                            || !permitted.computeIfAbsent(
                                    key.itemId(),
                                    id -> sourceAccess.permitsItem(
                                            workspaceId, id, SourceUsePurpose.CONVERSATIONAL_MENTORING)))) continue;
            recorded.put(
                    key,
                    new Recorded(
                            review.getStatus(),
                            review.getStopReason(),
                            review.getKind() == ReviewKind.ITEM ? counts(own) : null));
        }
        return Map.copyOf(recorded);
    }

    private record Key(UUID review, long practice) {}

    private Map<Key, List<Long>> holders(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return items.holders(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(
                        h -> new Key(h.getReviewId(), h.getPracticeId()),
                        Collectors.mapping(ReviewItemRepository.Holder::getAccountId, Collectors.toList())));
    }

    private static @Nullable AssignmentCounts counts(List<ReviewItem> rows) {
        long judged = 0;
        long withheld = 0;
        long pending = 0;
        for (var row : rows) {
            switch (row.getState()) {
                case JUDGED -> judged++;
                case WITHHELD -> withheld++;
                case LISTED -> pending++;
                case TRIED -> {}
            }
        }
        long total = judged + withheld + pending;
        return total == 0 ? null : new AssignmentCounts(total, judged, withheld, pending);
    }
}
