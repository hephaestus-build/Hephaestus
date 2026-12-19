package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshotQuery;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * The mentor's review call on the real model gateway: the call guard, the model admission, the budget gate, the ledger,
 * the routing service and the transport of the context, around the caller's dispatch fence and route. The request
 * policy answers what the caller scripts, and the call pool admits every call; their own tests hold their rules.
 */
public final class MentorModelProxy {
    private MentorModelProxy() {}

    /**
     * The gateway's review calls, and what the ledger tells the budget gate when a call of a workspace ends. A test that
     * ends a call in the ledger by hand tells the gate the same, so the next call reads the ledger again.
     */
    public record Gateway(ReviewModelCalls calls, LongConsumer callEnded) {}

    /** The gateway; {@code policy} gives the request policy's refusal of each call, or null to send it. */
    public static Gateway gateway(
            ApplicationContext context,
            MentorDispatchFence fence,
            MentorReviewRouteAdapter routes,
            Supplier<@Nullable ProxyRefusal> policy) {
        var permits = mock(LlmCallPermits.class);
        when(permits.learning()).thenReturn(mock(LlmPoolLearning.class));
        var permit = mock(LlmCallPermits.Permit.class);
        when(permit.revoked()).thenReturn(Mono.never());
        when(permits.acquire(anyLong(), any(), any(), any(), any())).thenReturn(permit);
        when(permits.beforeRetry(any(), any(), any())).thenReturn(true);
        var requestPolicy = mock(ProxyRequestPolicy.class);
        when(requestPolicy.refusal(any())).thenAnswer(call -> policy.get());
        var mapper = context.getBean(ObjectMapper.class);
        var meters = context.getBean(MeterRegistry.class);
        var mentorCalls = context.getBean(MentorCallSources.class);
        // A gate of its own: no other test's cached verdict on the workspace's budget reaches this one.
        var budgets = new ProxyBudgetGate(context.getBean(LlmBudgetService.class));
        var ledger = new ProxyCallLedger(
                context.getBean(LlmAdmissionService.class),
                mock(ProductFeedbackDraftCalls.class),
                context.getBean(LlmUsageRecorder.class),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewJobRepository.class),
                context.getBean(ConversationTurnAccess.class),
                budgets,
                mapper,
                meters,
                context.getBean(PlatformTransactionManager.class),
                mentorCalls);
        // The guard is an agent-runtime bean, so the server's test context has none: it is built from the context's
        // beans. A mentor call takes no scan lease, and the leases start their renewal thread when constructed.
        var guard = new ScanCallGuard(
                context.getBean(ReviewJobRepository.class),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewSnapshotQuery.class),
                context.getBean(ScanBudget.class),
                context.getBean(SandboxGatewayProperties.class),
                mapper,
                context.getBean(PracticeReviewProperties.class),
                context.getBean(LlmUsageEventRepository.class),
                mock(ScanCallLeases.class),
                mentorCalls);
        var service = new LlmProxyService(
                Tracer.NOOP,
                context.getBean(WebClient.Builder.class).clone().build(),
                context.getBean(LlmModelResolver.class),
                mapper,
                new ProxyAccounting(budgets, ledger, meters, mapper),
                requestPolicy,
                guard,
                new ProxyRoutingService(
                        context.getBean(ReviewJobRepository.class),
                        context.getBean(ConversationTurnAccess.class),
                        context.getBean(ConversationScopeFence.class),
                        mapper,
                        context.getBean(ReviewSnapshotQuery.class),
                        context.getBean(AgentRuns.class),
                        mock(ProductFeedbackDraftCalls.class),
                        context.getBean(LlmModelResolver.class),
                        context.getBean(AgentRunAuthority.class),
                        context.getBean(ConversationSandboxRevocations.class),
                        mentorCalls,
                        fence),
                new ProxyCallsInFlight(12),
                new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()),
                permits,
                new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)));
        return new Gateway(new MentorReviewCallAdapter(service, routes, mapper), budgets::spent);
    }
}
