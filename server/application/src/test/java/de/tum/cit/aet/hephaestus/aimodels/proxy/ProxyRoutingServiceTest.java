package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TurnCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

class ProxyRoutingServiceTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final JsonMapper mapper = new JsonMapper();
    private final ConversationTurnAccess turns = mock(ConversationTurnAccess.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final AgentRunAuthority authority = mock(AgentRunAuthority.class);
    private final MentorCallSources mentorCalls = mock(MentorCallSources.class);
    private final MentorDispatchFence mentorFence = mock(MentorDispatchFence.class);
    private final ProxyRoutingService routing = service(mock(ConversationScopeFence.class));
    private final ReviewJob job = new ReviewJob();
    private final Instant workDeadline = Instant.now().plusSeconds(30);
    private ProxyIdentity identity;

    /** The routing over the real owners, which read this test's mocks. */
    private ProxyRoutingService service(ConversationScopeFence scopes) {
        return new ProxyRoutingService(
                CallOwnerFixtures.owners(
                        ReviewCallFixtures.calls(jobs, runs, reviews),
                        TurnCallFixtures.calls(
                                turns,
                                scopes,
                                mock(ConversationSandboxRevocations.class),
                                runs,
                                mock(RunModelRoutes.class)),
                        MentorCallFixtures.calls(
                                mentorCalls,
                                mentorFence,
                                mock(RunModelRoutes.class),
                                mock(RunModelAdmission.class),
                                mock(TeamAiReviewCheck.class),
                                reviews,
                                mock(RunModelUsage.class))),
                mapper,
                runs,
                mock(ProductFeedbackDraftCalls.class),
                mock(LlmModelResolver.class),
                authority,
                mock(PersonalCallChecks.class));
    }

    private static void send(ProxyRoutingService service, ProxyRouting call, Runnable handoff) {
        Objects.requireNonNull(service.sendFence(call)).accept(handoff);
    }

    @BeforeEach
    void setup() {
        job.setId(UUID.randomUUID());
        RuntimeJobTestData.initialize(job, 7L);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        RuntimeJobTestData.attempt(job, 2);
        job.setRunId(LEASE);
        var snapshot = new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                model(LlmApiProtocol.OPENAI_RESPONSES, UsageFundingSource.INSTANCE),
                16000,
                1000,
                600);
        job.setConfigSnapshot(snapshot.toJson(mapper));
        var now = Instant.now();
        identity = ProxyIdentity.of(new AttemptJwt(
                AttemptJwt.Kind.REVIEW,
                job.getId(),
                7L,
                ReviewRunKind.epoch(2),
                LEASE,
                Set.of("llm_proxy"),
                "id",
                now,
                now.plusSeconds(60),
                workDeadline));
        lenient().when(jobs.findCall(job.getId(), 7L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        lenient()
                .when(runs.isCurrent(
                        new AgentRunRef(Objects.requireNonNull(identity.job()).runId(), 7L), ReviewRunKind.epoch(2)))
                .thenReturn(true);
    }

    @Test
    void refusesAnAttemptThatLostItsLeaseSinceAuthentication() {
        when(runs.isCurrent(
                        new AgentRunRef(Objects.requireNonNull(identity.job()).runId(), 7L), ReviewRunKind.epoch(2)))
                .thenReturn(false);
        assertThatThrownBy(() -> routing.resolve(identity))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(failure.getReason()).isEqualTo(ProxyAttempt.ATTEMPT_ENDED);
                });
    }

    @Test
    void turnRoutingBillsTheLeasedAttempt() {
        var jwt = turnJwt(3);
        leasedTurn(jwt, true);

        var route = routing.resolve(ProxyIdentity.of(jwt));

        assertThat(route.principalDescription()).isEqualTo("conversation-turn:" + jwt.id());
        assertThat(route.baseUrl()).isEqualTo("https://models.example/v1");
        assertThat(route.workspaceId()).isEqualTo(7L);
        assertThat(route.attempt().sourceType()).isEqualTo(UsageSourceType.CONVERSATION_TURN);
        assertThat(route.attempt().sourceId()).isEqualTo(jwt.id());
        assertThat(route.attempt().number()).isEqualTo(3);
        assertThat(route.attempt().runId()).isEqualTo(jwt.runId());
        verifyNoInteractions(jobs);
    }

    @Test
    void turnRoutingOfAnAttemptThatNoLongerHoldsItsLeaseIsAConflict() {
        var jwt = turnJwt(3);
        leasedTurn(jwt, false);
        assertThatThrownBy(() -> routing.resolve(ProxyIdentity.of(jwt)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void turnRoutingOfAnAttemptWhoseRatesCannotBeReadIsAConflict() {
        var jwt = turnJwt(3);
        leasedTurn(jwt, true, JsonNodeFactory.instance.objectNode().put("pricingState", "NOT_A_STATE"));

        assertThatThrownBy(() -> routing.resolve(ProxyIdentity.of(jwt)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void shouldKeepAProactiveTurnInItsRunBandInsteadOfTheInteractiveReserve() {
        var jwt = turnJwt(3);
        leasedTurn(jwt, true);
        var run = new AgentRunFacts(
                jwt.runId(),
                AgentRunKind.TURN,
                AgentRunBand.BACKGROUND,
                "conversation:1",
                AgentRunState.LEASED,
                jwt.epoch(),
                0,
                Instant.EPOCH,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH);
        when(runs.facts(new AgentRunRef(jwt.runId(), jwt.workspaceId()))).thenReturn(Optional.of(run));
        var route = routing.resolve(ProxyIdentity.of(jwt));

        assertThat(routing.band(route)).isEqualTo(AgentRunBand.BACKGROUND);
    }

    private static AttemptJwt turnJwt(int attempt) {
        var now = Instant.now();
        return new AttemptJwt(
                AttemptJwt.Kind.TURN,
                UUID.randomUUID(),
                7L,
                attempt,
                UUID.randomUUID(),
                Set.of("llm_proxy"),
                "id",
                now,
                now.plusSeconds(60),
                now.plusSeconds(30));
    }

    private void leasedTurn(AttemptJwt jwt, boolean live) {
        leasedTurn(
                jwt,
                live,
                LlmPriceJson.write(new LlmPriceSnapshot(
                        UsageFundingSource.WORKSPACE,
                        UsagePricingState.PRICED,
                        1L,
                        null,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        null,
                        null)));
    }

    private void leasedTurn(AttemptJwt jwt, boolean live, JsonNode price) {
        // A turn that lost its lease is refused before its rates are read.
        lenient()
                .when(turns.hasLiveLease(jwt.workspaceId(), jwt.id(), jwt.epoch(), jwt.runId()))
                .thenReturn(live);
        var admission = new ConversationTurnAdmission(
                        "model-1",
                        price,
                        new ConversationTurnAdmission.Route(
                                "openai-responses", "https://models.example/v1", UsageFundingSource.WORKSPACE, 1L, 2L),
                        null,
                        null,
                        null)
                .toJson();
        var row = new ConversationTurnAccess.TurnState(
                jwt.id(),
                UUID.randomUUID(),
                jwt.epoch(),
                ConversationTurn.Status.RUNNING,
                ConversationTurn.Surface.APP,
                Instant.EPOCH,
                admission);
        when(turns.find(jwt.workspaceId(), jwt.id())).thenReturn(Optional.of(row));
    }

    private static FrozenModel model(LlmApiProtocol protocol, UsageFundingSource purse) {
        var price = new LlmPriceSnapshot(
                purse, UsagePricingState.PRICED, 1L, null, BigDecimal.ONE, BigDecimal.ONE, null, null);
        return new FrozenModel(
                protocol,
                "https://models.example/v1",
                "model-1",
                purse,
                1L,
                2L,
                7L,
                DataHandlingTier.IN_HOUSE,
                null,
                price,
                false);
    }

    @Test
    void shouldGiveTheReviewRouteItsAttemptsSignedWorkDeadline() {
        var review = routing.resolve(identity);

        assertThat(review.workDeadline()).isEqualTo(workDeadline);
    }

    @Test
    void reviewRoutingReadsOnlyTheJobRow() {
        var route = routing.resolve(identity);
        assertThat(route.apiProtocol()).isEqualTo("openai-responses");
        assertThat(route.sourceId()).isEqualTo(job.getId());
        assertThat(route.attempt().sourceType()).isEqualTo(UsageSourceType.REVIEW_JOB);
        assertThat(route.attempt().workspaceId()).isEqualTo(7L);
        verify(jobs).findCall(job.getId(), 7L);
        verify(runs)
                .isCurrent(
                        new AgentRunRef(Objects.requireNonNull(identity.job()).runId(), 7L), ReviewRunKind.epoch(2));
        verifyNoMoreInteractions(jobs);
    }

    @Test
    void shouldRecheckTheAuthorityOfAReviewAttemptsRunAtModelDispatch() {
        assertThat(routing.dispatchRefusal(routed(
                        new ProxyRouting.BilledAttempt(UsageSourceType.REVIEW_JOB, UUID.randomUUID(), 0, LEASE, 1L))))
                .isNull();

        verify(authority).require(new AgentRunFence(LEASE, 1, 1), AuthorityBoundary.MODEL_DISPATCH);
    }

    @Test
    void shouldRefuseATurnsModelCallWithTheChangedAuthorityOrTheEndedAttempt() {
        var turn =
                routed(new ProxyRouting.BilledAttempt(UsageSourceType.CONVERSATION_TURN, UUID.randomUUID(), 2, LEASE));
        var fence = new AgentRunFence(LEASE, 1, 2);
        doThrow(new AuthorityRefusedException(new AuthorityRefusal(
                        AuthorityBoundary.MODEL_DISPATCH, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED)))
                .doThrow(new StaleRunException(fence))
                .when(authority)
                .require(fence, AuthorityBoundary.MODEL_DISPATCH);

        assertThat(routing.dispatchRefusal(turn)).isEqualTo(ProxyRefusal.AUTHORITY_CHANGED);
        assertThat(routing.dispatchRefusal(turn)).isEqualTo(ProxyRefusal.ATTEMPT_ENDED);
    }

    @Test
    void shouldRecheckNoAuthorityForAProbeOrAReportDraft() {
        assertThat(routing.dispatchRefusal(
                        routed(new ProxyRouting.BilledAttempt(UsageSourceType.PROBE, UUID.randomUUID(), 0, null))))
                .isNull();
        assertThat(routing.dispatchRefusal(routed(new ProxyRouting.BilledAttempt(
                        UsageSourceType.PRODUCT_FEEDBACK_DRAFT, UUID.randomUUID(), 1, LEASE, null, 1))))
                .isNull();

        verifyNoInteractions(authority);
    }

    private static ProxyRouting routed(ProxyRouting.BilledAttempt attempt) {
        return new ProxyRouting(
                "test",
                "openai-completions",
                "https://model.invalid/v1",
                UsageFundingSource.WORKSPACE,
                1L,
                1L,
                1L,
                attempt,
                Instant.now().plusSeconds(60),
                null);
    }

    /** A history removal held the scope past the lock bound: the attempt still holds its lease, so the call may ask again. */
    @Test
    void shouldRefuseAsBusyWhenTheHistoryScopeWaitPassesTheLockBound() {
        var fence = mock(ConversationScopeFence.class);
        var service = service(fence);
        when(turns.runningScope(anyLong(), any(), anyInt(), any()))
                .thenReturn(Optional.of(new ConversationScopeFence.Scope(7L, 8L, 0L)));
        when(fence.admit(any(), any(), any())).thenThrow(new CannotAcquireLockException("lock timeout"));
        var turn = new ProxyRouting(
                "conversation-turn:busy",
                "openai-completions",
                "http://provider.invalid/v1",
                null,
                null,
                null,
                7L,
                new ProxyRouting.BilledAttempt(UsageSourceType.CONVERSATION_TURN, UUID.randomUUID(), 1, LEASE),
                null,
                null);

        assertThatThrownBy(() -> send(service, turn, () -> {}))
                .isInstanceOfSatisfying(
                        ProxyRoutingService.ModelRequestRefused.class,
                        refused -> assertThat(refused.busy()).isTrue());
    }

    /**
     * Follow-up 13: a mentor attempt has no run, so its live lease at the call's epoch owns it, read through the definer
     * source, and its pool band is background.
     */
    @Test
    void shouldOwnAMentorAttemptOnlyWhileItsLeaseHoldsIt() {
        UUID attempt = UUID.randomUUID();
        var call = routed(new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, attempt, 4, null, 1L));
        when(mentorCalls.source(attempt, 4))
                .thenReturn(Optional.of(new MentorCallSources.Source.Personal(7L, 1L, UUID.randomUUID())))
                .thenReturn(Optional.empty());

        assertThat(routing.ownsAttempt(call)).isTrue();
        assertThat(routing.ownsAttempt(call)).isFalse();
        assertThat(routing.band(call)).isEqualTo(AgentRunBand.BACKGROUND);
        verifyNoInteractions(runs, turns);
    }

    /**
     * A mentor call's request leaves only inside the attempt's dispatch fence, which checks again what the call's session
     * read: a fence that no longer holds the attempt ends the call, and a held lock asks the call to try again.
     */
    @Test
    void shouldSendAMentorRequestOnlyInsideItsDispatchFence() {
        UUID attempt = UUID.randomUUID();
        var call = new ProxyRouting(
                "test",
                "openai-completions",
                "https://model.invalid/v1",
                UsageFundingSource.WORKSPACE,
                1L,
                1L,
                1L,
                new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, attempt, 4, null, 1L),
                Instant.now().plusSeconds(60),
                null,
                ReviewModelCalls.Session.PRACTICE_PAGE.name());
        Runnable handoff = () -> {};
        when(mentorFence.send(
                        attempt,
                        4,
                        FrozenRoute.workspace(1L, ModelCatalog.WORKSPACE, 1L, 1L),
                        ReviewModelCalls.Session.PRACTICE_PAGE,
                        handoff))
                .thenReturn(MentorDispatchFence.Admission.SENT)
                .thenReturn(MentorDispatchFence.Admission.ENDED)
                .thenReturn(MentorDispatchFence.Admission.BUSY);

        send(routing, call, handoff);
        assertThatThrownBy(() -> send(routing, call, handoff))
                .isInstanceOfSatisfying(
                        ProxyRoutingService.ModelRequestRefused.class,
                        refused -> assertThat(refused.busy()).isFalse());
        assertThatThrownBy(() -> send(routing, call, handoff))
                .isInstanceOfSatisfying(
                        ProxyRoutingService.ModelRequestRefused.class,
                        refused -> assertThat(refused.busy()).isTrue());
    }

    /** A mentor call that names no session of its review has no read for the fence to check, so it is never sent. */
    @Test
    void shouldEndAMentorRequestThatNamesNoSession() {
        var call =
                routed(new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, UUID.randomUUID(), 4, null, 1L));

        assertThatThrownBy(() -> send(routing, call, () -> {}))
                .isInstanceOfSatisfying(
                        ProxyRoutingService.ModelRequestRefused.class,
                        refused -> assertThat(refused.busy()).isFalse());
        verifyNoInteractions(mentorFence);
    }
}
