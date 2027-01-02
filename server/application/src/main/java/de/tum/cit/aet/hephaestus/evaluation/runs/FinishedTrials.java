package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.TrialFinished;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** After each trial, checks whether its workflow is now proven. The event outlives a restart. */
@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class FinishedTrials {
    private final WorkflowAdoption adoption;

    /** The adoption has its own transaction, so a refusal rolls it back before this listener settles it. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(TrialFinished event) {
        OrganizationJobs.workspace(event.workspaceId()).run(() -> adopt(event));
    }

    private void adopt(TrialFinished event) {
        try {
            adoption.adoptProven(event);
        } catch (EntityNotFoundException
                | InvalidInputException
                | ReviewRequestRejected
                | ItemCaptureException unproven) {
            // The workflow, a case or the access to it went away after the trial, so nothing is proven any more.
            log.info(
                    "No automatic adoption after a trial: reviewId={}, reason={}",
                    event.reviewId(),
                    unproven.getClass().getSimpleName());
        }
    }
}
