package de.tum.cit.aet.hephaestus.workflows.proxy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workflows.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRuns;
import de.tum.cit.aet.hephaestus.workflows.run.call.CallTranscript;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmUsageRecorder;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.ObjectMapper;

/** Real proxy routing and transport for a sandbox test; capacity, consent and payer caps have separate contracts. */
public final class SandboxModelProxy {
    private SandboxModelProxy() {}

    /** The owners of the server's context, for a gateway context of its own that loads the proxy's security chain. */
    public static Object owners(ApplicationContext context) {
        return CallOwnerFixtures.owners(context);
    }

    public static Object controller(ApplicationContext context) {
        return controller(context, (request, next) -> next.exchange(request));
    }

    public static Object controller(ApplicationContext context, ExchangeFilterFunction filter) {
        return controller(context, LlmCallPermitsTestFixtures.admitting(), filter);
    }

    /** The same gateway with the caller's call permits, so a test can see which calls took one. */
    static LlmProxyController controller(ApplicationContext context, LlmCallPermits permits) {
        return controller(context, permits, (request, next) -> next.exchange(request));
    }

    private static LlmProxyController controller(
            ApplicationContext context, LlmCallPermits permits, ExchangeFilterFunction filter) {
        var policy = mock(ProxyRequestPolicy.class);
        when(policy.refusal(any())).thenReturn(null);
        var mapper = context.getBean(ObjectMapper.class);
        var budgets = mock(ProxyBudgetGate.class);
        var meters = context.getBean(MeterRegistry.class);
        var owners = CallOwnerFixtures.owners(context);
        var ledger = new ProxyCallLedger(
                mock(LlmAdmissionService.class),
                mock(ProductFeedbackDraftCalls.class),
                context.getBean(LlmUsageRecorder.class),
                context.getBean(AgentRuns.class),
                owners,
                budgets,
                mapper,
                meters,
                mock(PersonalCallChecks.class),
                context.getBean(PlatformTransactionManager.class));
        var accounting = new ProxyAccounting(budgets, ledger, meters, mapper);
        var service = new LlmProxyService(
                Tracer.NOOP,
                context.getBean(WebClient.Builder.class).clone().filter(filter).build(),
                context.getBean(LlmModelResolver.class),
                mapper,
                accounting,
                policy,
                mock(AttemptCallGuard.class),
                new ProxyRoutingService(
                        owners,
                        mapper,
                        context.getBean(AgentRuns.class),
                        mock(ProductFeedbackDraftCalls.class),
                        context.getBean(LlmModelResolver.class),
                        context.getBean(AgentRunAuthority.class),
                        mock(PersonalCallChecks.class)),
                new ProxyCallsInFlight(12),
                new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()),
                permits,
                new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)));
        return new LlmProxyController(
                service, context.getBean(CallTranscript.class), accounting, context.getBean(ObjectMapper.class));
    }
}
