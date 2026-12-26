package de.tum.cit.aet.hephaestus.reviews.job;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.workflows.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.workflows.proxy.LlmCallPermitsTestFixtures;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRuns;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * The claim and the terminal writes of a sandbox's review run, as the worker role builds them, from a test context in
 * which the worker role is off. The model catalog is left out, so a claim keeps the model its job froze, and the
 * budget allows every claim.
 */
public final class SandboxReviewClaims {
    private SandboxReviewClaims() {}

    /** @param policy whether the developer allows AI reviews, and the route that the claim checks the model against */
    public static ReviewJobClaimService claimService(ApplicationContext context, ReviewMemberAiPolicy policy) {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var calls = LlmCallPermitsTestFixtures.idle();
        return new ReviewJobClaimService(
                context.getBean(ReviewJobRepository.class),
                policy,
                mock(ReviewMethodVerifier.class),
                context.getBean(ReviewJobAssignments.class),
                context.getBean(JsonMapper.class),
                context.getBean(ReviewStart.class),
                budgets,
                RunModelPortFixtures.keepingFrozenModels(context.getBean(RunModelAdmission.class)),
                context.getBean(ReviewJobTelemetry.class),
                poolAdmission(context, calls),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewRunKind.class));
    }

    static ReviewPoolAdmission poolAdmission(ApplicationContext context, RunModelPools calls) {
        return new ReviewPoolAdmission(
                context.getBean(ReviewJobRepository.class),
                calls,
                context.getBean(RunModelAdmission.class),
                context.getBean(ReviewAssignmentProgress.class),
                context.getBean(AgentRuns.class),
                context.getBean(ActiveWorkspaceIds.class),
                sourceHold(context),
                new SimpleMeterRegistry());
    }

    static ReviewSourceHold sourceHold(ApplicationContext context) {
        return sourceHold(context, context.getBean(ReviewStart.class));
    }

    /** The hold with its own transaction, as Spring gives it to the dispatch. */
    static ReviewSourceHold sourceHold(ApplicationContext context, ReviewStart starts) {
        var hold = new ReviewSourceHold(
                context.getBean(ReviewJobRepository.class), starts, context.getBean(AgentRuns.class));
        return (ReviewSourceHold) context.getAutowireCapableBeanFactory().initializeBean(hold, "reviewSourceHold");
    }

    public static ReviewJobTerminal terminal(ApplicationContext context) {
        return new ReviewJobTerminal(
                context.getBean(ReviewJobRepository.class),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewCompositionContinuation.class),
                context);
    }
}
