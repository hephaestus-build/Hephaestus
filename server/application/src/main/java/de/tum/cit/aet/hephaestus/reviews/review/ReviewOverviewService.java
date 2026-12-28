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
     * Busiest by readable reviews. Only result counts affect the order: feedback can be withheld.
     * The name and slug break ties because the practice query has no order.
     */
    private static final Comparator<RankedRow> PRACTICE_ORDER = Comparator.comparingInt(RankedRow::reviews)
            .reversed()
            .thenComparing(ranked -> ranked.row().practiceName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(ranked -> ranked.row().practiceSlug());

    private final ReviewOverviewRepository counts;
    private final ReviewPracticeQueries practices;
    private final Clock clock;
    private final TeamContentReader teamContent;

    public TimeRange allTime(long ws, long reader, @Nullable Instant to) {
        var now = clock.instant();
        var end = to == null || to.isAfter(now) ? now : to;
        var first = counts.first(ws, reader, teamContent.read(ws).teamsParameter());
        return new TimeRange(first.filter(t -> t.isBefore(end)).orElse(end), end);
    }

    /** The counts over the whole UTC days of {@code requested}, with the buckets in UTC (ADR 0125 decision 14). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewOverviewDTO overview(long ws, long reader, TimeRange requested) {
        var buckets = TimeBuckets.of(requested.utcDays(), ZoneOffset.UTC);
        var range = buckets.range();
        // Run totals count the rows that All reviews shows, including a hidden review on its UTC day.
        // Results count only what this admin may read in Results. Feedback keeps its disclosure floor.
        var content = teamContent.read(ws);
        var outcomes = counts.outcomes(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var feedback = counts.feedback(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var incorrect = counts.incorrect(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var cells = counts.cellReviews(
                ws, range.from(), range.to(), content.teamsParameter(), content.endedReviewsParameter());
        var status = counts.statuses(ws, reader, range.from(), range.to(), content.teamsParameter()).stream()
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.StatusCount::getStatus,
                        ReviewOverviewRepository.StatusCount::getCount));
        var groupedBuckets = counts
                .buckets(
                        ws,
                        reader,
                        range.from(),
                        range.to(),
                        buckets.epochSeconds(),
                        content.teamsParameter(),
                        content.endedReviewsParameter())
                .stream()
                .collect(Collectors.toMap(ReviewOverviewRepository.BucketCount::getBucket, b -> b));
        boolean withheldFeedbackBucket =
                groupedBuckets.values().stream().anyMatch(b -> ReviewFloor.withholds(b.getFeedbackReviews()));

        var withheldStates = feedback.stream()
                .filter(row -> ReviewFloor.withholds(row.getReviews()))
                .map(ReviewOverviewRepository.FeedbackCount::getState)
                .collect(Collectors.toSet());
        var timeline = IntStream.range(0, buckets.starts().size())
                .mapToObj(i -> bucket(buckets.starts().get(i), groupedBuckets.get(i + 1), !withheldStates.isEmpty()))
                .toList();
        var reviewsByPractice = reviewsByPractice(cells, "PRACTICE");
        var feedbackByPractice = reviewsByPractice(cells, "PRACTICE_FEEDBACK");
        var byPractice = practices.inUse(ws).stream()
                .filter(p -> reviewsByPractice.containsKey(p.id()) || feedbackByPractice.containsKey(p.id()))
                .map(p -> {
                    var g = p.group();
                    int rowReviews = reviewsByPractice.getOrDefault(p.id(), 0);
                    var row = new ReviewPracticeCountsDTO(
                            p.slug(),
                            Objects.requireNonNull(p.current().name()),
                            g == null ? null : new GroupRefDTO(g.slug(), g.name(), g.icon(), g.color()),
                            outcomes(outcomes, p.id()),
                            marked(incorrect, p.id()),
                            withheldFeedbackBucket
                                    ? null
                                    : feedback(feedback, p.id(), feedbackByPractice.getOrDefault(p.id(), 0), Set.of()));
                    return new RankedRow(row, rowReviews);
                })
                .sorted(PRACTICE_ORDER)
                .map(RankedRow::row)
                .toList();
        return new ReviewOverviewDTO(
                range.from(),
                range.to(),
                TimeBucketSize.valueOf(buckets.size().name()),
                statuses(status),
                outcomes(outcomes, null),
                marked(incorrect, null),
                withheldFeedbackBucket
                        ? null
                        : feedback(feedback, null, cellReviews(cells, "FEEDBACK"), withheldStates),
                timeline,
                byPractice,
                counts.workKinds(ws, reader, range.from(), range.to(), content.teamsParameter()).stream()
                        .collect(Collectors.toMap(
                                ReviewOverviewRepository.WorkKindCount::getKind,
                                ReviewOverviewRepository.WorkKindCount::getCount)));
    }

    private record RankedRow(ReviewPracticeCountsDTO row, int reviews) {}

    private static Map<Long, Integer> reviewsByPractice(List<ReviewOverviewRepository.CellReviews> cells, String cell) {
        return cells.stream()
                .filter(row -> row.getCell().equals(cell))
                .collect(Collectors.toMap(
                        row -> Objects.requireNonNull(row.getPracticeId()),
                        ReviewOverviewRepository.CellReviews::getReviews));
    }

    private static int cellReviews(List<ReviewOverviewRepository.CellReviews> cells, String name) {
        return cells.stream()
                .filter(cell -> cell.getCell().equals(name))
                .mapToInt(ReviewOverviewRepository.CellReviews::getReviews)
                .sum();
    }

    private static ReviewStatusCountsDTO statuses(Map<ReviewStatus, Integer> counted) {
        return new ReviewStatusCountsDTO(
                counted.getOrDefault(ReviewStatus.QUEUED, 0),
                counted.getOrDefault(ReviewStatus.RUNNING, 0),
                counted.getOrDefault(ReviewStatus.COMPLETE, 0),
                counted.getOrDefault(ReviewStatus.PARTIAL, 0),
                counted.getOrDefault(ReviewStatus.FAILED, 0),
                counted.getOrDefault(ReviewStatus.CANCELLED, 0));
    }

    private static ReviewBucketDTO bucket(
            Instant start, ReviewOverviewRepository.@Nullable BucketCount bucket, boolean withheldFeedback) {
        if (bucket == null) {
            return new ReviewBucketDTO(start, 0, 0, 0);
        }
        Integer feedback = null;
        if (!ReviewFloor.withholds(bucket.getCellReviews()) && (bucket.getFeedback() == 0 || !withheldFeedback)) {
            feedback = ReviewFloor.shown(bucket.getFeedback(), bucket.getFeedbackReviews());
        }
        return new ReviewBucketDTO(start, bucket.getReviews(), bucket.getResults(), feedback);
    }

    private static ReviewOverviewResultCountsDTO outcomes(
            List<ReviewOverviewRepository.OutcomeCount> rows, @Nullable Long practice) {
        var counts = rows.stream()
                .filter(row -> Objects.equals(row.getPracticeId(), practice))
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.OutcomeCount::getOutcome,
                        ReviewOverviewRepository.OutcomeCount::getCount));
        Function<ResultOutcome, Integer> shown = outcome -> counts.getOrDefault(outcome, 0);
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

    private static int marked(List<ReviewOverviewRepository.MarkedCount> rows, @Nullable Long practice) {
        return rows.stream()
                .filter(row -> Objects.equals(row.getPracticeId(), practice))
                .mapToInt(ReviewOverviewRepository.MarkedCount::getCount)
                .findFirst()
                .orElse(0);
    }
}
