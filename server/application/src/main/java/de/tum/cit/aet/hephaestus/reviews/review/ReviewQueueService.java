package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueItemDTO.Operation;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@OwnerScope.StoredOwnerOperation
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
    private final ReviewSummaryQueryService summaries;
    private final ReviewItemRepository assignments;
    private final WorkItems work;
    private final RepositoryReadAccess repositories;
    private final OwnerScope owners;

    @Transactional(readOnly = true)
    public ReviewQueueTotals totals(long workspaceId, long readerAccountId) {
        var asOf = clock.instant();
        var all = runtime.queue(workspaceId, asOf, 0, reviews.findActiveIds(workspaceId));
        var readable = runtime.queue(workspaceId, asOf, 0, readableActiveIds(workspaceId, readerAccountId));
        return new ReviewQueueTotals(all, readable.oldestWaitingSince());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewQueueDTO queue(long workspaceId, long readerAccountId) {
        return queue(workspaceId, readerAccountId, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReviewQueueDTO queue(long workspaceId, long readerAccountId, boolean profile) {
        // The list can name a hidden review on its UTC day. The head and oldest wait carry exact times.
        var readable = readableActiveIds(workspaceId, readerAccountId);
        var snapshot = runtime.queue(workspaceId, clock.instant(), HEAD_SIZE, readable);
        var now = snapshot.asOf();
        var next = profile ? runtime.nextJobs(workspaceId, now, readable, 3) : List.<ReviewQueueJob>of();
        if (profile) owners.ofWorkspaceJob(workspaceId);
        var flow = profile
                ? ReviewFlow.read(
                        reviews,
                        workspaceId,
                        TeamReaders.parameter(readers.readableTeams(workspaceId)),
                        readable.toArray(UUID[]::new),
                        now)
                : null;
        var jobs = Stream.concat(
                        Stream.concat(snapshot.head().stream(), next.stream()),
                        flow == null ? Stream.empty() : flow.jobs().stream())
                .distinct()
                .toList();
        var items = references.items(
                workspaceId, jobs.stream().map(job -> job.itemId()).toList());
        var progress = progressService.progress(
                workspaceId,
                jobs.stream()
                        .collect(Collectors.toMap(
                                job -> job.reviewId(),
                                job -> job.status() == ReviewJobStatus.QUEUED
                                        ? ReviewStatus.QUEUED
                                        : ReviewStatus.RUNNING,
                                (first, second) -> first)));
        var page = reviews.findByWorkspaceIdAndIdIn(
                workspaceId, jobs.stream().map(job -> job.reviewId()).collect(Collectors.toSet()));
        var states = contentStates.forReader(workspaceId, page);
        var trials = page.stream()
                .filter(review -> review.getKind() == ReviewKind.TRIAL)
                .map(review -> review.getId())
                .collect(Collectors.toSet());
        var scm = items.entrySet().stream()
                .filter(entry -> entry.getValue().kind().startsWith("scm."))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        var sources = work.repositorySources(workspaceId, scm);
        var allowed =
                repositories.confirmedForAll(workspaceId, Set.copyOf(sources.values()), () -> List.of(readerAccountId));
        var visible = jobs.stream()
                .filter(job -> states.get(job.reviewId()) == ReviewContentState.SHOWN)
                .filter(job -> !scm.contains(job.itemId())
                        || (sources.containsKey(job.itemId()) && allowed.contains(sources.get(job.itemId()))))
                .map(job -> job.reviewId())
                .collect(Collectors.toSet());
        var people = people(workspaceId, visible);
        var usage = jobs.isEmpty()
                ? Map.<UUID, ReviewRepository.JobUsage>of()
                : reviews
                        .jobUsage(
                                workspaceId,
                                jobs.stream().map(job -> job.jobId()).toList())
                        .stream()
                        .collect(Collectors.toMap(ReviewRepository.JobUsage::getJobId, row -> row));
        var rows = jobs.stream()
                .filter(job -> !scm.contains(job.itemId()) || visible.contains(job.reviewId()))
                .map(job -> {
                    // A job whose review row is gone names no work.
                    var state = states.getOrDefault(job.reviewId(), ReviewContentState.HIDDEN);
                    var item = Objects.requireNonNull(items.get(job.itemId()));
                    var details = usage.get(job.jobId());
                    return new ReviewQueueItemDTO(
                            job.jobId(),
                            job.reviewId(),
                            job.status(),
                            job.heldForBudget(),
                            state == ReviewContentState.SHOWN ? item : ReviewContentStates.withheld(item, false),
                            job.since(),
                            state == ReviewContentState.UNAVAILABLE ? null : progress.get(job.reviewId()),
                            state != ReviewContentState.SHOWN
                                    ? null
                                    : trials.contains(job.reviewId())
                                            ? Operation.CALIBRATION
                                            : job.composing() ? Operation.MENTORING : Operation.REVIEW,
                            people.get(job.reviewId()),
                            job.delayReason(),
                            details == null ? null : details.getAttempt(),
                            details == null ? null : details.getModels(),
                            details == null ? null : details.getTokens());
                })
                .collect(Collectors.toMap(ReviewQueueItemDTO::jobId, row -> row, (first, second) -> first));
        var head = snapshot.head().stream()
                .map(job -> rows.get(job.jobId()))
                .filter(Objects::nonNull)
                .toList();
        Instant oldest = snapshot.oldestWaitingSince();
        ReviewQueueDTO.Profile details = null;
        long waiting = count(workspaceId, readerAccountId, ReviewQueueState.WAITING);
        long held = count(workspaceId, readerAccountId, ReviewQueueState.HELD);
        if (flow != null) {
            var distribution = reviews.queueGroups(
                    workspaceId, readable.toArray(UUID[]::new), now, now.minusSeconds(60), now.minusSeconds(300));
            oldest = distribution.stream()
                    .filter(group -> group.getState().equals("WAITING"))
                    .map(ReviewRepository.QueueGroup::getOldest)
                    .min(Instant::compareTo)
                    .orElse(null);
            var groups = distribution.stream()
                    .map(g -> new ReviewQueueDTO.Group(
                            ReviewQueueState.valueOf(g.getState()),
                            Operation.valueOf(g.getOperation()),
                            g.getAmount(),
                            g.getFresh(),
                            g.getWaiting(),
                            g.getOlder()))
                    .toList();
            details = new ReviewQueueDTO.Profile(
                    flow.pace().getLast().arrived(),
                    flow.pace().getLast().finished(),
                    groups,
                    next.stream()
                            .map(job -> rows.get(job.jobId()))
                            .filter(Objects::nonNull)
                            .toList(),
                    flow.describe(now, oldest, waiting, held, rows));
        }
        return new ReviewQueueDTO(
                snapshot.asOf(),
                count(workspaceId, readerAccountId, ReviewQueueState.RUNNING),
                waiting,
                oldest,
                held,
                head,
                snapshot.finishedLastHour(),
                snapshot.finishedLastDay(),
                snapshot.finishedLastDay() / 24.0,
                details);
    }

    private Map<UUID, List<ReviewPersonDTO>> people(long ws, Set<UUID> visible) {
        if (visible.isEmpty()) return Map.of();
        var rows = assignments.subjects(ws, visible);
        var names = references.developers(
                ws,
                rows.stream()
                        .map(ReviewItemRepository.Subject::getPerson)
                        .distinct()
                        .toList());
        return rows.stream()
                .filter(row -> names.containsKey(row.getPerson()))
                .collect(Collectors.groupingBy(
                        ReviewItemRepository.Subject::getReviewId,
                        Collectors.mapping(
                                row -> Objects.requireNonNull(names.get(row.getPerson())), Collectors.toList())));
    }

    private long count(long workspaceId, long reader, ReviewQueueState queueState) {
        var filter = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, queueState, null);
        return summaries.count(workspaceId, filter, reader);
    }

    private Set<UUID> readableActiveIds(long workspaceId, long readerAccountId) {
        return reviews.findReadableActiveIds(
                workspaceId, TeamReaders.parameter(readers.readableTeams(workspaceId)), readerAccountId);
    }
}
