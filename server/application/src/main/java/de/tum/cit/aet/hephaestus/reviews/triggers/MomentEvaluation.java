package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationClockStep;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.AgreedMomentRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkflowMoments;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.ReviewScheduler;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class MomentEvaluation implements EvaluationWork, EvaluationClockStep {
    private final AgreedMomentRepository moments;
    private final ReviewRequestTransactions transactions;
    private final Optional<ReviewScheduler> schedules;
    private final Optional<WorkflowMoments> workflows;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        return workspaceIds.stream()
                .flatMap(workspace -> transactions
                        .readOfWorkspace(workspace, () -> moments.next(workspace, null))
                        .map(due -> new Item("agreed_moment", workspace.toString(), "WAITING", due))
                        .stream())
                .toList();
    }

    @Override
    public void advance(Instant instant) {
        schedules.ifPresent(ReviewScheduler::tick);
        workflows.ifPresent(WorkflowMoments::dispatch);
    }
}
