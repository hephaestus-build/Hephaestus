package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelRouteReader;
import de.tum.cit.aet.hephaestus.aimodels.proxy.MentorModelProxy;
import de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyRefusal;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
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
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    private static final PracticePageCompositions.Prompt PAGE = new PracticePageCompositions.Prompt(
            "You write the practice page.",
            "The results.",
            "write_practice_page",
            "Decide the practice page.",
            "{\"type\":\"object\"}",
            Instant.parse("2026-12-06T10:00:00Z"));

    /** A tool call of {@code write_practice_page}. */
    private static final String PAGE_ANSWER = """
            {"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"call-2","type":"function",
            "function":{"name":"write_practice_page","arguments":"{\\"cards\\":[]}"}}]},"finish_reason":"tool_calls"}],
            "usage":{"prompt_tokens":90,"completion_tokens":20}}""";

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
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private ReviewEndings endings;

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
    private Removals removals;

    @Autowired
    private OnWorkFeedback onWork;

    /** The practice page's own check of its receipt, behind the scripted session. */
    @Autowired
    private PracticePageCompositions realPages;

    @Autowired
    private RunModelUsage usage;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MockWebServer upstream = new MockWebServer();
    private final WorkPlaceCompositions workPlaces = mock(WorkPlaceCompositions.class);
    private final PracticePageCompositions pages = mock(PracticePageCompositions.class);
    private MentorReviewFixture seeds;
    private MentorReviewFixture.Sealed review;
    private MentorAttempts attempts;
    private MentorReviewRunner runner;
    private @Nullable ProxyRefusal policyRefusal;
    private LongConsumer callEnded;
    private ReviewModelCalls calls;
    private FrozenRoute route;
    private ExhaustedClaims exhausted;
    private RunModelRouteReader routes;
    private RunModelRouteReader.Routed routed;
    private Runnable afterPrepare = () -> {};

    @BeforeEach
    void setUp() throws Exception {
        upstream.start();
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        routed = MentorModelProxy.model(
                context, owner, seeds.workspace(), upstream.url("/").toString());
        route = MentorModelProxy.route(seeds.workspace(), routed);

        exhausted = new ExhaustedClaims(usage);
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
                mock(TeamSealCommit.class),
                pages));
        routes = mock(RunModelRouteReader.class);
        when(routes.read(any())).thenReturn(Optional.of(routed));
        when(workPlaces.prompt(any())).thenReturn(Optional.of(new WorkPlaceCompositions.Session.Open(PROMPT)));
        when(workPlaces.call(any(), any(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("draft", List.of()));
        when(workPlaces.vouches(any())).thenReturn(true);
        when(pages.vouches(any())).thenAnswer(call -> realPages.vouches(call.getArgument(0)));
        when(pages.maySend(any(), anyLong()))
                .thenAnswer(call -> realPages.maySend(call.getArgument(0), call.getArgument(1)));
        var gateway = MentorModelProxy.gateway(
                context,
                new MentorReviewDispatch(
                        callSourceRows,
                        attempts,
                        places,
                        reviewRows,
                        workPlaces,
                        pages,
                        onWork,
                        copies,
                        new TransactionTemplate(transactions),
                        clock,
                        mock(MentorTeamAttempts.class)),
                routes,
                () -> policyRefusal);
        callEnded = gateway.callEnded();
        calls = gateway.calls();
        runner = new MentorReviewRunner(
                attempts,
                places,
                intake,
                new TransactionTemplate(transactions),
                workPlaces,
                new ReviewSessions(gateway.calls(), pages),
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
     * step that refused it beside that outcome: a stop must keep its own reason. A changed public history starts the
     * session once more, so the provider answers twice.
     */
    @Test
    void shouldStoreTheStepThatRefusedTheAnswer() throws Exception {
        upstream.enqueue(answer());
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
     * A review with no work-place handoff, as a workspace that keeps the copy on the work off seals it: the practice
     * page's call still passes the gateway and the dispatch fence, and its answer decides the review on this claim.
     */
    @Test
    void shouldReachTheProviderForThePracticePageWhenTheWorkHasNoHandoff() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(workPlaces.vouches(any())).thenReturn(false);
        when(pages.prompt(any(), anyLong())).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        when(pages.call(any(), anyLong(), any(), any(), any()))
                .thenReturn(new WorkPlaceCompositions.Check.Checked("page", List.of()));
        seeds.receipt(review.job(), List.of());
        upstream.enqueue(pageAnswer());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isOne();
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "HANDOFF_EXPIRED")
                .containsEntry("advice_outcome", "NOTHING_TO_SAY");
        assertThat(refusals()).isEmpty();
    }

    /** The page's prompt was built, and its condition on the person's AI choice no longer holds: the call never leaves. */
    @Test
    void shouldSendNoPracticePageCallThatThePersonsChoiceNoLongerAllows() {
        when(workPlaces.prompt(any())).thenReturn(Optional.empty());
        when(pages.prompt(any(), anyLong())).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        doReturn(false).when(pages).maySend(any(), anyLong());
        seeds.receipt(review.job(), List.of());

        runner.run(seeds.account());

        assertThat(upstream.getRequestCount()).isZero();
    }

    /**
     * The provider refuses the practice page's call after it answered the work's: the review is still decided on this
     * claim with the work's outcome, and the page's outcome and the refusal counter name the provider's refusal.
     */
    @Test
    void shouldKeepTheWorksOutcomeWhenTheProviderRefusesThePracticePagesCall() {
        when(pages.prompt(any(), anyLong())).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        seeds.receipt(review.job(), List.of());
        upstream.enqueue(answer());
        upstream.enqueue(new MockResponse.Builder()
                .code(400)
                .addHeader("Content-Type", "application/json")
                .body("{\"error\":{\"message\":\"too long\"}}")
                .build());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isEqualTo(2);
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY")
                .containsEntry("advice_outcome", "PROVIDER_REFUSED");
        assertThat(refusals()).containsExactly(Map.entry("page_provider_refused", 1.0));
    }

    /**
     * The provider answers the practice page's call of the last claim with a 200 and an empty body. No answer can be read
     * from it: the page's outcome and the refusal counter say so, and the work's outcome stays.
     */
    @Test
    void shouldCountAnEmptyAnswerToThePracticePagesCallAsUnreadable() {
        spendEveryClaimButTheLast();
        when(pages.prompt(any(), anyLong())).thenReturn(Optional.of(new PracticePageCompositions.Session.Open(PAGE)));
        seeds.receipt(review.job(), List.of());
        upstream.enqueue(answer());
        upstream.enqueue(answer(""));

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(upstream.getRequestCount()).isEqualTo(2);
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY")
                .containsEntry("advice_outcome", "ANSWER_INVALID");
        assertThat(refusals()).containsExactly(Map.entry("page_answer_invalid", 1.0));
    }

    /**
     * A spent budget refuses the call before the provider, and before any ledger row opens. The attempt ends on its first
     * claim with the limit, and the request settles with its reason instead of waiting for its claims to run out.
     */
    @Test
    void shouldSettleTheRequestOnTheFirstClaimWhenTheBudgetRefusesTheCall() {
        // Below the call's bound of 2,048 output tokens at 8 USD per million, so its hold does not fit.
        owner.update(
                "UPDATE llm_budget SET monthly_usd = 0.01, origin = NULL WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                seeds.workspace());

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
        owner.update(
                "UPDATE llm_budget SET monthly_usd = 0.05, origin = NULL WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                seeds.workspace());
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
        assertThat(number(held, "claims")).isZero();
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
     * A provider's server error passes, and so does its 200 with an empty body: the claim commits nothing, and the claim
     * after its lease calls again on the next epoch and decides the review. Each call has its own ledger row.
     */
    @ParameterizedTest
    @CsvSource({"503, '{\"error\":{\"message\":\"overloaded\"}}'", "200, ''"})
    void shouldCallAgainOnTheNextClaimAfterAProvidersFailure(int code, String body) {
        upstream.enqueue(answer(code, body));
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
        when(routes.read(any()))
                .thenReturn(Optional.of(new RunModelRouteReader.Routed(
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
     * An outage spends no claim: the request stays live through more failed claims than it has, and the first claim that
     * the provider answers decides the review. A server error is not one of these cases: a few of them pause the
     * connection, so a later claim makes no call.
     */
    @ParameterizedTest
    @ValueSource(ints = {429, 408})
    void shouldWaitOutAnOutageThatIsLongerThanItsClaims(int status) {
        int outage = MentorAttempt.MAX_CLAIMS + 1;
        for (int claim = 1; claim <= outage; claim++) {
            upstream.enqueue(failure(status));
            assertThat(runner.run(seeds.account())).isZero();
            var leased = attempt();
            // The lease stays, so the next try waits until it lapses.
            assertThat(leased).containsEntry("state", "LEASED");
            assertThat(number(leased, "claims")).isZero();
            assertThat(runner.run(seeds.account())).isZero();
            assertThat(upstream.getRequestCount()).isEqualTo(claim);
            lapse(leased);
            assertThat(control()).isZero();
        }
        upstream.enqueue(answer());

        assertThat(runner.run(seeds.account())).isOne();

        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(request())
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOTHING_TO_SAY");
        assertThat(refusals()).containsExactly(Map.entry("passing", (double) outage));
        assertThat(providerFailures()).isEqualTo(outage);
    }

    /**
     * A provider that accepts no connection bills nothing: the request waits, and none of its calls keeps a cost bound
     * that the workspace's monthly budget would count. After three failures the connection pauses, so the later claim's
     * call never leaves. Its row still names the provider when the request reaches its deadline.
     */
    @Test
    void shouldHoldNoBudgetWhileTheProviderCannotBeReached() throws Exception {
        upstream.close();
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS + 1; claim++) {
            assertThat(runner.run(seeds.account())).isZero();
            var leased = attempt();
            assertThat(leased).containsEntry("state", "LEASED");
            assertThat(number(leased, "claims")).isZero();
            lapse(leased);
            assertThat(control()).isZero();
        }

        var waiting = attempt();
        assertThat(calls(id(waiting))).hasSize(MentorAttempt.MAX_CLAIMS + 1).allSatisfy(call -> {
            assertThat(call).containsEntry("call_state", "ENDED").containsEntry("pricing_state", "PRICED");
            assertThat((BigDecimal) call.get("cost_usd")).isZero();
        });
        assertThat(providerFailures()).isEqualTo(MentorAttempt.MAX_CLAIMS + 1);

        owner.update(
                "UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?",
                waiting.get("request_id"));
        owner.update("UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE id = ?", id(waiting));
        assertThat(control()).isOne();
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "PROVIDER_UNAVAILABLE");
    }

    /**
     * The provider took each call and closed the connection without an answer, so it can bill the calls. They keep their
     * cost bound and spend the claims: a long outage of that kind does not pay again and again.
     */
    @Test
    void shouldSpendTheClaimOfACallThatTheProviderTookAndDidNotAnswer() {
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) {
            upstream.enqueue(answer().newBuilder()
                    .onResponseStart(new SocketEffect.CloseSocket())
                    .build());
            assertThat(runner.run(seeds.account())).isZero();
            var leased = attempt();
            assertThat(number(leased, "claims")).isEqualTo(claim);
            lapse(leased);
        }

        assertThat(control()).isOne();

        assertThat(calls(id(attempt()))).hasSize(MentorAttempt.MAX_CLAIMS).allSatisfy(call -> {
            assertThat(call).containsEntry("pricing_state", "UNPRICED");
            assertThat((BigDecimal) call.get("cost_bound_usd")).isPositive();
        });
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "PROVIDER_UNAVAILABLE");
    }

    /**
     * An operator hears of an outage while the request still waits for the provider. One that lasts until the request's
     * deadline ends the request, which names the provider.
     */
    @Test
    void shouldNameTheProviderWhenItsOutageLastsUntilTheDeadline() {
        upstream.enqueue(failure(503));
        assertThat(runner.run(seeds.account())).isZero();
        assertThat(request()).containsEntry("state", "RUNNING");
        assertThat(providerFailures()).isOne();
        var leased = attempt();
        lapse(leased);
        assertThat(control()).isZero();
        owner.update(
                "UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?",
                leased.get("request_id"));
        owner.update("UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE id = ?", id(leased));

        assertThat(control()).isOne();
        assertThat(runner.run(seeds.account())).isZero();

        assertThat(upstream.getRequestCount()).isOne();
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "PROVIDER_UNAVAILABLE");
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "PROVIDER_UNAVAILABLE")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(providerFailures()).isOne();
    }

    /**
     * An empty answer with status 200 is no JSON object: each claim's call is refused as one that can pass, and the
     * request ends once its claims run out. The provider answered, so the request does not name it.
     */
    @Test
    void shouldEndTheRequestWithoutNamingTheProviderWhenEveryClaimGetsAnEmptyAnswer() {
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) {
            upstream.enqueue(answer(200, ""));
            assertThat(runner.run(seeds.account())).isZero();
            var leased = attempt();
            assertThat(leased).containsEntry("state", "LEASED");
            assertThat(number(leased, "claims")).isEqualTo(claim);
            lapse(leased);
        }

        assertThat(control()).isOne();
        assertThat(runner.run(seeds.account())).isZero();

        assertThat(upstream.getRequestCount()).isEqualTo(MentorAttempt.MAX_CLAIMS);
        assertThat(request())
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("work_outcome", "NOT_RUN");
        assertThat(refusals()).containsExactly(Map.entry("passing", (double) MentorAttempt.MAX_CLAIMS));
        assertThat(providerFailures()).isZero();
    }

    /** A wait for capacity can leave only seconds for the call. Our deadline alone says nothing about the provider. */
    @Test
    void shouldNotNameTheProviderWhenOurOwnDeadlineEndsTheLastCall() {
        spendEveryClaimButTheLast();
        upstream.enqueue(answer().newBuilder().headersDelay(1, TimeUnit.MINUTES).build());
        var last = lastClaim();

        assertThat(ask(last, Instant.now().plusSeconds(2))).isInstanceOf(ReviewModelCalls.Answer.Refused.class);
        lapse(attempt());

        assertThat(control()).isOne();
        assertThat(upstream.getRequestCount()).isOne();
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
    }

    /**
     * The provider failed one call of the last claim and answered the next one, and then the claim was lost. The provider
     * did not cause that, so the ending does not name it.
     */
    @Test
    void shouldNotNameTheProviderWhenItAnsweredTheLastCallOfTheLastClaim() {
        spendEveryClaimButTheLast();
        upstream.enqueue(failure(503));
        upstream.enqueue(answer());
        var last = lastClaim();

        assertThat(ask(last, last.leasedUntil())).isInstanceOf(ReviewModelCalls.Answer.Refused.class);
        assertThat(usage.latestMentorAttemptOutage(seeds.workspace(), last.attemptId(), MentorAttempt.MAX_CLAIMS))
                .as("the failed call alone")
                .isEqualTo(ProviderOutage.UNREACHABLE);
        assertThat(ask(last, last.leasedUntil())).isInstanceOf(ReviewModelCalls.Answer.Called.class);
        lapse(attempt());

        assertThat(control()).isOne();
        assertThat(attempt()).containsEntry("state", "ENDED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
    }

    /** The provider failed one claim, and each claim after it made no call: its server was lost. */
    @Test
    void shouldNotNameTheProviderWhenTheLastClaimMadeNoCall() {
        upstream.enqueue(failure(503));
        assertThat(runner.run(seeds.account())).isZero();
        lapse(attempt());
        spendEveryClaimButTheLast();
        claim();
        lapse(attempt());

        assertThat(control()).isOne();
        assertThat(upstream.getRequestCount()).isOne();
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
    }

    /** An empty answer with status 200 is an answer: the provider was there, so no ending says that it was not. */
    @Test
    void shouldNotNameTheProviderForAnEmptyAnswer() {
        spendEveryClaimButTheLast();
        upstream.enqueue(new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .build());
        var last = lastClaim();

        assertThat(ask(last, last.leasedUntil())).isNotInstanceOf(ReviewModelCalls.Answer.Called.class);
        assertThat(calls(last.attemptId())).hasSize(1);
        lapse(attempt());

        assertThat(control()).isOne();
        assertThat(request()).containsEntry("state", "FAILED").containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
    }

    private void spendEveryClaimButTheLast() {
        for (int claim = 1; claim < MentorAttempt.MAX_CLAIMS; claim++) {
            claim();
            lapse(attempt());
        }
    }

    private AttemptLease claim() {
        return attempts.claim(
                        seeds.account(), MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE)
                .getFirst();
    }

    /** The attempt's last claim, prepared for its calls. */
    private AttemptLease lastClaim() {
        var lease = claim();
        assertThat(lease.leaseEpoch()).isEqualTo(MentorAttempt.MAX_CLAIMS);
        assertThat(attempts.prepare(lease)).isInstanceOf(PrepareResult.Prepared.class);
        return lease;
    }

    /** One call of the lease through the real gateway, which must end by {@code deadline}. */
    private ReviewModelCalls.Answer ask(AttemptLease lease, Instant deadline) {
        return calls.ask(new ReviewModelCalls.Call(
                lease.attemptId(),
                lease.leaseEpoch(),
                deadline,
                new ReviewScope.Personal(seeds.account()),
                route,
                new SealedReviewRef(seeds.workspace(), review.review(), review.job(), "digest"),
                PROMPT,
                false));
    }

    private int control() {
        return Objects.requireNonNull(
                steps().execute(status -> attempts.control(seeds.account(), MentorRequest.Kind.REVIEW, 20)));
    }

    /** The review calls of a person that the provider failed. The tests that ask without the runner count none. */
    private double providerFailures() {
        return meters.get(MentorMetrics.PROVIDER_UNAVAILABLE)
                .tag("owner", "person")
                .counter()
                .count();
    }

    private static MockResponse failure(int status) {
        return new MockResponse.Builder()
                .code(status)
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
        return answer(ANSWER);
    }

    private static MockResponse pageAnswer() {
        return answer(PAGE_ANSWER);
    }

    private static MockResponse answer(String body) {
        return answer(200, body);
    }

    private static MockResponse answer(int status, String body) {
        return new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    /** The test's runtime on the route port above, each step in its own transaction as the server's bean runs it. */
    private MentorAttempts transactional(ReviewKindRules rules) {
        var steps = new TransactionTemplate(transactions);
        return new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                removals,
                owners,
                mock(MentorAuthorization.class),
                mock(MentorSourceEvidence.class),
                List.of(rules),
                signals,
                exhausted,
                endings) {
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
            public CommitResult keepWork(AttemptLease lease, Outcome.Reviewed work) {
                return Objects.requireNonNull(steps.execute(status -> super.keepWork(lease, work)));
            }

            @Override
            public CommitResult commit(AttemptLease lease, Outcome outcome) {
                return Objects.requireNonNull(steps.execute(status -> super.commit(lease, outcome)));
            }

            @Override
            public void returnClaim(AttemptLease lease) {
                steps.executeWithoutResult(status -> super.returnClaim(lease));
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
