package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.EgressPolicy;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TurnCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class ProxyRequestPolicyTest extends BaseUnitTest {
    private static final ReviewPermission.May MAY = new ReviewPermission.May(Set.of(DataHandlingTier.IN_HOUSE));
    private static final UUID LEASE = UUID.fromString("508d958c-100e-594f-8b4e-6d5c60e59470");

    @Mock
    private EgressPolicy egress;

    @Mock
    private ReviewJobRepository jobs;

    @Mock
    private ConversationTurnAccess turns;

    @Mock
    private ReviewPermission permission;

    @Mock
    private RunModelRoutes routing;

    @Mock
    private ProductFeedbackDraftCalls drafts;

    @Mock
    private BoardReviewUse sharedWorkAi;

    @Mock
    private ReviewJobLifecycleService lifecycle;

    @Mock
    private AttemptCopyReceipts receipts;

    @Mock
    private ReviewRunKind reviewRuns;

    @Mock
    private ResultAdmissionService admissions;

    @Mock
    private MentorCallSources mentorCalls;

    @Mock
    private RunModelAdmission models;

    private ProxyRequestPolicy policy;
    private final UUID id = UUID.fromString("5f6696f2-1557-4ea1-b3d2-bfc338ae41bc");
    private final ModelTarget model = new ModelTarget(UsageFundingSource.INSTANCE, 7L, 8L, 1L);

    @BeforeEach
    void setUp() {
        policy = new ProxyRequestPolicy(
                drafts,
                mock(LlmModelResolver.class),
                egress,
                CallOwnerFixtures.owners(
                        ReviewCallFixtures.calls(jobs, permission, routing, lifecycle, receipts, reviewRuns),
                        TurnCallFixtures.calls(
                                turns,
                                mock(ConversationScopeFence.class),
                                mock(ConversationSandboxRevocations.class),
                                mock(AgentRuns.class),
                                routing),
                        MentorCallFixtures.calls(
                                mentorCalls,
                                mock(MentorDispatchFence.class),
                                routing,
                                models,
                                sharedWorkAi,
                                mock(ReviewSnapshotQuery.class),
                                mock(RunModelUsage.class),
                                admissions)));
    }

    private ProxyRouting request(UsageSourceType source) {
        return request(source, 0);
    }

    private ProxyRouting request(UsageSourceType source, int attempt) {
        return new ProxyRouting(
                "test",
                "openai-completions",
                "https://example.invalid",
                UsageFundingSource.INSTANCE,
                7L,
                8L,
                1L,
                new ProxyRouting.BilledAttempt(source, id, attempt, LEASE),
                source == UsageSourceType.CONVERSATION_TURN
                        ? null
                        : Instant.now().plusSeconds(60),
                null);
    }

    @Test
    void shouldRefuseASourceThatDoesNotBelongToTheAuthenticatedWorkspace() {
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verify(jobs).findCall(id, 1L);
        verifyNoInteractions(permission, routing);
    }

    @Test
    void shouldRecheckTheCurrentChoiceOnEveryModelRequest() {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        var job = RuntimeJobTestData.call(entity);
        when(jobs.findCall(id, 1L)).thenReturn(Optional.of(job));
        when(permission.ask(run(job))).thenReturn(MAY, new ReviewPermission.Never(Why.AI_CHOICE, null));
        when(routing.kindOf(1L, model)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isEqualTo(ProxyRefusal.AI_CHOICE);
    }

    /** A pause, and an end that every reader may learn, are left to the dispatch recheck, which ends the run with them. */
    @Test
    void shouldNameEachAnswerThatKeepsACallOfAReviewFromItsModel() {
        var job = reviewJob();
        var answers = new LinkedHashMap<ReviewPermission.Decision, @Nullable ProxyRefusal>();
        answers.put(
                new ReviewPermission.Never(Why.BOARD_REVIEWS_OFF, EndReason.BOARD_REVIEWS_OFF),
                ProxyRefusal.BOARD_REVIEWS_OFF);
        answers.put(new ReviewPermission.Never(Why.ERASED, null), ProxyRefusal.AI_CHOICE);
        answers.put(new ReviewPermission.Never(Why.AI_CHOICE, null), ProxyRefusal.AI_CHOICE);
        answers.put(new ReviewPermission.Never(Why.NOT_SERVED, EndReason.SWITCHED_OFF), null);
        answers.put(new ReviewPermission.Later(WaitReason.PAUSED), null);

        answers.forEach((answer, refusal) -> {
            when(permission.ask(run(job))).thenReturn(answer);
            assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB)))
                    .as(answer.toString())
                    .isEqualTo(refusal);
        });
    }

    @Test
    void shouldRefuseACallToAKindOfModelThatTheAnswerDoesNotAllow() {
        var job = reviewJob();
        when(permission.ask(run(job))).thenReturn(MAY);
        when(routing.kindOf(1L, model))
                .thenReturn(Optional.of(DataHandlingTier.CLOUD))
                .thenReturn(Optional.empty());

        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isEqualTo(ProxyRefusal.AI_CHOICE);
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB)))
                .as("a model that the workspace does not hold")
                .isEqualTo(ProxyRefusal.AI_CHOICE);
    }

    @Test
    void shouldThrowWhenTheBoardRuleCannotBeRead() {
        var job = reviewJob();
        when(permission.ask(run(job))).thenThrow(new IllegalStateException("read failed"));
        assertThatThrownBy(() -> policy.refusal(request(UsageSourceType.REVIEW_JOB)))
                .isInstanceOf(IllegalStateException.class);
    }

    /**
     * #5772: a call that the board switch refused ends its job with the rule's reason, so settlement never reads the
     * setting again. An admitted job is left to its next claim, which withholds its destinations; a job that already
     * ended keeps its ending.
     */
    @Test
    void shouldEndTheUnadmittedJobOfACallThatTheBoardRuleRefused() {
        var job = reviewJob();
        policy.sharedWorkRefused(request(UsageSourceType.REVIEW_JOB));
        verify(lifecycle).cancel(1L, job.id(), ReviewJobCancellationReason.BOARD_REVIEWS_OFF);

        when(lifecycle.cancel(1L, job.id(), ReviewJobCancellationReason.BOARD_REVIEWS_OFF))
                .thenThrow(new ReviewJobStateConflictException("finished"));
        policy.sharedWorkRefused(request(UsageSourceType.REVIEW_JOB));
    }

    @Test
    void shouldLeaveAnAdmittedJobToItsClaimWhenTheBoardRuleRefusesItsCall() {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        entity.setAdmissionAttempt(0);
        entity.setAdmissionDigest("admitted");
        when(jobs.findCall(id, 1L)).thenReturn(Optional.of(RuntimeJobTestData.call(entity)));

        policy.sharedWorkRefused(request(UsageSourceType.REVIEW_JOB));
        policy.sharedWorkRefused(request(UsageSourceType.CONVERSATION_TURN));

        verifyNoInteractions(lifecycle);
    }

    /**
     * Each call asks the people who wrote what the attempt captured. While the review has no seal, the attempt's run
     * goes back to the queue and spends a retry, so that its next attempt captures again.
     */
    @Test
    void shouldEndTheAttemptOfACallWhoseCaptureHoldsWordsOfAPersonWhoRefusesAi() {
        var job = reviewJob(null);
        when(receipts.writerRefusesAi(id, 1L, 2)).thenReturn(false, true);
        var current = request(UsageSourceType.REVIEW_JOB, job.attempt());

        assertThat(policy.refusal(current)).isNull();
        assertThat(policy.refusal(current)).isEqualTo(ProxyRefusal.INPUTS_OUTDATED);
        verifyNoInteractions(reviewRuns);

        policy.inputsOutdated(current);
        verify(reviewRuns)
                .requeue(
                        job.id(),
                        new AgentRunFence(job.runId(), job.workspaceId(), ReviewRunKind.epoch(job.attempt())),
                        AgentRuns.Charge.SPEND,
                        Duration.ZERO,
                        null);
    }

    /** A composition reads the capture that the review was sealed on, whichever attempt composes it. */
    @Test
    void shouldRefuseTheInputsOfASealedReviewWhenAWriterOfItsCaptureRefusesAi() {
        reviewJob(1);
        when(receipts.writerRefusesAi(id, 1L, 1)).thenReturn(false, true);

        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isEqualTo(ProxyRefusal.INPUTS_GONE);
        verify(receipts, never()).writerRefusesAi(id, 1L, 2);
        verifyNoInteractions(reviewRuns);
    }

    @Test
    void shouldRefuseAMentorCallWhenAWriterOfItsSealedReviewRefusesAi() {
        UUID review = UUID.randomUUID();
        var route = new ModelRoute(1L, 3L, UsageFundingSource.INSTANCE, DataHandlingTier.IN_HOUSE, model);
        when(sharedWorkAi.boardUse(1L, review, false))
                .thenReturn(new BoardReviewUse.Allowed(Set.of(DataHandlingTier.IN_HOUSE)));
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(route));
        when(routing.isSharedWorkModel(1L, model)).thenReturn(true);
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(mock(ModelPin.class)));

        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source(1L, 70L, review)));
        when(admissions.writerRefusesAi(1L, review)).thenReturn(false, true);
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.INPUTS_GONE);
    }

    /**
     * A mentor attempt's call of board work that the board switch refuses is refused as a review's is, before it reads
     * any member's choice (#5411 A7 stage 2).
     */
    @Test
    void shouldRefuseAMentorCallThatTheSharedWorkRuleRefuses() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source(1L, 70L, review)));
        when(sharedWorkAi.boardUse(1L, review, false)).thenReturn(BoardReviewUse.Refused.BOARD_REVIEWS_OFF);

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.BOARD_REVIEWS_OFF);
        verifyNoInteractions(permission, routing, turns, models);
    }

    /**
     * A board review's call is sent only on the model that its review routes to, read again for each call. No member's AI choice
     * is read for it.
     */
    @Test
    void shouldSendABoardReviewCallOnlyOnTheModelThatItsReviewRoutesTo() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source(1L, 70L, review)));
        when(sharedWorkAi.boardUse(1L, review, false))
                .thenReturn(new BoardReviewUse.Allowed(Set.of(DataHandlingTier.IN_HOUSE)));
        var route = new ModelRoute(1L, 3L, UsageFundingSource.INSTANCE, DataHandlingTier.IN_HOUSE, model);
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(route));
        when(routing.isSharedWorkModel(1L, model)).thenReturn(true, false);
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(mock(ModelPin.class)));

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verify(routing, never()).allowsInReview(anyLong(), any(), any());
        verifyNoInteractions(permission, turns);
    }

    @Test
    void shouldRefuseEveryOtherMentorCall() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0))
                .thenReturn(Optional.of(new MentorCallSources.Source(2L, 70L, review)))
                .thenReturn(Optional.empty());

        for (int call = 0; call < 2; call++)
            assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verifyNoInteractions(routing, models);
    }

    /** The second attempt of a permitted review; {@code admitted} is the attempt that sealed it, or null. */
    private ReviewJobRepository.ReviewJobCall reviewJob(@Nullable Integer admitted) {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        RuntimeJobTestData.attempt(entity, 2);
        entity.setRunId(LEASE);
        entity.start(Instant.EPOCH);
        if (admitted != null) {
            entity.setAdmissionAttempt(admitted);
            entity.setAdmissionDigest("admitted");
        }
        var job = RuntimeJobTestData.call(entity);
        when(jobs.findCall(id, 1L)).thenReturn(Optional.of(job));
        when(permission.ask(run(job))).thenReturn(MAY);
        when(routing.kindOf(1L, model)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        return job;
    }

    private static AgentRunRef run(ReviewJobRepository.ReviewJobCall job) {
        return new AgentRunRef(job.runId(), job.workspaceId());
    }

    private ReviewJobRepository.ReviewJobCall reviewJob() {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        var job = RuntimeJobTestData.call(entity);
        when(jobs.findCall(id, 1L)).thenReturn(Optional.of(job));
        return job;
    }

    @ParameterizedTest
    @EnumSource(
            value = UsageSourceType.class,
            names = {"PRACTICE_SCRIPT_DECISION", "PRACTICE_SCRIPT_EMBEDDING", "PRACTICE_SCRIPT_RERANKING"})
    void shouldRefuseHistoricalScriptSourcesWhenTheyAreUsedForANewCall(UsageSourceType source) {
        assertThat(policy.refusal(request(source))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verifyNoInteractions(jobs, turns, permission, routing);
    }

    /**
     * The dispatch grant decides a person's own call under its locks, so the policy reads no workspace rule for it. Only
     * a call that carries its lease credential is personal: the source alone names no person.
     */
    @Test
    void shouldLeaveAPersonalCallToItsDispatchGrant() {
        var credential = new PersonalAttemptCredential(
                20L, id, 2L, LEASE, new PersonalRoute(20L, 8L, 7L, DataHandlingTier.CLOUD, 9L, 100_000, 4_000));
        var request = new ProxyRouting(
                "personal",
                "openai-completions",
                "",
                UsageFundingSource.INSTANCE,
                7L,
                8L,
                null,
                ProxyRouting.BilledAttempt.ofPersonal(credential),
                Instant.now().plusSeconds(60),
                4_000L);

        assertThat(policy.refusal(request)).isNull();
        verifyNoInteractions(jobs, turns, permission, routing, mentorCalls, models, drafts);
        assertThatThrownBy(() ->
                        new ProxyRouting.BilledAttempt(UsageSourceType.PERSONAL_CONVERSATION, id, 2, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldUseTheDurableConversationTurnAccountNotASuppliedUserId() {
        when(turns.findAccountId(1L, id)).thenReturn(Optional.of(20L));
        when(routing.allows(1L, 20L, model)).thenReturn(false);
        assertThat(policy.refusal(request(UsageSourceType.CONVERSATION_TURN))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verify(routing).allows(1L, 20L, model);
        verifyNoInteractions(jobs, sharedWorkAi);
    }

    @Test
    void shouldPermitOnlyTheCurrentDisclosedInstanceDraftGeneration() {
        var request = new ProxyRouting(
                "draft",
                "openai-completions",
                "https://model.example",
                UsageFundingSource.INSTANCE,
                7L,
                8L,
                null,
                new ProxyRouting.BilledAttempt(UsageSourceType.PRODUCT_FEEDBACK_DRAFT, id, 3, null),
                Instant.now().plusSeconds(30),
                100L);
        when(drafts.waiting(id, 3))
                .thenReturn(Optional.of(
                        new ProductFeedbackDraftCalls.DraftCall(8L, "system", "report", 100, Instant.EPOCH)));
        assertThat(policy.refusal(request)).isNull();
        when(drafts.waiting(id, 3))
                .thenReturn(Optional.of(
                        new ProductFeedbackDraftCalls.DraftCall(9L, "system", "report", 100, Instant.EPOCH)));
        assertThat(policy.refusal(request)).isEqualTo(ProxyRefusal.AI_CHOICE);
        when(drafts.waiting(id, 3)).thenReturn(Optional.empty());
        assertThat(policy.refusal(request)).isEqualTo(ProxyRefusal.AI_CHOICE);
        verifyNoInteractions(jobs, turns, routing, permission);
    }

    @Test
    void shouldRefuseARequestWhenItCarriesNoWorkspace() {
        var request = new ProxyRouting(
                "test",
                "openai-completions",
                "https://example.invalid",
                UsageFundingSource.INSTANCE,
                7L,
                8L,
                null,
                new ProxyRouting.BilledAttempt(UsageSourceType.CONVERSATION_TURN, id, 0, LEASE),
                null,
                null);
        assertThat(policy.refusal(request)).isEqualTo(ProxyRefusal.AI_CHOICE);
        verifyNoInteractions(jobs, turns, routing, permission);
    }
}
