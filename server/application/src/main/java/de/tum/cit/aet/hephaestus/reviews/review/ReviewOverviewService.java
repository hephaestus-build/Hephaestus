package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeBuckets;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewBucketDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewStatusCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.TimeBucketSize;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewOverviewService {
    /**
     * The shown rows busiest first, which the Practice reviews table shows as "Busiest first", then the
     * withheld rows. The name and slug break ties: the practice query has no order, so two reads of the
     * same figures must not depend on where the database finds each row.
     */
    private static final Comparator<RankedRow> PRACTICE_ORDER = Comparator.comparing(RankedRow::withheld)
            .thenComparing(Comparator.comparingInt(RankedRow::reviews).reversed())
            .thenComparing(ranked -> ranked.row().practiceName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(ranked -> ranked.row().practiceSlug());

    private final ReviewOverviewRepository counts;
    private final ReviewPracticeQueries practices;
    private final Clock clock;
    private final TeamContentReader teamContent;

    public TimeRange allTime(long ws, @Nullable Instant to) {
        var now = clock.instant();
        var end = to == null || to.isAfter(now) ? now : to;
        var first = counts.first(ws, teamContent.read(ws).teamsParameter());
        return new TimeRange(first.filter(t -> t.isBefore(end)).orElse(end), end);
    }

    @Transactional(readOnly = true)
    public ReviewOverviewRepository.RecentReviews recent(long workspaceId, Instant from, Instant to) {
        return counts.recent(
                workspaceId, from, to, teamContent.read(workspaceId).teamsParameter());
    }

    /** The counts over the whole UTC days of {@code requested}, with the buckets in UTC (ADR 0125 decision 14). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewOverviewDTO overview(long ws, TimeRange requested) {
        var buckets = TimeBuckets.of(requested.utcDays(), ZoneOffset.UTC);
        var range = buckets.range();
        // Run totals cover the workspace, and count a hidden review on its UTC day. Outcome and feedback counts follow
        // the reader's team memberships. Outcome and practice counts leave out personal reviews.
        var content = teamContent.read(ws);
        var outcomes = counts.outcomes(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var feedback = counts.feedback(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var incorrect = counts.incorrect(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var cells = counts.cellReviews(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var status = counts.statuses(ws, range.from(), range.to(), content.teamsParameter()).stream()
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.StatusCount::getStatus,
                        ReviewOverviewRepository.StatusCount::getCount));
        var groupedBuckets = counts
                .buckets(
                        ws,
                        range.from(),
                        range.to(),
                        buckets.epochSeconds(),
                        content.teamsParameter(),
                        content.endedReviewsParameter())
                .stream()
                .collect(Collectors.toMap(ReviewOverviewRepository.BucketCount::getBucket, b -> b));
        boolean withheldReviewBucket =
                groupedBuckets.values().stream().anyMatch(b -> ReviewFloor.withholds(b.getReviews()));
        boolean withheldResultBucket =
                groupedBuckets.values().stream().anyMatch(b -> ReviewFloor.withholds(b.getResultReviews()));
        boolean withheldFeedbackBucket =
                groupedBuckets.values().stream().anyMatch(b -> ReviewFloor.withholds(b.getFeedbackReviews()));

        // The range's breakdowns and the bucket series can give the same total. Also, a range outcome
        // or delivery state can give away a withheld count of one practice. Look at all the parts
        // from the same database snapshot before deciding which totals to return.
        boolean withheldStatus = status.entrySet().stream()
                .anyMatch(entry -> entry.getKey().isTerminal() && ReviewFloor.withholds(entry.getValue()));
        var withheldOutcomes = outcomes.stream()
                .filter(row -> ReviewFloor.withholds(row.getReviews()))
                .map(ReviewOverviewRepository.OutcomeCount::getOutcome)
                .collect(Collectors.toSet());
        var withheldStates = feedback.stream()
                .filter(row -> ReviewFloor.withholds(row.getReviews()))
                .map(ReviewOverviewRepository.FeedbackCount::getState)
                .collect(Collectors.toSet());
        boolean withheldMarked = incorrect.stream().anyMatch(row -> ReviewFloor.withholds(row.getReviews()));
        // Marked observations are part of the outcome totals. Withhold the containing breakdowns
        // and bucket totals so they cannot be used to calculate a small unmarked remainder.
        var withheldObservationRemainders = incorrect.stream()
                .filter(row -> row.getCount() > 0 && ReviewFloor.withholds(row.getUnmarkedReviews()))
                .map(ReviewOverviewRepository.MarkedCount::getPracticeId)
                .collect(Collectors.toCollection(HashSet::new));
        boolean withheldObservationTotals = !withheldObservationRemainders.isEmpty();
        var withheldBreakdowns = new WithheldBreakdowns(
                withheldStatus,
                !withheldOutcomes.isEmpty() || withheldMarked || withheldObservationTotals,
                !withheldStates.isEmpty());
        var timeline = IntStream.range(0, buckets.starts().size())
                .mapToObj(i -> bucket(buckets.starts().get(i), groupedBuckets.get(i + 1), withheldBreakdowns))
                .toList();
        var reviewsByPractice = cells.stream()
                .filter(cell -> cell.getPracticeId() != null)
                .collect(Collectors.toMap(
                        cell -> Objects.requireNonNull(cell.getPracticeId()),
                        ReviewOverviewRepository.CellReviews::getReviews));
        var byPractice = practices.inUse(ws).stream()
                .filter(p -> reviewsByPractice.containsKey(p.id()))
                .map(p -> {
                    var g = p.group();
                    int rowReviews = reviewsByPractice.getOrDefault(p.id(), 0);
                    var row = new ReviewPracticeCountsDTO(
                            p.slug(),
                            Objects.requireNonNull(p.current().name()),
                            g == null ? null : new GroupRefDTO(g.slug(), g.name(), g.icon(), g.color()),
                            withheldResultBucket || withheldObservationRemainders.contains(p.id())
                                    ? null
                                    : outcomes(outcomes, p.id(), rowReviews, Set.of()),
                            withheldResultBucket ? null : marked(incorrect, p.id(), rowReviews),
                            withheldFeedbackBucket ? null : feedback(feedback, p.id(), rowReviews, Set.of()));
                    boolean withheld = row.results() == null && row.feedback() == null;
                    return new RankedRow(row, withheld, withheld ? 0 : rowReviews);
                })
                .sorted(PRACTICE_ORDER)
                .map(RankedRow::row)
                .toList();
        int resultReviews = cellReviews(cells, "RESULTS");
        return new ReviewOverviewDTO(
                range.from(),
                range.to(),
                TimeBucketSize.valueOf(buckets.size().name()),
                statuses(status, withheldReviewBucket),
                withheldResultBucket || withheldObservationTotals
                        ? null
                        : outcomes(outcomes, null, resultReviews, withheldOutcomes),
                withheldResultBucket || withheldMarked ? null : marked(incorrect, null, resultReviews),
                withheldFeedbackBucket
                        ? null
                        : feedback(feedback, null, cellReviews(cells, "FEEDBACK"), withheldStates),
                timeline,
                byPractice,
                withheldReviewBucket || withheldStatus ? Map.of() : workKinds(ws, range, content.teamsParameter()));
    }

    private Map<String, Integer> workKinds(long ws, TimeRange range, String readableTeams) {
        var countsByKind = counts.workKinds(ws, range.from(), range.to(), readableTeams);
        if (countsByKind.stream().anyMatch(row -> ReviewFloor.withholds(row.getCount()))) {
            return Map.of();
        }
        return countsByKind.stream()
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.WorkKindCount::getKind,
                        ReviewOverviewRepository.WorkKindCount::getCount));
    }

    /**
     * A practice row with what orders it. A withheld row ranks with no reviews, so its place gives away
     * none of its counts.
     */
    private record RankedRow(ReviewPracticeCountsDTO row, boolean withheld, int reviews) {}

    private static int cellReviews(List<ReviewOverviewRepository.CellReviews> cells, String name) {
        return cells.stream()
                .filter(cell -> cell.getCell().equals(name))
                .mapToInt(ReviewOverviewRepository.CellReviews::getReviews)
                .sum();
    }

    private static ReviewStatusCountsDTO statuses(Map<ReviewStatus, Integer> counted, boolean withheldBucket) {
        Function<ReviewStatus, @Nullable Integer> shown = status -> {
            int count = counted.getOrDefault(status, 0);
            return withheldBucket ? null : ReviewFloor.shown(count, count);
        };
        return new ReviewStatusCountsDTO(
                counted.getOrDefault(ReviewStatus.QUEUED, 0),
                counted.getOrDefault(ReviewStatus.RUNNING, 0),
                shown.apply(ReviewStatus.COMPLETE),
                shown.apply(ReviewStatus.PARTIAL),
                shown.apply(ReviewStatus.FAILED),
                shown.apply(ReviewStatus.CANCELLED));
    }

    private static ReviewBucketDTO bucket(
            Instant start, ReviewOverviewRepository.@Nullable BucketCount b, WithheldBreakdowns withheld) {
        if (b == null) {
            return new ReviewBucketDTO(start, 0, 0, 0);
        }
        if (ReviewFloor.withholds(b.getCellReviews())) {
            return new ReviewBucketDTO(start, null, null, null);
        }
        return new ReviewBucketDTO(
                start,
                bucketTotal(b.getReviews(), b.getReviews(), withheld.reviews()),
                bucketTotal(b.getResults(), b.getResultReviews(), withheld.results()),
                bucketTotal(b.getFeedback(), b.getFeedbackReviews(), withheld.feedback()));
    }

    private record WithheldBreakdowns(boolean reviews, boolean results, boolean feedback) {}

    private static @Nullable Integer bucketTotal(int count, int reviews, boolean withheldPart) {
        return count != 0 && withheldPart ? null : ReviewFloor.shown(count, reviews);
    }

    private static @Nullable ReviewOverviewResultCountsDTO outcomes(
            List<ReviewOverviewRepository.OutcomeCount> rows,
            @Nullable Long practice,
            int cellReviews,
            Set<ResultOutcome> withheldOutcomes) {
        if (ReviewFloor.withholds(cellReviews)) {
            return null;
        }
        var c = rows.stream()
                .filter(r -> Objects.equals(r.getPracticeId(), practice))
                .collect(Collectors.toMap(ReviewOverviewRepository.OutcomeCount::getOutcome, r -> r));
        Function<ResultOutcome, @Nullable Integer> shown = outcome -> {
            if (withheldOutcomes.contains(outcome)) return null;
            var row = c.get(outcome);
            return ReviewFloor.shown(row == null ? 0 : row.getCount(), row == null ? 0 : row.getReviews());
        };
        return new ReviewOverviewResultCountsDTO(
                shown.apply(ResultOutcome.MET),
                shown.apply(ResultOutcome.NOT_MET),
                shown.apply(ResultOutcome.DOES_NOT_APPLY),
                shown.apply(ResultOutcome.COULD_NOT_DETERMINE));
    }

    private static @Nullable ReviewOverviewFeedbackCountsDTO feedback(
            List<ReviewOverviewRepository.FeedbackCount> rows,
            @Nullable Long practice,
            int cellReviews,
            Set<FeedbackState> withheldStates) {
        if (ReviewFloor.withholds(cellReviews)) {
            return null;
        }
        var c = rows.stream()
                .filter(r -> Objects.equals(r.getPracticeId(), practice))
                .collect(Collectors.toMap(ReviewOverviewRepository.FeedbackCount::getState, r -> r));
        Function<FeedbackState, @Nullable Integer> shown = state -> {
            if (withheldStates.contains(state)) return null;
            var row = c.get(state);
            return ReviewFloor.shown(row == null ? 0 : row.getCount(), row == null ? 0 : row.getReviews());
        };
        return new ReviewOverviewFeedbackCountsDTO(
                shown.apply(FeedbackState.READY),
                shown.apply(FeedbackState.DELIVERED),
                shown.apply(FeedbackState.UNCONFIRMED),
                shown.apply(FeedbackState.WITHHELD),
                shown.apply(FeedbackState.REJECTED),
                shown.apply(FeedbackState.REPLACED),
                shown.apply(FeedbackState.FAILED));
    }

    private static @Nullable Integer marked(
            List<ReviewOverviewRepository.MarkedCount> rows, @Nullable Long practice, int cellReviews) {
        if (ReviewFloor.withholds(cellReviews)) {
            return null;
        }
        var row = rows.stream()
                .filter(r -> Objects.equals(r.getPracticeId(), practice))
                .findFirst();
        return ReviewFloor.shown(
                row.map(ReviewOverviewRepository.MarkedCount::getCount).orElse(0),
                row.map(ReviewOverviewRepository.MarkedCount::getReviews).orElse(0));
    }
}
