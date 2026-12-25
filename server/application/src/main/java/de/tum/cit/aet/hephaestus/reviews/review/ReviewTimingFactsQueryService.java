package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.PublicReviewTimes;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFact;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewTimingFactsQueryService implements ReviewTimingFactsQuery {
    private static final int PAGE_SIZE = 1000;
    private final ReviewTimingRepository repository;
    private final TeamContentReader teamContent;
    private final ItemMergeTimeQuery mergeTimes;
    private final PublicReviewTimes publicTimes;

    @Override
    public List<ReviewTimingFact> window(long workspaceId, Instant from, Instant to) {
        if (!from.isBefore(to)) throw new InvalidInputException("Use a nonempty timing range.");
        var output = new ArrayList<ReviewTimingFact>();
        var content = teamContent.read(workspaceId);
        ReviewTimingRepository.CursorRow after = null;
        while (true) {
            var rows = repository.window(
                    workspaceId,
                    from,
                    to,
                    content.teamsParameter(),
                    after == null ? null : after.getCreatedAt(),
                    after == null ? null : after.getId());
            output.addAll(timelines(
                    workspaceId,
                    rows.stream()
                            .map(ReviewTimingRepository.CursorRow::getId)
                            .filter(id -> !content.ended(id))
                            .toList(),
                    content));
            if (rows.size() < ReviewTimingRepository.WINDOW_PAGE) return List.copyOf(output);
            after = rows.getLast();
        }
    }

    @Override
    public ReviewTimingFacts facts(long workspaceId, List<UUID> reviewIds, Instant from, Instant to) {
        if (!from.isBefore(to)) throw new InvalidInputException("Use a nonempty timing range.");
        double asked = 0;
        var askedReviews = new HashSet<UUID>();
        double finishedAsked = 0;
        var finishedAskedReviews = new HashSet<UUID>();
        var afterMerge = new HashSet<UUID>();
        var startedByMerge = new HashSet<UUID>();
        var content = teamContent.read(workspaceId);
        for (var fact : timelines(workspaceId, reviewIds, content)) {
            var delay = asked(fact);
            if (delay != null) {
                if (fact.firstAutomaticPostedAt() != null) {
                    asked += delay;
                    if (delay > 0) askedReviews.add(fact.reviewId());
                }
                if (fact.finished()) {
                    finishedAsked += delay;
                    if (delay > 0) finishedAskedReviews.add(fact.reviewId());
                }
            }
            var completed = fact.completedAt();
            var merged = fact.mergedAt();
            if (fact.finished() && completed != null && merged != null && merged.isBefore(completed)) {
                afterMerge.add(fact.reviewId());
                if (fact.startedByMerge()) startedByMerge.add(fact.reviewId());
            }
        }
        var withheld = repository.withheldAfterMerge(
                workspaceId, from, to, content.teamsParameter(), content.endedReviewsParameter());
        return new ReviewTimingFacts(
                asked,
                askedReviews,
                finishedAsked,
                finishedAskedReviews,
                afterMerge,
                startedByMerge,
                withheld.getPieces(),
                withheld.getReviews());
    }

    @Override
    public List<ReviewTimingFact> timelines(long workspaceId, List<UUID> reviewIds) {
        return timelines(workspaceId, reviewIds, teamContent.read(workspaceId));
    }

    private List<ReviewTimingFact> timelines(long workspaceId, List<UUID> reviewIds, TeamContent content) {
        var ids = reviewIds.stream()
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        var output = new ArrayList<ReviewTimingFact>();
        for (int start = 0; start < ids.size(); start += PAGE_SIZE) {
            var page = repository.timelines(
                    workspaceId,
                    ids.subList(start, Math.min(start + PAGE_SIZE, ids.size())),
                    content.teamsParameter(),
                    content.endedReviewsParameter());
            var accepted = publicTimes.acceptedAt(
                    workspaceId,
                    page.stream().map(ReviewTimingRepository.TimelineRow::getId).toList());
            var rows = page.stream()
                    .map(row -> row(workspaceId, row, accepted.get(row.getId())))
                    .toList();
            var merged = mergeTimes.mergedAt(
                    workspaceId, rows.stream().map(Row::item).distinct().toList());
            for (var row : rows) {
                var fact = row.fact();
                output.add(new ReviewTimingFact(
                        fact.reviewId(),
                        fact.origin(),
                        fact.createdAt(),
                        fact.eventAt(),
                        fact.completedAt(),
                        fact.publicCompletedAt(),
                        fact.firstAutomaticPostedAt(),
                        fact.firstReadAt(),
                        merged.get(row.item().itemId()),
                        fact.finished(),
                        fact.startedByMerge()));
            }
        }
        return List.copyOf(output);
    }

    private static Row row(
            long workspaceId, ReviewTimingRepository.TimelineRow row, @Nullable Instant publicCompletedAt) {
        var completed = row.getCompletedAt();
        return new Row(
                new ItemRef(
                        workspaceId,
                        row.getItemId(),
                        new ItemKind(row.getKind()),
                        row.getSourceId(),
                        row.getParentId(),
                        row.getPath()),
                new ReviewTimingFact(
                        row.getId(),
                        ReviewOrigin.valueOf(row.getOrigin()),
                        row.getCreatedAt(),
                        row.getEventAt(),
                        completed,
                        publicCompletedAt,
                        row.getFirstPostedAt(),
                        row.getFirstReadAt(),
                        null,
                        completed != null
                                && (row.getStatus().equals("COMPLETE")
                                        || row.getStatus().equals("PARTIAL")),
                        row.getStartedByMerge()));
    }

    private static @Nullable Double asked(ReviewTimingFact fact) {
        if (fact.origin() != ReviewOrigin.EVENT) return 0.0;
        var event = fact.eventAt();
        if (event == null) return null;
        var delay = Duration.between(event, fact.createdAt());
        return delay.isNegative() ? 0.0 : delay.getSeconds() + delay.getNano() / 1_000_000_000.0;
    }

    private record Row(ItemRef item, ReviewTimingFact fact) {}
}
