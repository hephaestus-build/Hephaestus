package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final ReviewContentStates contentStates;
    private final TeamReaders readers;

    @Transactional(readOnly = true)
    public ReviewQueueTotals totals(long workspaceId, long readerAccountId) {
        var asOf = clock.instant();
        var all = runtime.queue(workspaceId, asOf, 0, reviews.findActiveIds(workspaceId));
        var readable = runtime.queue(workspaceId, asOf, 0, readableActiveIds(workspaceId, readerAccountId));
        return new ReviewQueueTotals(all, readable.oldestWaitingSince());
    }

    @Transactional(readOnly = true)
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
        var states = contentStates.forReader(
                workspaceId,
                reviews.findByWorkspaceIdAndIdIn(
                        workspaceId,
                        snapshot.head().stream().map(job -> job.reviewId()).collect(Collectors.toSet())));
        var head = snapshot.head().stream()
                .map(job -> {
                    // A job whose review row is gone names no work.
                    var state = states.getOrDefault(job.reviewId(), ReviewContentState.HIDDEN);
                    var item = Objects.requireNonNull(items.get(job.itemId()));
                    return new ReviewQueueItemDTO(
                            job.jobId(),
                            job.reviewId(),
                            job.status(),
                            job.heldForBudget(),
                            state == ReviewContentState.SHOWN ? item : ReviewContentStates.withheld(item, false),
                            job.since(),
                            state == ReviewContentState.UNAVAILABLE ? null : progress.get(job.reviewId()));
                })
                .toList();
        return new ReviewQueueDTO(
                snapshot.asOf(),
                snapshot.running(),
                snapshot.waiting(),
                snapshot.oldestWaitingSince(),
                snapshot.heldForBudget(),
                head,
                snapshot.finishedLastHour(),
                snapshot.finishedLastDay(),
                snapshot.finishedLastDay() / 24.0);
    }

    private Set<UUID> readableActiveIds(long workspaceId, long readerAccountId) {
        return reviews.findReadableActiveIds(
                workspaceId, TeamReaders.parameter(readers.readableTeams(workspaceId)), readerAccountId);
    }
}
