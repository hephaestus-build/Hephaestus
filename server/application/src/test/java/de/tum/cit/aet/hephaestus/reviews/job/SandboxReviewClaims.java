package de.tum.cit.aet.hephaestus.reviews.job;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The claim and the terminal writes of a sandbox's review run, as the worker role builds them, from a test context in
 * which the worker role is off. The model catalog is left out, so a claim keeps the model its job froze, and the
 * budget allows every claim.
 */
public final class SandboxReviewClaims {
    private SandboxReviewClaims() {}

    /** @param policy whether the developer allows AI reviews, and the route that the claim checks the model against */
    public static ReviewJobClaimService claimService(ApplicationContext context, ReviewMemberAiPolicy policy) {
        return claimService(context, policy, permission(context, policy, context.getBean(ReviewJobAssignments.class)));
    }

    static ReviewJobClaimService claimService(
            ApplicationContext context, ReviewMemberAiPolicy policy, ReviewPermission permission) {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var calls = LlmCallPermitsTestFixtures.idle();
        return new ReviewJobClaimService(
                context.getBean(ReviewJobRepository.class),
                policy,
                permission,
                mock(ReviewMethodVerifier.class),
                context.getBean(ReviewJobAssignments.class),
                context.getBean(ReviewStart.class),
                budgets,
                RunModelPortFixtures.keepingFrozenModels(context.getBean(RunModelAdmission.class)),
                context.getBean(ReviewJobTelemetry.class),
                poolAdmission(context, calls),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewRunKind.class));
    }

    /**
     * The real rule over {@code policy}, in a workspace that is open and whose people are all members.
     *
     * @param assignments what the rule loads for the job
     */
    public static ReviewPermission permission(
            ApplicationContext context, ReviewMemberAiPolicy policy, ReviewJobAssignments assignments) {
        var go = new ServingAnswer.Go(EnumSet.allOf(DataHandlingTier.class));
        var members = mock(Members.class);
        lenient().when(members.mayServe(any())).thenReturn(go);
        lenient().when(members.mayServeHeld(any())).thenReturn(go);
        return new ReviewPermission(
                context.getBean(ReviewJobRepository.class),
                assignments,
                policy,
                members,
                context.getBean(AttemptCopyReceipts.class),
                new SimpleMeterRegistry());
    }

    /**
     * Lets a mocked policy answer as for people who allow AI, or who chose No AI, on every kind of model. The team AI
     * rule permits the work until the caller stubs {@code refusesBoardReview}.
     */
    public static void answering(ReviewMemberAiPolicy policy, boolean permitsAi) {
        var every = EnumSet.allOf(DataHandlingTier.class);
        lenient().doReturn(permitsAi).when(policy).permitsReview(any(), any());
        lenient().doReturn(permitsAi).when(policy).permitsAi(anyLong(), any(), any());
        lenient().doReturn(every).when(policy).modelsOfRequester(anyLong(), any());
        lenient().doReturn(every).when(policy).modelsOfPlace(any());
        lenient()
                .doAnswer(call -> !policy.refusesBoardReview(call.getArgument(0), call.getArgument(1)))
                .when(policy)
                .permitsSharedWork(anyLong(), any());
    }

    static ReviewPoolAdmission poolAdmission(ApplicationContext context, RunModelPools calls) {
        return new ReviewPoolAdmission(
                context.getBean(ReviewJobRepository.class),
                calls,
                context.getBean(RunModelAdmission.class),
                context.getBean(ReviewAssignmentProgress.class),
                context.getBean(ReviewJobAssignments.class),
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
                context.getBean(ReviewJobRepository.class),
                starts,
                context.getBean(AgentRuns.class),
                context.getBean(ReviewJobAssignments.class));
        return (ReviewSourceHold) context.getAutowireCapableBeanFactory().initializeBean(hold, "reviewSourceHold");
    }

    /** Ends an attempt that has no result, as its sandbox reports it: an exit code and nothing else. */
    public static void endWithoutResult(ApplicationContext context, UUID jobId, AgentRunFence fence, int exitCode) {
        var jobs = context.getBean(ReviewJobRepository.class);
        var preparation = mock(ReviewAttemptPreparation.class);
        when(preparation.owned(any(), any()))
                .thenAnswer(call -> jobs.findById(call.getArgument(0)).orElseThrow());
        var runner = mock(PracticePiAdapter.class);
        when(runner.parseResult(any())).thenReturn(new AgentResult(false, Map.of("exitCode", exitCode)));
        var runs = context.getBean(ReviewRunKind.class);
        var transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var mapper = context.getBean(ObjectMapper.class);
        var meters = new SimpleMeterRegistry();
        new ReviewAttemptResults(
                        jobs,
                        mock(ResultAdmissionService.class),
                        runner,
                        preparation,
                        terminal(context),
                        runs,
                        context.getBean(ProviderOutages.class),
                        new ReviewAttemptOutputs(
                                jobs,
                                terminal(context),
                                runs,
                                transactions,
                                mapper,
                                meters,
                                context.getBean(RunModelUsage.class)),
                        transactions,
                        mapper,
                        meters,
                        context.getBean(ReviewJobTelemetry.class))
                .measured(
                        jobId,
                        jobs.findById(jobId).orElseThrow(),
                        fence,
                        0,
                        new SandboxResult(exitCode, Map.of(), "", false, Duration.ZERO),
                        Instant.now());
    }

    public static ReviewJobTerminal terminal(ApplicationContext context) {
        return new ReviewJobTerminal(
                context.getBean(ReviewJobRepository.class),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewCompositionContinuation.class),
                context);
    }
}
