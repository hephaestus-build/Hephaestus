package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.Collection;
import java.util.Comparator;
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
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewAssignmentQueryService implements ReviewAssignmentQuery {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository items;
    private final ReviewPracticeQueries practices;
    private final ProductItemQuery itemQuery;
    private final JsonMapper json;
    private final FeedbackModeQuery feedbackModes;
    private final AccountMembershipQuery memberships;
    private final CheckSourceAuthorization sourceAccess;

    @Override
    public List<ReviewAssignmentId> executable(long workspaceId, UUID reviewId, long itemId) {
        var practiceIds = items.executablePracticeIds(workspaceId, reviewId, itemId);
        var modes = feedbackModes.effectiveModes(workspaceId, practiceIds);
        var available = findForItem(workspaceId, reviewId, itemId, practiceIds);
        // The run starts its practices in this order and the model pool grants its oldest session first, so practices
        // whose feedback reaches someone finish before those in feedback mode Off.
        return practiceIds.stream()
                .filter(available::containsKey)
                .sorted(Comparator.comparing(
                        practiceId -> modes.getOrDefault(practiceId, FeedbackMode.OFF) == FeedbackMode.OFF))
                .map(practiceId -> new ReviewAssignmentId(reviewId, practiceId, itemId))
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
        var pinned = assignments.findByWorkspaceIdAndReviewIdAndPracticeIdIn(workspaceId, reviewId, practiceIds);
        var pins = pinned.stream().collect(Collectors.toMap(ReviewPractice::getPracticeId, Function.identity()));
        var versionIds = pinned.stream()
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (versionIds.isEmpty()) return Map.of();
        var people = holders(workspaceId, List.of(reviewId));
        var byVersion = practices.versions(workspaceId, versionIds);
        Map<Long, ReviewAssignmentSnapshot> check = new HashMap<>();
        for (var member : items.findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(
                workspaceId, reviewId, itemId, practiceIds)) {
            long practiceId = member.getPracticeId();
            var pin = pins.get(practiceId);
            if (pin == null) continue;
            var version = PracticeVersionFacts.pinned(byVersion, practiceId, pin.getPracticeVersionId());
            if (version == null) continue;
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
            PracticeVersionFacts version,
            ItemRef ref,
            List<Long> people) {
        var method = pinned.getMethod();
        String itemVersion = member.getItemVersion();
        if (method == null
                || itemVersion == null
                || parent.getItemId() != id.itemId()
                || ref.workspaceId() != parent.getWorkspaceId()
                || ref.itemId() != id.itemId()) return Optional.empty();
        var raw = version.definition();
        if (!raw.has("about")) return Optional.empty();
        var definition = PracticeDefinition.readable(json, raw);
        if (definition == null) return Optional.empty();
        if (definition.about() != null && people.isEmpty()) return Optional.empty();
        return Optional.of(new ReviewAssignmentSnapshot(
                id,
                ref,
                new ItemVersion(itemVersion, parent.getBaseVersion()),
                people,
                version.practiceSlug(),
                new PinnedPractice(id.practiceId(), version.id(), definition, version.reviewDigest(), method)));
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
