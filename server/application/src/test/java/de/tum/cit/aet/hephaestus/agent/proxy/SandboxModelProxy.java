package de.tum.cit.aet.hephaestus.agent.proxy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agent.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.agent.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptGrants;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.productfeedback.drafting.ProductFeedbackDraftCalls;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/** Real proxy routing and transport for a sandbox test; capacity, consent and payer caps have separate contracts. */
public final class SandboxModelProxy {
    private SandboxModelProxy() {}

    public static Object controller(ApplicationContext context) {
        return controller(context, (request, next) -> next.exchange(request));
    }

    public static Object controller(ApplicationContext context, ExchangeFilterFunction filter) {
        return controller(context, granting(null), filter);
    }

    /**
     * The personal model call port on this proxy and the context's dispatch grant, with the test's lease and grant
     * checks and its provider. The pool always has capacity, and a throttled answer asks for a one millisecond wait,
     * which a call that may ask again absorbs.
     */
    public static PersonalModelCalls personalCalls(
            ApplicationContext context,
            ExchangeFilterFunction provider,
            ObjectProvider<PersonalAttemptLeases> leases,
            ObjectProvider<PersonalAttemptGrants> grants) {
        var check = new PersonalCallCheck(
                leases,
                grants,
                context.getBean(PersonDataWriteFence.class),
                context.getBean(PersonalModelAdmission.class),
                context.getBean(LlmModelPriceRepository.class),
                context.getBean(PlatformTransactionManager.class));
        var proxy = proxy(context, granting(Duration.ofMillis(1)), provider, check);
        return new PersonalModelCallsAdapter(
                proxy.service(),
                context.getBean(LlmModelResolver.class),
                check,
                proxy.accounting(),
                context.getBean(ObjectMapper.class));
    }

    private static LlmCallPermits granting(@Nullable Duration throttled) {
        var permits = mock(LlmCallPermits.class);
        var learning = mock(LlmPoolLearning.class);
        if (throttled != null)
            when(learning.throttled(any(), anyInt(), any(), anyBoolean())).thenReturn(throttled);
        when(permits.learning()).thenReturn(learning);
        var permit = mock(LlmCallPermits.Permit.class);
        when(permit.revoked()).thenReturn(Mono.never());
        when(permits.acquire(anyLong(), any(), any(), any(), any())).thenReturn(permit);
        when(permits.beforeRetry(any(), any(), any())).thenReturn(true);
        return permits;
    }

    /** The same gateway with the caller's call permits, so a test can see which calls took one. */
    static LlmProxyController controller(ApplicationContext context, LlmCallPermits permits) {
        return controller(context, permits, (request, next) -> next.exchange(request));
    }

    private static LlmProxyController controller(
            ApplicationContext context, LlmCallPermits permits, ExchangeFilterFunction filter) {
        var proxy = proxy(context, permits, filter, mock(PersonalCallCheck.class));
        return new LlmProxyController(
                proxy.service(),
                context.getBean(ComposerTranscript.class),
                proxy.accounting(),
                context.getBean(ObjectMapper.class));
    }

    private record Proxy(LlmProxyService service, ProxyAccounting accounting) {}

    private static Proxy proxy(
            ApplicationContext context,
            LlmCallPermits permits,
            ExchangeFilterFunction filter,
            PersonalCallCheck personal) {
        var policy = mock(ProxyRequestPolicy.class);
        when(policy.refusal(any())).thenReturn(null);
        var mapper = context.getBean(ObjectMapper.class);
        var budgets = mock(ProxyBudgetGate.class);
        var meters = context.getBean(MeterRegistry.class);
        var ledger = new ProxyCallLedger(
                mock(LlmAdmissionService.class),
                mock(ProductFeedbackDraftCalls.class),
                context.getBean(LlmUsageRecorder.class),
                context.getBean(AgentRuns.class),
                context.getBean(ReviewJobRepository.class),
                context.getBean(ConversationTurnAccess.class),
                budgets,
                mapper,
                meters,
                personal,
                context.getBean(PlatformTransactionManager.class));
        var accounting = new ProxyAccounting(budgets, ledger, meters, mapper);
        var service = new LlmProxyService(
                Tracer.NOOP,
                context.getBean(WebClient.Builder.class).clone().filter(filter).build(),
                context.getBean(LlmModelResolver.class),
                mapper,
                accounting,
                policy,
                mock(ScanCallGuard.class),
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
                        personal),
                new ProxyCallsInFlight(12),
                new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()),
                permits,
                new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)));
        return new Proxy(service, accounting);
    }
}
