package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** The runs are read in transactions of their own, so no transaction here holds a second connection around them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewQueueService {

    public static final int HEAD_SIZE = 5;
    private final ReviewRuntimeQuery runtime;
    private final ProductReferenceQuery references;
    private final Clock clock;
    private final ReviewProgressService progressService;
    private final ReviewRepository reviews;

    public ReviewQueueTotals totals(long workspaceId, long readerAccountId) {
        var asOf = clock.instant();
        var all = runtime.queue(workspaceId, asOf, 0, reviews.findActiveIds(workspaceId));
        var readable = runtime.queue(workspaceId, asOf, 0, readableActiveIds(workspaceId, readerAccountId));
        return new ReviewQueueTotals(all, readable.oldestWaitingSince());
    }

    public ReviewQueueDTO queue(long workspaceId, long readerAccountId) {
        // The totals measure all jobs. The head and oldest wait use only reviews the reader can see.
        var readable = readableActiveIds(workspaceId, readerAccountId);
        var snapshot = runtime.queue(workspaceId, clock.instant(), HEAD_SIZE, readable);
        var items = references.items(
                workspaceId, snapshot.head().stream().map(job -> job.itemId()).toList());
        var progress = progressService.progress(
                workspaceId,
                snapshot.head().stream()
                        .collect(Collectors.toMap(
                                job -> job.reviewId(),
                                job -> job.status() == ReviewJobStatus.QUEUED
                                        ? ReviewStatus.QUEUED
                                        : ReviewStatus.RUNNING,
                                (first, second) -> first)));
        var shown = reviews
                .findByWorkspaceIdAndIdIn(
                        workspaceId,
                        snapshot.head().stream().map(job -> job.reviewId()).collect(Collectors.toSet()))
                .stream()
                .filter(BoardReviews::shown)
                .map(Review::getId)
                .collect(Collectors.toSet());
        var head = snapshot.head().stream()
                // An item can be erased after its run was read.
                .filter(job -> items.containsKey(job.itemId()))
                .map(job -> {
                    // A job whose review row is gone names no work.
                    var item = Objects.requireNonNull(items.get(job.itemId()));
                    return new ReviewQueueItemDTO(
                            job.jobId(),
                            job.reviewId(),
                            job.status(),
                            shown.contains(job.reviewId()) ? item : ReviewContentStates.withheld(item),
                            job.since(),
                            progress.get(job.reviewId()));
                })
                .toList();
        return new ReviewQueueDTO(
                snapshot.asOf(),
                snapshot.running(),
                snapshot.waiting(),
                snapshot.oldestWaitingSince(),
                head,
                snapshot.finishedLastHour(),
                snapshot.finishedLastDay(),
                snapshot.finishedLastDay() / 24.0);
    }

    private Set<UUID> readableActiveIds(long workspaceId, long readerAccountId) {
        return reviews.findReadableActiveIds(workspaceId, readerAccountId);
    }
}
