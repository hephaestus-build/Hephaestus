package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewStage;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** How far each item review got, from its status and the Workflows that ended. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewProgressService {
    private final ReviewItemRepository items;
    private final ReviewWorkflows workflows;

    /**
     * @param shown each review's status
     * @return progress keyed by review id
     */
    public Map<UUID, ReviewProgressDTO> progress(long workspaceId, Map<UUID, ReviewStatus> shown) {
        if (shown.isEmpty()) return Map.of();
        var selected = workflows.of(workspaceId, shown.keySet());
        return items.progress(workspaceId, shown.keySet()).stream()
                .collect(Collectors.toUnmodifiableMap(ReviewItemRepository.ReviewProgressCounts::getReviewId, tried -> {
                    var status = Objects.requireNonNull(shown.get(tried.getReviewId()));
                    var own = selected.get(tried.getReviewId());
                    return own == null ? ofTrial(tried, status) : of(own, status);
                }));
    }

    /** A queued review with an answer moved on, and waits for the run of another Workflow. */
    private static ReviewProgressDTO of(List<ReviewWorkflows.Selected> workflows, ReviewStatus status) {
        var states = workflows.stream()
                .collect(Collectors.groupingBy(ReviewWorkflows.Selected::state, Collectors.counting()));
        long open = states.getOrDefault(ReviewWorkflowState.OPEN, 0L);
        long answered = states.getOrDefault(ReviewWorkflowState.ANSWERED, 0L);
        boolean continuing = status == ReviewStatus.QUEUED && answered > 0 && open > 0;
        return new ReviewProgressDTO(
                Math.toIntExact(workflows.size() - open),
                workflows.size(),
                continuing,
                ReviewStage.of(
                        status,
                        answered,
                        continuing,
                        open,
                        answered,
                        states.getOrDefault(ReviewWorkflowState.WITHHELD, 0L)));
    }

    private static ReviewProgressDTO ofTrial(ReviewItemRepository.ReviewProgressCounts counts, ReviewStatus status) {
        int ended = Math.toIntExact(counts.getEnded());
        int total = Math.toIntExact(counts.getPractices());
        // Waiting with practices ended and some left: an attempt moved the review on, and the next one has not
        // started. A first start ended nothing, and a review with every practice ended is admitting its results.
        boolean continuing = status == ReviewStatus.QUEUED && ended > 0 && ended < total;
        var stage = ReviewStage.of(
                status, ended, continuing, counts.getUnsettled(), counts.getChecked(), counts.getWithheld());
        return new ReviewProgressDTO(ended, total, continuing, stage);
    }
}
