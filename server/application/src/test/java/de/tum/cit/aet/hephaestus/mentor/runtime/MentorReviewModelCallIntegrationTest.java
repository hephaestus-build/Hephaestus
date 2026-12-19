package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.MentorModelProxy;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.ProxyRefusal;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongConsumer;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The mentor's review call through the real model gateway, against a scripted provider. The call reaches the provider
 * and its answer decides the review. A spent budget, the request policy or the call guard ends the attempt on its first
 * claim, and the request stores the reason. A provider's server error, or a budget that only open calls hold, commits
 * nothing, so a later claim calls again, until the claims run out and the control pass ends the request.
 */
class MentorReviewModelCallIntegrationTest extends BaseIntegrationTest {
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "You review work.",
            "The work.",
            "check_package",
            "Check the complete draft.",
            "{\"type\":\"object\"}",
            "digest",
            "[]",
            null,
            List.of(),
            Instant.parse("2026-12-06T10:00:00Z"));

    /** A tool call of {@code check_package}, with the usage that the ledger row records. */
    private static final String ANSWER = """
            {"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"call-1","type":"function",
            "function":{"name":"check_package","arguments":"{\\"decisions\\":[]}"}}]},"finish_reason":"tool_calls"}],
            "usage":{"prompt_tokens":120,"completion_tokens":30}}""";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private MentorCallSourceRepository callSourceRows;

    @Autowired
    private MentorWorkPlaceRepository placeRows;

    @Autowired
    private MentorWorkPlaceAttempts places;

    @Autowired
    private Clock clock;

    @Autowired
    private ReviewAuthority authority;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private WorkspaceLlmConnectionRepository connections;

    @Autowired
    private WorkspaceLlmModelRepository models;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MockWebServer upstream = new MockWebServer();
    private final WorkPlaceCompositions workPlaces = mock(WorkPlaceCompositions.class);
    private MentorReviewFixture seeds;
    private MentorReviewFixture.Sealed review;
    private MentorAttempts attempts;
    private MentorReviewRunner runner;
    private @Nullable ProxyRefusal policyRefusal;
    private LongConsumer callEnded;
    private MentorReviewRouteAdapter routes;
    private MentorReviewRouteAdapter.Routed routed;
    private Runnable afterPrepare = () -> {};

    @BeforeEach
    void setUp() throws Exception {
        upstream.start();
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        var workspace = workspaces.findById(seeds.workspace()).orElseThrow();
        var connection = new WorkspaceLlmConnection();
        connection.setWorkspace(workspace);
        connection.setSlug("mentor-" + UUID.randomUUID());
        connection.setDisplayName("Scripted provider");
        connection.setBaseUrl(upstream.url("/").toString());
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        connection = connections.saveAndFlush(connection);
        var model = new WorkspaceLlmModel();
        model.setWorkspace(workspace);
        model.setConnection(connection);
        model.setSlug("mentor-" + UUID.randomUUID());
        model.setDisplayName("Scripted model");
        model.setUpstreamModelId("scripted-model");
        model.setEnabled(true);
        model = models.saveAndFlush(model);
        long modelId = Objects.requireNonNull(model.getId());
        long connectionId = Objects.requireNonNull(connection.getId());
        owner.update(
                "UPDATE workspace_llm_model SET pricing_mode = 'PRICED', per_1m_input_usd = 2, per_1m_output_usd = 8"
                        + " WHERE id = ?",
                modelId);
        var route = FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, modelId, connectionId);

        attempts = transactional(new ReviewKindRules(
                reviewRows,
                placeRows,
                authority,
                new ReviewRouteAdmission() {
                    @Override
                    public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef sealed) {
                        return new RouteAdmission.Admitted(route);
                    }

                    @Override
                    public boolean routes(ReviewScope scope, SealedReviewRef sealed, FrozenRoute frozen) {
                        return frozen.equals(route);
                    }
                },
                onWork,
                (workspaceId, reviewId) -> true,
                mock(TeamSealCommit.class)));
        routes = mock(MentorReviewRouteAdapter.class);
        routed = new MentorReviewRouteAdapter.Routed(
                new LlmModelResolver.ConnectionRef(
                        UsageFundingSource.WORKSPACE, connectionId, modelId, seeds.workspace()),
                new ResolvedLlmModel(
                        upstream.url("/").toString(),
                        LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                        "scripted-model",
                        32_000,
                        2_048,
                        null,
                        true));
        when(routes.current(any(), any(), any())).thenReturn(Optional.of(routed));
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Open(PROMPT)));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()));
        when(workPlaces.vouches(any())).thenReturn(true);
        var gateway = MentorModelProxy.gateway(
                context,
                new MentorReviewDispatch(
                        callSourceRows,
                        attempts,
                        places,
                        reviewRows,
                        workPlaces,
                        onWork,
                        copies,
                        new TransactionTemplate(transactions),
                        clock,
                        mock(MentorTeamAttempts.class)),
                routes,
                () -> policyRefusal);
        callEnded = gateway.callEnded();
        runner = new MentorReviewRunner(
                attempts,
                places,
                intake,
                new TransactionTemplate(transactions),
                workPlaces,
                gateway.calls(),
                onWork,
                new MentorReviewProperties(true),
                meters,
                mock(MentorTeamAttempts.class),
                mock(TeamReviewWork.class),
                mock(TeamQuestionWork.class));

        review = seeds.sealed("MENTOR");
        seeds.event(review, "now()");
        assertThat(intake.admit(seeds.account(), 20)).isOne();
    }

    @AfterEach
    void tearDown() throws Exception {
        upstream.close();
    }

    /** The review call reaches the provider, its ledger row bills the attempt and its review, and the review is decided. */
    @Test
    void shouldReachTheProviderAndDecideTheReviewOnTheFirstClaim() throws Exception {
        upstream.enqueue(answer());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isOne();
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY")
                .containsEntry("work_refusal", null);
        var calls = calls(id(attempt));
        assertThat(calls).hasSize(1);
        var call = calls.getFirst();
        assertThat(call).containsEntry("review_id", review.review());
        assertThat(number(call, "source_attempt")).isEqualTo(number(attempt, "lease_epoch"));
        assertThat(number(call, "input_tokens")).isEqualTo(120L);
        assertThat(number(call, "output_tokens")).isEqualTo(30L);
        assertThat(refusals()).isEmpty();
    }

    /**
     * An answer that the work place refuses settles the request as {@code CHECK_REFUSED}, and the request stores the
     * step that refused it beside that outcome: a stop must keep its own reason.
     */
    @Test
    void shouldStoreTheStepThatRefusedTheAnswer() throws Exception {
        upstream.enqueue(answer());
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Refused(
                        WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED, List.of("PUBLIC_HISTORY_CHANGED")));

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("work_outcome", "CHECK_REFUSED")
                .containsEntry("work_refusal", "PUBLIC_HISTORY_CHANGED");
    }

    /**
     * A spent budget refuses the call before the provider, and before any ledger row opens. The attempt ends on its first
     * claim with the limit, and the request settles with its reason instead of waiting for its claims to run out.
     */
    @Test
    void shouldSettleTheRequestOnTheFirstClaimWhenTheBudgetRefusesTheCall() {
        // Below the call's bound of 2,048 output tokens at 8 USD per million, so its hold does not fit.
        owner.update("UPDATE workspace SET monthly_byo_llm_budget_usd = 0.01 WHERE id = ?", seeds.workspace());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isZero();
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "LIMIT_REACHED");
        assertThat(number(attempt, "claims")).isOne();
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "LIMIT_REACHED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(calls(id(attempt))).isEmpty();
        assertThat(refusals()).containsExactly(Map.entry("limits_changed", 1.0));
    }

    /**
     * Other calls of the workspace hold the rest of the budget at their bounds, but its measured spend leaves room: the
     * claim commits nothing, and the claim after those calls end makes the call and decides the review. An open bound
     * of 0.04 USD leaves room for the gateway's check, so the hold refuses the call. An open bound of 0.05 USD fills
     * the cap, so the gateway's check before the hold refuses it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"0.04", "0.05"})
    void shouldCallAgainOnTheNextClaimWhenOnlyOpenCallsHoldTheBudget(String openBound) {
        // The call's bound of about 0.016 USD fits under the cap, but not beside the open call's bound.
        owner.update("UPDATE workspace SET monthly_byo_llm_budget_usd = 0.05 WHERE id = ?", seeds.workspace());
        UUID open = UUID.randomUUID();
        owner.update(
                "INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, source_attempt,"
                        + " model_kind, model, cost_usd, cost_bound_usd, pricing_state, initial_pricing_state,"
                        + " funding_source, call_state, settle_after, started_at, occurred_at) VALUES (?, ?,"
                        + " 'MODEL_CAPABILITY_PROBE', 'PROBE', ?, 0, 'CHAT', 'scripted-model', NULL, ?::numeric,"
                        + " 'UNPRICED', 'UNPRICED', 'WORKSPACE', 'OPEN', now() + interval '10 minutes', now(), now())",
                open,
                seeds.workspace(),
                UUID.randomUUID(),
                openBound);
        upstream.enqueue(answer());

        assertThat(runner.run(seeds.account())).isZero();
        assertThat(upstream.getRequestCount()).isZero();
        var held = attempt();
        assertThat(held).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(calls(id(held))).isEmpty();
        owner.update(
                "UPDATE llm_usage_event SET call_state = 'ENDED', pricing_state = 'NO_CHARGE', cost_usd = 0"
                        + " WHERE id = ?",
                open);
        callEnded.accept(seeds.workspace());
        lapse(held);

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isOne();
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request()).containsEntry("state", "ANSWERED").containsEntry("end_reason", "REVIEWED");
        assertThat(calls(id(held))).hasSize(1);
        assertThat(refusals()).containsExactly(Map.entry("passing", 1.0));
    }

    /**
     * The reviewed work is removed after the claim prepared it: the call guard no longer admits the review, so the
     * attempt ends before the provider, and the request stores a changed authorization, as its own authority check does.
     */
    @Test
    void shouldSettleTheRequestAsAuthorizationChangedWhenTheWorkIsRemovedAfterPrepare() {
        afterPrepare = () -> owner.update(
                "UPDATE item SET removed_at = now() WHERE id = (SELECT item_id FROM review WHERE id = ?)",
                review.review());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isZero();
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "AUTHORIZATION_CHANGED");
        assertThat(number(attempt, "claims")).isOne();
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "AUTHORIZATION_CHANGED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(calls(id(attempt))).isEmpty();
        assertThat(refusals()).containsExactly(Map.entry("review_unavailable", 1.0));
    }

    /**
     * The provider refuses the call with a client error, such as a revoked key: a later claim would meet it again, so
     * the attempt ends on its first claim, and both rows store the provider as the reason.
     */
    @Test
    void shouldSettleTheRequestAsProviderUnavailableWhenTheProviderRefusesTheCall() {
        upstream.enqueue(new MockResponse.Builder()
                .code(401)
                .addHeader("Content-Type", "application/json")
                .body("{\"error\":{\"message\":\"invalid key\"}}")
                .build());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isOne();
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "PROVIDER_REFUSED");
        assertThat(number(attempt, "claims")).isOne();
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "PROVIDER_REFUSED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(refusals()).containsExactly(Map.entry("provider_refused", 1.0));
    }

    /** The reason of a refusal comes from Hephaestus's own checks: a provider's server error passes. */
    @Test
    void shouldTakeTheReasonOfARefusalFromItsOwnChecks() {
        upstream.enqueue(new MockResponse.Builder()
                .code(502)
                .addHeader("Content-Type", "application/json")
                .addHeader("Hephaestus-Proxy-Refusal", "BUDGET")
                .body("{}")
                .build());

        runner.run(seeds.account());

        assertThat(upstream.getRequestCount()).isOne();
        assertThat(attempt()).containsEntry("state", "LEASED");
        assertThat(refusals()).containsExactly(Map.entry("passing", 1.0));
    }

    /**
     * The person's AI choice no longer permits the call: the gateway refuses it before the provider, the attempt ends on
     * its first claim, and the request stores the changed consent as its reason.
     */
    @Test
    void shouldSettleTheRequestOnTheFirstClaimWhenThePolicyRefusesTheCall() {
        policyRefusal = ProxyRefusal.AI_CHOICE;

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isZero();
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "CONSENT_CHANGED");
        assertThat(number(attempt, "claims")).isOne();
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "CONSENT_CHANGED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(calls(id(attempt))).isEmpty();
        assertThat(refusals()).containsExactly(Map.entry("consent_changed", 1.0));
    }

    /**
     * A provider's server error passes: the claim commits nothing, and the claim after its lease calls again on the next
     * epoch and decides the review. Each call has its own ledger row.
     */
    @Test
    void shouldCallAgainOnTheNextClaimAfterAProvidersServerError() {
        upstream.enqueue(overloaded());
        upstream.enqueue(answer());

        assertThat(runner.run(seeds.account())).isZero();
        var first = attempt();
        assertThat(first).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(request()).containsEntry("state", "RUNNING");
        lapse(first);

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isEqualTo(2);
        var second = attempt();
        assertThat(second)
                .containsEntry("id", first.get("id"))
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "ANSWERED");
        assertThat(number(second, "lease_epoch")).isEqualTo(number(first, "lease_epoch") + 1);
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY");
        var epochs = new ArrayList<Long>();
        for (Map<String, @Nullable Object> row : calls(id(second))) epochs.add(number(row, "source_attempt"));
        assertThat(epochs).containsExactly(number(first, "lease_epoch"), number(second, "lease_epoch"));
        assertThat(refusals()).containsExactly(Map.entry("passing", 1.0));
    }

    /**
     * An answer that the output limit cut is asked once more in the same claim, with the effort {@code none} when an admin
     * set one: both calls bill the attempt's lease epoch, and the lean answer decides the review.
     */
    @Test
    void shouldAskLeanInTheSameClaimAfterTheOutputLimitCutTheAnswer() throws Exception {
        var model = routed.model();
        when(routes.current(any(), any(), any()))
                .thenReturn(Optional.of(new MentorReviewRouteAdapter.Routed(
                        routed.ref(),
                        new ResolvedLlmModel(
                                model.baseUrl(),
                                model.apiProtocol(),
                                model.upstreamModelId(),
                                model.contextWindow(),
                                model.maxOutputTokens(),
                                ReasoningEffort.HIGH,
                                model.forcedToolChoice()))));
        upstream.enqueue(cut());
        upstream.enqueue(answer());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isEqualTo(2);
        assertThat(Objects.requireNonNull(upstream.takeRequest().getBody()).utf8())
                .containsPattern("\"reasoning_effort\"\\s*:\\s*\"high\"");
        assertThat(Objects.requireNonNull(upstream.takeRequest().getBody()).utf8())
                .containsPattern("\"reasoning_effort\"\\s*:\\s*\"none\"");
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY");
        var epochs = new ArrayList<Long>();
        for (Map<String, @Nullable Object> row : calls(id(attempt))) epochs.add(number(row, "source_attempt"));
        assertThat(epochs).containsExactly(number(attempt, "lease_epoch"), number(attempt, "lease_epoch"));
        assertThat(refusals()).isEmpty();
    }

    /**
     * A provider that fails each claim's call is bounded by the claims: after the last lapsed lease, the control pass
     * ends the request with its reason, and no later run claims or calls again.
     */
    @Test
    void shouldEndTheRequestWhenTheProviderFailsEveryClaim() {
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) {
            upstream.enqueue(overloaded());
            assertThat(runner.run(seeds.account())).isZero();
            var leased = attempt();
            assertThat(leased).containsEntry("state", "LEASED");
            assertThat(number(leased, "claims")).isEqualTo(claim);
            lapse(leased);
        }
        upstream.enqueue(answer());

        Integer ended = steps().execute(status -> attempts.control(seeds.account(), MentorRequest.Kind.REVIEW, 20));
        assertThat(ended).isOne();
        assertThat(runner.run(seeds.account())).isZero();

        assertThat(upstream.getRequestCount()).isEqualTo(MentorAttempt.MAX_CLAIMS);
        var attempt = attempt();
        assertThat(attempt).containsEntry("state", "ENDED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
        assertThat(number(attempt, "claims")).isEqualTo(MentorAttempt.MAX_CLAIMS);
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(calls(id(attempt))).hasSize(MentorAttempt.MAX_CLAIMS);
        assertThat(refusals()).containsExactly(Map.entry("passing", (double) MentorAttempt.MAX_CLAIMS));
    }

    private static MockResponse overloaded() {
        return new MockResponse.Builder()
                .code(503)
                .addHeader("Content-Type", "application/json")
                .body("{\"error\":{\"message\":\"overloaded\"}}")
                .build();
    }

    /** Lets the attempt's lease lapse, as the clock would. */
    private void lapse(Map<String, @Nullable Object> attempt) {
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", id(attempt));
    }

    private TransactionTemplate steps() {
        return new TransactionTemplate(transactions);
    }

    /** An answer that the provider stopped at the call's output limit. */
    private static MockResponse cut() {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body("""
                        {"choices":[{"message":{"role":"assistant","content":""},"finish_reason":"length"}],
                        "usage":{"prompt_tokens":120,"completion_tokens":2048}}""")
                .build();
    }

    private static MockResponse answer() {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(ANSWER)
                .build();
    }

    /** The test's runtime on the route port above, each step in its own transaction as the server's bean runs it. */
    private MentorAttempts transactional(ReviewKindRules rules) {
        var steps = new TransactionTemplate(transactions);
        return new MentorAttempts(
                attemptRows,
                copies,
                fence,
                owners,
                mock(MentorAuthorization.class),
                mock(MentorSourceEvidence.class),
                List.of(rules),
                signals) {
            @Override
            public List<AttemptLease> claim(
                    long account, MentorRequest.Kind kind, WorkClass workClass, int limit, Duration lease) {
                return Objects.requireNonNull(
                        steps.execute(status -> super.claim(account, kind, workClass, limit, lease)));
            }

            @Override
            public PrepareResult prepare(AttemptLease lease) {
                var prepared = Objects.requireNonNull(steps.execute(status -> super.prepare(lease)));
                afterPrepare.run();
                return prepared;
            }

            @Override
            public CommitResult commit(AttemptLease lease, Outcome outcome) {
                return Objects.requireNonNull(steps.execute(status -> super.commit(lease, outcome)));
            }
        };
    }

    /** The review request's one attempt. */
    private Map<String, @Nullable Object> attempt() {
        return owner.queryForMap("""
                SELECT a.* FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id
                WHERE r.account_id = ? AND r.review_id = ?
                """, seeds.account(), review.review());
    }

    private Map<String, @Nullable Object> request() {
        return owner.queryForMap(
                "SELECT * FROM mentor_request WHERE account_id = ? AND review_id = ?",
                seeds.account(),
                review.review());
    }

    /** The ledger rows of the attempt's calls, in the order of their epochs. */
    private List<Map<String, @Nullable Object>> calls(UUID attempt) {
        return owner.queryForList(
                "SELECT * FROM llm_usage_event WHERE source_type = 'MENTOR_ATTEMPT' AND source_id = ?"
                        + " ORDER BY source_attempt",
                attempt);
    }

    private static long number(Map<String, @Nullable Object> row, String column) {
        return ((Number) Objects.requireNonNull(row.get(column), column)).longValue();
    }

    private static UUID id(Map<String, @Nullable Object> row) {
        return (UUID) Objects.requireNonNull(row.get("id"), "id");
    }

    /** The refused review calls, by what each became, without the series that still read 0. */
    private Map<String, Double> refusals() {
        var counted = new TreeMap<String, Double>();
        meters.find(MentorMetrics.REVIEW_CALL_REFUSED).counters().stream()
                .filter(counter -> counter.count() > 0)
                .forEach(counter ->
                        counted.put(Objects.requireNonNull(counter.getId().getTag("refusal")), counter.count()));
        return counted;
    }
}
