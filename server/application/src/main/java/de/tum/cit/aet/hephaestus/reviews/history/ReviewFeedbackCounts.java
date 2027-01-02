package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.SentFeedback;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The feedback counts that the review pages show. */
@NamedInterface(name = "review", propagate = false)
@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
@Transactional(readOnly = true)
public class ReviewFeedbackCounts {
    private final FeedbackFiguresRepository figures;
    private final SentFeedback sent;
    private final OwnerScope owners;

    public Overview overview(long ws, Instant from, Instant to, Long[] bucketStarts) {
        owners.keepWorkspaceJob(ws);
        var comments = sent.comments(ws, from, to);
        var versions = comments.stream()
                .map(SentFeedback.Comment::findingVersion)
                .distinct()
                .toArray(UUID[]::new);
        return new Overview(
                figures.states(ws, versions),
                figures.practices(ws, versions, from, to).stream()
                        .collect(Collectors.toMap(PracticeCount::practice, PracticeCount::reviews)),
                buckets(comments, figures.reviewsOf(ws, versions), bucketStarts));
    }

    private static List<BucketReview> buckets(
            List<SentFeedback.Comment> comments, List<Said> said, Long[] bucketStarts) {
        record Place(int bucket, UUID review) {}
        var reviews = said.stream().collect(Collectors.toMap(Said::version, Said::owner));
        var pieces = new HashMap<Place, Set<UUID>>();
        for (var comment : comments) {
            var review = reviews.get(comment.findingVersion());
            if (review == null) continue;
            int found = Arrays.binarySearch(bucketStarts, comment.at().getEpochSecond());
            // The number of starts that the comment reached.
            int bucket = found < 0 ? -found - 1 : found + 1;
            pieces.computeIfAbsent(new Place(bucket, review), _ -> new HashSet<>())
                    .add(comment.findingVersion());
        }
        return pieces.entrySet().stream()
                .map(one -> new BucketReview(
                        one.getKey().bucket(),
                        one.getKey().review(),
                        one.getValue().size()))
                .toList();
    }

    public Map<UUID, FirstTimes> firstTimes(long ws, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        var versions = figures.ofReviews(ws, reviewIds).stream().collect(Collectors.toMap(Said::version, one -> one));
        if (versions.isEmpty()) return Map.of();
        var first = new HashMap<UUID, FirstTimes>();
        for (var comment : sent.comments(ws, versions.keySet())) {
            var said = Objects.requireNonNull(versions.get(comment.findingVersion()));
            first.merge(
                    said.owner(),
                    new FirstTimes(said.owner(), said.storedAt(), comment.at()),
                    BinaryOperator.minBy(
                            Comparator.comparing(FirstTimes::postedAt).thenComparing(FirstTimes::storedAt)));
        }
        return first;
    }

    @NamedInterface(name = "review", propagate = false)
    public record Overview(
            List<StateCount> states, Map<String, Integer> reviewsByPractice, List<BucketReview> buckets) {}

    /** A null practice is the whole range. A null state counts distinct reviews across all states. */
    @NamedInterface(name = "review", propagate = false)
    public record StateCount(
            @Nullable String practice, @Nullable String state, int pieces, int reviews) {}

    @NamedInterface(name = "review", propagate = false)
    public record PracticeCount(String practice, int reviews) {}

    /** One row per review with readable feedback in this bucket. The IDs are for distinct counts only. */
    @NamedInterface(name = "review", propagate = false)
    public record BucketReview(int bucket, UUID reviewId, int pieces) {}

    /** When the first comment of a review was posted, and when the review had stored the Finding that it tells. */
    @NamedInterface(name = "review", propagate = false)
    public record FirstTimes(UUID reviewId, Instant storedAt, Instant postedAt) {}

    /** A review that said the version of a Finding, or a check that the version explains. */
    public record Said(UUID owner, UUID version, Instant storedAt) {}

    /** How many pieces of feedback of each review reached the work. */
    public Map<UUID, Integer> byReview(long ws, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return delivered(ws, figures.ofReviews(ws, ids));
    }

    public Map<UUID, Integer> byCheck(long ws, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return delivered(ws, figures.ofChecks(ws, ids));
    }

    private Map<UUID, Integer> delivered(long ws, List<Said> said) {
        if (said.isEmpty()) return Map.of();
        var told = sent.comments(ws, said.stream().map(Said::version).collect(Collectors.toSet())).stream()
                .map(SentFeedback.Comment::findingVersion)
                .collect(Collectors.toSet());
        return said.stream()
                .filter(one -> told.contains(one.version()))
                .collect(Collectors.groupingBy(Said::owner, Collectors.summingInt(_ -> 1)));
    }
}
