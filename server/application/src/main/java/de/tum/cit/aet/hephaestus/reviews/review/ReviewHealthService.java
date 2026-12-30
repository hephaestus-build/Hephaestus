package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.DeliveryEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.DispatchHoldEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.FeedbackModeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.QueueBudgetEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.QueueStallEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.RunStallEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.ScopeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewDispatchHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewHoldReason;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewHealthService {
    private static final Duration MINIMUM_STALL_WAIT = Duration.ofMinutes(30);
    private static final Duration QUEUE_TIMING_WINDOW = Duration.ofDays(7);

    private final RunStatistics runs;
    private final ReviewQueueService queue;
    private final ReviewTimingService timing;
    private final ReviewSettingsService settings;
    private final ReviewPracticeQueries practices;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stopped;
    private final ObjectProvider<ReviewDispatchHolds> dispatchHolds;
    private final FeedbackSending sending;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Problem> health(WorkspaceContext context, long readerAccountId) {
        long workspaceId = context.id();
        var totals = queue.totals(workspaceId, readerAccountId);
        var snapshot = totals.all();
        var config = settings.getSettings(context);
        var problems = new ArrayList<Problem>();

        var withoutProgress = runs.stalled(workspaceId, snapshot.asOf());
        if (withoutProgress > 0)
            problems.add(new Problem(
                    Code.RUN_STALLED, Severity.CRITICAL, new RunStallEvidenceDTO(withoutProgress), "get_review_queue"));
        var stall = stalled(workspaceId, totals);
        if (stall != null) {
            problems.add(stall);
        }
        if (snapshot.heldForBudget() > 0) {
            problems.add(new Problem(
                    Code.QUEUE_HELD_FOR_BUDGET,
                    Severity.WARNING,
                    new QueueBudgetEvidenceDTO(snapshot.heldForBudget()),
                    "get_review_queue"));
        }
        var practicesInUse = practices.inUse(workspaceId).stream()
                .filter(practice -> !practice.stopped())
                .toList();
        problems.addAll(stopped.problems(workspaceId, practicesInUse));
        if (sending.of(workspaceId).status() == PracticeDeliveryStatus.PAUSED) {
            problems.add(new Problem(
                    Code.DELIVERY_PAUSED,
                    Severity.WARNING,
                    new DeliveryEvidenceDTO(PracticeDeliveryStatus.PAUSED),
                    "get_feedback_settings"));
        }
        var inUse = practicesInUse.stream().map(PracticeFacts::id).toList();
        var modes = feedbackModes.effectiveModes(workspaceId, inUse);
        long off = inUse.stream()
                .filter(id -> modes.getOrDefault(id, FeedbackMode.OFF) == FeedbackMode.OFF)
                .count();
        if (!inUse.isEmpty() && off == inUse.size()) {
            problems.add(new Problem(
                    Code.FEEDBACK_OFF,
                    Severity.WARNING,
                    new FeedbackModeEvidenceDTO(inUse.size(), off),
                    "list_practices"));
        }
        var scope = config.scopeSummary();
        // An empty pool is no scope problem: a Slack or Outline workspace monitors no repository, and a new
        // workspace has no linked member yet. Only a selection that leaves out the whole pool is.
        boolean noRepository = scope.selectedRepositories() == 0 && scope.monitoredRepositories() > 0;
        boolean noPerson = scope.selectedPeople() == 0 && scope.eligiblePeople() > 0;
        if (noRepository || noPerson) {
            problems.add(new Problem(
                    Code.NOTHING_IN_SCOPE,
                    Severity.WARNING,
                    new ScopeEvidenceDTO(scope.selectedRepositories(), scope.selectedPeople()),
                    "get_review_settings"));
        }
        return List.copyOf(problems);
    }

    // Every review decides a stall, including a board review. The evidence carries
    // counts, and the oldest wait only among the reviews that the reader may read.
    private @Nullable Problem stalled(long workspaceId, ReviewQueueTotals totals) {
        var snapshot = totals.all();
        var oldest = snapshot.oldestWaitingSince();
        if (snapshot.waiting() == 0 || snapshot.finishedLastHour() != 0 || oldest == null) {
            return null;
        }
        var wait = Duration.between(oldest, snapshot.asOf());
        if (wait.compareTo(MINIMUM_STALL_WAIT) <= 0) {
            return null;
        }
        var window = new TimeRange(snapshot.asOf().minus(QUEUE_TIMING_WINDOW), snapshot.asOf());
        var p90 = timing.timing(workspaceId, window).queue().p90Seconds();
        if (p90 != null && seconds(wait) <= p90) {
            return null;
        }
        var readableOldest = totals.oldestReadableWaitingSince();
        return new Problem(
                Code.QUEUE_STALLED,
                Severity.CRITICAL,
                new QueueStallEvidenceDTO(
                        snapshot.waiting(),
                        readableOldest == null ? null : seconds(Duration.between(readableOldest, snapshot.asOf())),
                        snapshot.finishedLastHour(),
                        p90,
                        dispatchEvidence(workspaceId)),
                "get_review_queue");
    }

    private @Nullable DispatchHoldEvidenceDTO dispatchEvidence(long workspaceId) {
        var dispatch = dispatchHolds.getIfAvailable();
        if (dispatch == null) {
            return null;
        }
        var held = dispatch.heldByReason(workspaceId);
        return new DispatchHoldEvidenceDTO(
                held.getOrDefault(ReviewHoldReason.STARTING, 0L),
                held.getOrDefault(ReviewHoldReason.ADMITTED, 0L),
                held.getOrDefault(ReviewHoldReason.FULL, 0L),
                held.getOrDefault(ReviewHoldReason.CONGESTED, 0L),
                held.getOrDefault(ReviewHoldReason.SPACING, 0L));
    }

    private static double seconds(Duration duration) {
        return duration.getSeconds() + duration.getNano() / 1_000_000_000.0;
    }
}
