package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Price the requester's last completed test of the same words and Workflow at today's rates. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TestPrices {
    private final RunModelRoutes routes;
    private final RunModelStarts prices;
    private final ReviewRuntimeQuery runtime;
    private final ReviewRepository reviews;

    Optional<BigDecimal> estimate(long ws, long account, TrialPlanner.Plan plan) {
        if (!plan.needsModel()) return Optional.of(BigDecimal.ZERO);
        return cost(ws, account, plan, model(ws, plan.people()));
    }

    private Optional<BigDecimal> cost(long ws, long account, TrialPlanner.Plan plan, AdmittedRunModel model) {
        return reviews.lastTrialForEstimate(
                        ws, account, plan.version().id(), plan.questions().workflowVersionId())
                .map(id -> runtime.usage(ws, id))
                .filter(usage -> usage.calls() > 0 && !usage.includesUpperBound())
                .flatMap(usage -> prices.cost(model.price(), usage.inputTokens(), usage.outputTokens()));
    }

    AdmittedRunModel model(long ws, List<Long> roles) {
        var route = routes.routeForPeople(
                        ws,
                        RunModelUse.PRACTICE_REVIEW,
                        Collections.singletonList(roles.size() == 1 ? roles.getFirst() : null))
                .orElseThrow(ReviewRequestRejected::modelUnavailable);
        try {
            return prices.admit(route);
        } catch (LlmModelUnavailableException unavailable) {
            throw ReviewRequestRejected.modelUnavailable(unavailable);
        }
    }
}
