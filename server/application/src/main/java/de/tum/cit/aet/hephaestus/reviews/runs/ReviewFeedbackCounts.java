package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
    private final OwnerScope owners;

    public Overview overview(long ws, Instant from, Instant to, Long[] bucketStarts) {
        owners.keepWorkspaceJob(ws);
        return new Overview(
                figures.states(ws, from, to),
                figures.practices(ws, from, to),
                figures.buckets(ws, from, to, bucketStarts));
    }

    public Map<UUID, FirstTimes> firstTimes(long ws, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return figures.firstTimes(ws, reviewIds).stream().collect(Collectors.toMap(FirstTimes::reviewId, row -> row));
    }

    @NamedInterface(name = "review", propagate = false)
    public record Overview(List<StateCount> states, List<PracticeReview> practices, List<BucketReview> buckets) {
        /** The reviews with a check or with feedback of this practice. */
        public int reviewsOf(long practiceId, String practice) {
            return (int) practices.stream()
                    .filter(row -> practice.equals(row.practice()) || Objects.equals(row.practiceId(), practiceId))
                    .map(PracticeReview::reviewId)
                    .distinct()
                    .count();
        }
    }

    /** A null practice is the whole range. A null state counts distinct reviews across all states. */
    @NamedInterface(name = "review", propagate = false)
    public record StateCount(
            @Nullable String practice, @Nullable String state, int pieces, int reviews) {}

    @NamedInterface(name = "review", propagate = false)
    public record PracticeReview(
            @Nullable Long practiceId, @Nullable String practice, UUID reviewId) {}

    /** One row per review with readable feedback in this bucket. The IDs are for distinct counts only. */
    @NamedInterface(name = "review", propagate = false)
    public record BucketReview(int bucket, UUID reviewId, int pieces) {}

    @NamedInterface(name = "review", propagate = false)
    public record FirstTimes(UUID reviewId, Instant postedAt) {}

    public record Tally(UUID owner, int delivered) {}

    @NamedInterface(name = "review", propagate = false)
    public record Counts(
            int ready, int delivered, int unconfirmed, int withheld, int rejected, int replaced, int failed) {}

    public Map<UUID, Counts> byReview(long ws, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return tally(figures.byReview(ws, ids));
    }

    public Map<UUID, Counts> byCheck(long ws, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return tally(figures.byCheck(ws, ids));
    }

    private static Map<UUID, Counts> tally(List<Tally> rows) {
        return rows.stream()
                .collect(Collectors.toMap(Tally::owner, row -> new Counts(0, row.delivered(), 0, 0, 0, 0, 0)));
    }
}
