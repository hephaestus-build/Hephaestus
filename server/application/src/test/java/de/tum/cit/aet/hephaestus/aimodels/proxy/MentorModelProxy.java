package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelRouteReader;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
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

    /**
     * A priced chat model of the workspace behind a connection to {@code baseUrl}, as a mentor attempt's frozen route
     * reads it.
     */
    public static RunModelRouteReader.Routed model(
            ApplicationContext context, JdbcTemplate owner, long workspace, String baseUrl) {
        var connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(workspace);
        connection.setSlug("mentor-" + UUID.randomUUID());
        connection.setDisplayName("Scripted provider");
        connection.setBaseUrl(baseUrl);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        connection = context.getBean(WorkspaceLlmConnectionRepository.class).saveAndFlush(connection);
        var model = new WorkspaceLlmModel();
        model.setWorkspaceId(workspace);
        model.setConnection(connection);
        model.setSlug("mentor-" + UUID.randomUUID());
        model.setDisplayName("Scripted model");
        model.setUpstreamModelId("scripted-model");
        model.setEnabled(true);
        model = context.getBean(WorkspaceLlmModelRepository.class).saveAndFlush(model);
        long modelId = Objects.requireNonNull(model.getId());
        long connectionId = Objects.requireNonNull(connection.getId());
        owner.update(
                "UPDATE workspace_llm_model SET pricing_mode = 'PRICED', per_1m_input_usd = 2, per_1m_output_usd = 8"
                        + " WHERE id = ?",
                modelId);
        return new RunModelRouteReader.Routed(
                new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, connectionId, modelId, workspace),
                new ResolvedLlmModel(
                        baseUrl,
                        LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                        "scripted-model",
                        32_000,
                        2_048,
                        null,
                        true));
    }

    /** The route that an attempt of the workspace froze for {@code routed}. */
    public static FrozenRoute route(long workspace, RunModelRouteReader.Routed routed) {
        return FrozenRoute.workspace(
                workspace,
                ModelCatalog.WORKSPACE,
                Objects.requireNonNull(routed.ref().modelId()),
                Objects.requireNonNull(routed.ref().connectionId()));
    }

    /** The gateway; {@code policy} gives the request policy's refusal of each call, or null to send it. */
    public static Gateway gateway(
            ApplicationContext context,
            MentorDispatchFence fence,
            RunModelRouteReader routes,
            Supplier<@Nullable ProxyRefusal> policy) {
        // No pool slows down, so the gateway never waits out a provider's refusal: the caller hears it at once. An
        // unanswered mock would say "wait no time", and the gateway would ask again.
        var permits = permits(() -> true, null);
        var requestPolicy = mock(ProxyRequestPolicy.class);
        when(requestPolicy.refusal(any())).thenAnswer(call -> policy.get());
        var owners = CallOwnerFixtures.owners(
                context,
                MentorCallFixtures.calls(
                        context.getBean(MentorCallSources.class),
                        fence,
                        context.getBean(RunModelRoutes.class),
                        context.getBean(RunModelAdmission.class),
                        context.getBean(TeamAiReviewCheck.class),
                        context.getBean(ReviewSnapshotQuery.class),
                        context.getBean(RunModelUsage.class)));
        // A gate of its own: no other test's cached verdict on the workspace's budget reaches this one.
        var budgets = new ProxyBudgetGate(context.getBean(LlmBudgetService.class));
        var service = service(
                context,
                permits,
                requestPolicy,
                owners,
                budgets,
                mock(PersonalCallChecks.class),
                context.getBean(WebClient.Builder.class).clone().build());
        return new Gateway(
                MentorCallFixtures.reviewCalls(
                        new RunModelCallsAdapter(service, routes, context.getBean(ObjectMapper.class))),
                budgets::spent);
    }

    /**
     * A person's own questions on the real model gateway: the lease check over {@code leases}, the context's dispatch
     * grant, ledger and catalog, and {@code provider} in place of the model's host. The pool admits a call while {@code
     * poolHasRoom} holds; otherwise the call's wait ends without a permit, as at its deadline. A throttled answer asks
     * for a one millisecond wait, which a call that may ask again absorbs.
     */
    public static PersonalModelCalls personal(
            ApplicationContext context,
            ObjectProvider<PersonalAttemptLeases> leases,
            BooleanSupplier poolHasRoom,
            ExchangeFilterFunction provider) {
        var requestPolicy = mock(ProxyRequestPolicy.class);
        when(requestPolicy.refusal(any())).thenAnswer(call -> {
            ProxyRouting routing = call.getArgument(0);
            // The policy leaves a person's own call to its grant; its own test holds that rule.
            return routing.attempt().personal() == null ? ProxyRefusal.AI_CHOICE : null;
        });
        var checks = new PersonalCallChecks(
                leases,
                context.getBean(PersonDataWriteFence.class),
                context.getBean(PersonalModelAdmission.class),
                context.getBean(LlmModelPriceRepository.class),
                context.getBean(PlatformTransactionManager.class));
        var service = service(
                context,
                permits(poolHasRoom, Duration.ofMillis(1)),
                requestPolicy,
                CallOwnerFixtures.owners(context),
                new ProxyBudgetGate(context.getBean(LlmBudgetService.class)),
                checks,
                context.getBean(WebClient.Builder.class)
                        .clone()
                        .filter(provider)
                        .build());
        return MentorCallFixtures.personalCalls(new RunModelCallsAdapter(
                service, context.getBean(RunModelRouteReader.class), context.getBean(ObjectMapper.class)));
    }

    /** A pool that admits a call while {@code room} holds and asks a throttled call to wait {@code throttled}. */
    private static LlmCallPermits permits(BooleanSupplier room, @Nullable Duration throttled) {
        var permits = mock(LlmCallPermits.class);
        var learning = mock(LlmPoolLearning.class);
        when(learning.throttled(any(), anyInt(), any(), anyBoolean())).thenReturn(throttled);
        when(permits.learning()).thenReturn(learning);
        var permit = mock(LlmCallPermits.Permit.class);
        when(permit.revoked()).thenReturn(Mono.never());
        when(permits.acquire(anyLong(), any(), any(), any(), any()))
                .thenAnswer(call -> room.getAsBoolean() ? permit : null);
        when(permits.beforeRetry(any(), any(), any())).thenReturn(true);
        return permits;
    }

    private static LlmProxyService service(
            ApplicationContext context,
            LlmCallPermits permits,
            ProxyRequestPolicy requestPolicy,
            AttemptCallOwners owners,
            ProxyBudgetGate budgets,
            PersonalCallChecks personal,
            WebClient client) {
        var mapper = context.getBean(ObjectMapper.class);
        var meters = context.getBean(MeterRegistry.class);
        var ledger = new ProxyCallLedger(
                context.getBean(LlmAdmissionService.class),
                mock(ProductFeedbackDraftCalls.class),
                context.getBean(LlmUsageRecorder.class),
                context.getBean(AgentRuns.class),
                owners,
                budgets,
                mapper,
                meters,
                personal,
                context.getBean(PlatformTransactionManager.class));
        return new LlmProxyService(
                Tracer.NOOP,
                client,
                context.getBean(LlmModelResolver.class),
                mapper,
                new ProxyAccounting(budgets, ledger, meters, mapper),
                requestPolicy,
                new AttemptCallGuard(owners, mapper),
                new ProxyRoutingService(
                        owners,
                        mapper,
                        context.getBean(AgentRuns.class),
                        mock(ProductFeedbackDraftCalls.class),
                        context.getBean(LlmModelResolver.class),
                        context.getBean(AgentRunAuthority.class),
                        personal),
                new ProxyCallsInFlight(12),
                new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()),
                permits,
                new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)));
    }
}
