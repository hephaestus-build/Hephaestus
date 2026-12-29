package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeBucketSize;
import de.tum.cit.aet.hephaestus.platform.time.TimeBuckets;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.review.dto.PracticeActivityDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewBucketDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewStatusCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
     * Busiest by readable reviews. Only result counts affect the order.
     * The name and slug break ties because the practice query has no order.
     */
    private static final Comparator<RankedRow> PRACTICE_ORDER = Comparator.comparingInt(RankedRow::reviews)
            .reversed()
            .thenComparing(ranked -> ranked.row().practiceName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(ranked -> ranked.row().practiceSlug());

    private final ReviewOverviewRepository counts;
    private final ReviewPracticeQueries practices;
    private final FeedbackOfResults feedbackOfResults;
    private final Clock clock;

    public TimeRange allTime(long ws, boolean liveOnly, @Nullable Instant to) {
        var now = clock.instant();
        var end = to == null || to.isAfter(now) ? now : to;
        var first = counts.first(ws, liveOnly);
        return new TimeRange(first.filter(t -> t.isBefore(end)).orElse(end), end);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PracticeActivityDTO activity(long ws, TimeRange requested) {
        var range = requested.utcDays();
        var weeks = counts.weeklyResults(ws, range.from(), range.to()).stream()
                .collect(Collectors.groupingBy(
                        PracticeActivityQueries.Week::getPracticeId,
                        Collectors.mapping(
                                row -> new PracticeActivityDTO.Week(
                                        row.getWeekStart(),
                                        row.getMet(),
                                        row.getNotMet(),
                                        row.getDoesNotApply(),
                                        row.getCouldNotDetermine()),
                                Collectors.toList())));
        var runs = counts.runsByPractice(ws, range.from(), range.to()).stream()
                .collect(Collectors.groupingBy(
                        PracticeActivityQueries.Runs::getPracticeId,
                        Collectors.mapping(
                                row -> {
                                    var cost = row.getCostUsd();
                                    return new PracticeActivityDTO.Runs(
                                            row.getPractices(),
                                            row.getTotal(),
                                            row.getFailed(),
                                            row.getWithheld(),
                                            row.getTimed(),
                                            row.getMedianSeconds(),
                                            cost == null ? null : cost.toPlainString());
                                },
                                Collectors.toList())));
        var answers = counts.answersByPractice(ws, range.from(), range.to()).stream()
                .collect(Collectors.toMap(PracticeActivityQueries.Answers::getPracticeId, Function.identity()));
        var rows = practices.inUse(ws).stream()
                .filter(p -> weeks.containsKey(p.id()) || runs.containsKey(p.id()) || answers.containsKey(p.id()))
                .map(p -> {
                    var answer = answers.get(p.id());
                    return new PracticeActivityDTO.Practice(
                            Long.toString(p.id()),
                            weeks.getOrDefault(p.id(), List.of()),
                            runs.getOrDefault(p.id(), List.of()),
                            answer == null ? 0 : answer.getAnswered(),
                            answer == null ? 0 : answer.getDisagree(),
                            answer == null ? 0 : answer.getDoesNotFit());
                })
                .toList();
        return new PracticeActivityDTO(range.from(), range.to(), rows);
    }

    /** The caller supplies whole UTC days. A hidden review counts at its UTC midnight (ADR 0125 decision 14). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewOverviewDTO overview(long ws, boolean liveOnly, TimeRange range, @Nullable TimeBucketSize bucketSize) {
        var buckets = bucketSize == null
                ? TimeBuckets.of(range, ZoneOffset.UTC)
                : TimeBuckets.of(range, ZoneOffset.UTC, bucketSize);
        // Run totals count the rows that All reviews shows, including a hidden review on its UTC day.
        // Results are counted at recording time. Feedback is counted at creation time.
        var outcomes = counts.outcomes(ws, range.from(), range.to());
        var feedback = counts.feedback(ws, range.from(), range.to());
        var incorrect = counts.incorrect(ws, range.from(), range.to());
        var cells = counts.cellReviews(ws, range.from(), range.to());
        var status = counts.statuses(ws, liveOnly, range.from(), range.to()).stream()
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.StatusCount::getStatus,
                        ReviewOverviewRepository.StatusCount::getCount));
        var inUse = practices.inUse(ws);
        var slugs = inUse.stream().collect(Collectors.toMap(PracticeFacts::id, PracticeFacts::slug));
        var groupedBuckets = counts.buckets(ws, liveOnly, range.from(), range.to(), buckets.epochSeconds()).stream()
                .collect(Collectors.groupingBy(ReviewOverviewRepository.BucketCount::getBucket));
        var timeline = IntStream.range(0, buckets.starts().size())
                .mapToObj(i -> bucket(buckets.starts().get(i), groupedBuckets.getOrDefault(i + 1, List.of()), slugs))
                .toList();
        var reviewsByPractice = reviewsByPractice(cells, "PRACTICE");
        var feedbackByPractice = reviewsByPractice(cells, "PRACTICE_FEEDBACK");
        var byPractice = inUse.stream()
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
                            feedback(feedback, p.id()));
                    return new RankedRow(row, rowReviews);
                })
                .sorted(PRACTICE_ORDER)
                .map(RankedRow::row)
                .toList();
        var stops = counts.stops(ws, liveOnly, range.from(), range.to()).stream()
                .collect(Collectors.groupingBy(
                        ReviewOverviewRepository.StopCount::getStage,
                        Collectors.toMap(
                                row -> "REVIEWS".equals(row.getStage())
                                        ? row.getReason()
                                        : feedbackOfResults.stopReasonForStaff(row.getReason()),
                                ReviewOverviewRepository.StopCount::getAmount,
                                Integer::sum)));
        return new ReviewOverviewDTO(
                range.from(),
                range.to(),
                buckets.size(),
                statuses(status),
                outcomes(outcomes, null),
                marked(incorrect, null),
                feedback(feedback, null),
                timeline,
                byPractice,
                counts.workKinds(ws, liveOnly, range.from(), range.to()).stream()
                        .collect(Collectors.toMap(
                                ReviewOverviewRepository.WorkKindCount::getKind,
                                ReviewOverviewRepository.WorkKindCount::getCount)),
                stops.getOrDefault("REVIEWS", Map.of()),
                stops.getOrDefault("WITHHELD", Map.of()),
                stops.getOrDefault("DELIVERY", Map.of()));
    }

    private record RankedRow(ReviewPracticeCountsDTO row, int reviews) {}

    private static Map<Long, Integer> reviewsByPractice(List<ReviewOverviewRepository.CellReviews> cells, String cell) {
        return cells.stream()
                .filter(row -> row.getCell().equals(cell))
                .collect(Collectors.toMap(
                        row -> Objects.requireNonNull(row.getPracticeId()),
                        ReviewOverviewRepository.CellReviews::getReviews));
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
            Instant start, List<ReviewOverviewRepository.BucketCount> rows, Map<Long, String> slugs) {
        if (rows.isEmpty()) return new ReviewBucketDTO(start, 0, 0, 0, null);
        var reviews = new HashMap<String, Integer>();
        var kinds = new HashMap<String, Integer>();
        var results = new HashMap<String, Integer>();
        var resultsByPractice = new HashMap<String, Map<String, Integer>>();
        var feedback = new HashMap<String, Integer>();
        for (var row : rows) {
            switch (row.getKind()) {
                case "REVIEW" -> {
                    reviews.merge(row.getState(), row.getAmount(), Integer::sum);
                    kinds.merge(Objects.requireNonNull(row.getWorkKind()), row.getAmount(), Integer::sum);
                }
                case "RESULT" -> {
                    results.merge(row.getState(), row.getAmount(), Integer::sum);
                    var slug = slugs.get(Objects.requireNonNull(row.getPracticeId()));
                    if (slug != null) {
                        resultsByPractice
                                .computeIfAbsent(slug, key -> new HashMap<>())
                                .put(row.getState(), row.getAmount());
                    }
                }
                case "FEEDBACK" -> feedback.put(row.getState(), row.getAmount());
                default -> throw new IllegalStateException("Unknown activity kind");
            }
        }
        return new ReviewBucketDTO(
                start,
                total(reviews),
                total(results),
                total(feedback),
                new ReviewBucketDTO.Breakdown(reviews, kinds, results, resultsByPractice, feedback));
    }

    private static int total(Map<String, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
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

    private static ReviewOverviewFeedbackCountsDTO feedback(
            List<ReviewOverviewRepository.FeedbackCount> rows, @Nullable Long practice) {
        var counts = rows.stream()
                .filter(row -> Objects.equals(row.getPracticeId(), practice))
                .collect(Collectors.toMap(
                        ReviewOverviewRepository.FeedbackCount::getState,
                        ReviewOverviewRepository.FeedbackCount::getCount));
        Function<FeedbackState, Integer> shown = state -> counts.getOrDefault(state, 0);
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
