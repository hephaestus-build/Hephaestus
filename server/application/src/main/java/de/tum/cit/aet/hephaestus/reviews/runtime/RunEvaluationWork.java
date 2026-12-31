package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** A run without an end blocks: {@link RuntimeStarts} starts it, and {@link RunOutcomes} writes its end. */
@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class RunEvaluationWork implements EvaluationWork {
    private final OwnerScope owners;
    private final ReviewRunRepository runs;
    private final EvaluationObservations observer;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        var items = new ArrayList<Item>();
        for (long workspace : workspaceIds)
            owners.inWorkspaceJob(workspace, () -> {
                for (var run : runs.findByWorkspaceIdAndEndedAtIsNull(workspace))
                    items.add(new Item(
                            "review_run",
                            run.getRunId().toString(),
                            run.getStartAckAt() == null ? "WAITS_FOR_START" : "RUNNING",
                            null));
            });
        return items;
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void changed(RunUpdates.Change change) {
        observer.changed();
    }
}
