package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TurnCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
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
    private TeamAiReviewCheck teamAi;

    @Mock
    private ReviewJobLifecycleService lifecycle;

    @Mock
    private AttemptCopyReceipts receipts;

    @Mock
    private ReviewRunKind reviewRuns;

    @Mock
    private SealedAdmissions admissions;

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
                                teamAi,
                                mock(ReviewSnapshotQuery.class),
                                mock(RunModelUsage.class),
                                admissions)));
    }

    private ProxyRouting request(UsageSourceType source) {
        return new ProxyRouting(
                "test",
                "openai-completions",
                "https://example.invalid",
                UsageFundingSource.INSTANCE,
                7L,
                8L,
                1L,
                new ProxyRouting.BilledAttempt(source, id, 0, LEASE),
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
        answers.put(new ReviewPermission.Never(Why.TEAM_AI, EndReason.TEAM_AI_OFF), ProxyRefusal.TEAM_AI_NOT_PERMITTED);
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
    void shouldThrowWhenTheTeamAiRuleCannotBeRead() {
        var job = reviewJob();
        when(permission.ask(run(job))).thenThrow(new IllegalStateException("read failed"));
        assertThatThrownBy(() -> policy.refusal(request(UsageSourceType.REVIEW_JOB)))
                .isInstanceOf(IllegalStateException.class);
    }

    /**
     * #5772: a call that the team AI rule refused ends its job with the rule's reason, so settlement never reads the
     * setting again. An admitted job is left to its next claim, which withholds its destinations; a job that already
     * ended keeps its ending.
     */
    @Test
    void shouldEndTheUnadmittedJobOfACallThatTheTeamAiRuleRefused() {
        var job = reviewJob();
        policy.teamWorkRefused(request(UsageSourceType.REVIEW_JOB));
        verify(lifecycle).cancel(1L, job.id(), ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);

        when(lifecycle.cancel(1L, job.id(), ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED))
                .thenThrow(new ReviewJobStateConflictException("finished"));
        policy.teamWorkRefused(request(UsageSourceType.REVIEW_JOB));
    }

    @Test
    void shouldLeaveAnAdmittedJobToItsClaimWhenTheTeamAiRuleRefusesItsCall() {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        entity.setAdmissionAttempt(0);
        entity.setAdmissionDigest("admitted");
        when(jobs.findCall(id, 1L)).thenReturn(Optional.of(RuntimeJobTestData.call(entity)));

        policy.teamWorkRefused(request(UsageSourceType.REVIEW_JOB));
        policy.teamWorkRefused(request(UsageSourceType.CONVERSATION_TURN));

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

        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.REVIEW_JOB))).isEqualTo(ProxyRefusal.INPUTS_OUTDATED);
        verifyNoInteractions(reviewRuns);

        policy.inputsOutdated(request(UsageSourceType.REVIEW_JOB));
        verify(reviewRuns)
                .requeue(
                        job.id(),
                        new AgentRunFence(LEASE, 1L, ReviewRunKind.epoch(0)),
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

    /** The mentor's call of a person, a team and a work place asks the writers of the sealed review alike. */
    @Test
    void shouldRefuseAMentorCallWhenAWriterOfItsSealedReviewRefusesAi() {
        UUID review = UUID.randomUUID();
        var route = new ModelRoute(1L, 3L, UsageFundingSource.INSTANCE, DataHandlingTier.IN_HOUSE, model);
        when(teamAi.permits(1L, review)).thenReturn(true);
        when(routing.allowsInReview(1L, 5L, model)).thenReturn(true);
        when(routing.allowsInReview(1L, null, model)).thenReturn(true);
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(route));
        when(routing.isTeamModel(1L, model)).thenReturn(true);
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(mock(ModelPin.class)));

        for (var source : List.of(
                new MentorCallSources.Source.Personal(5L, 1L, review),
                new MentorCallSources.Source.Team(1L, UUID.randomUUID(), review),
                new MentorCallSources.Source.WorkPlace(1L, review))) {
            when(mentorCalls.source(id, 0)).thenReturn(Optional.of(source));
            when(admissions.writerRefusesAi(1L, review)).thenReturn(false, true);

            assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT)))
                    .as("%s", source)
                    .isNull();
            assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT)))
                    .as("%s", source)
                    .isEqualTo(ProxyRefusal.INPUTS_GONE);
        }
    }

    /**
     * A mentor attempt's call of team work that no team AI rule permits is refused as a review's is, before it reads
     * any member's choice (#5411 A7 stage 2).
     */
    @Test
    void shouldRefuseAMentorCallOfTeamWorkThatNoTeamAiRulePermits() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0))
                .thenReturn(Optional.of(new MentorCallSources.Source.Team(1L, UUID.randomUUID(), review)));
        when(teamAi.permits(1L, review)).thenReturn(false);

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT)))
                .isEqualTo(ProxyRefusal.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(permission, routing, turns, models);
    }

    /**
     * A team's call is sent only on the model that its review routes to, read again for each call. No member's AI choice
     * is read for it.
     */
    @Test
    void shouldSendATeamsReviewCallOnlyOnTheModelThatItsReviewRoutesTo() {
        UUID review = UUID.randomUUID();
        UUID team = UUID.randomUUID();
        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source.Team(1L, team, review)));
        when(teamAi.permits(1L, review)).thenReturn(true);
        var route = new ModelRoute(1L, 3L, UsageFundingSource.INSTANCE, DataHandlingTier.IN_HOUSE, model);
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(route));
        when(routing.isTeamModel(1L, model)).thenReturn(true, false);
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(mock(ModelPin.class)));

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verify(routing, never()).allowsInReview(anyLong(), any(), any());
        verifyNoInteractions(permission, turns);
    }

    /** A person's review call is sent only while a review job may put their work on its model, read for each call. */
    @Test
    void shouldSendAPersonalReviewCallOnlyWhileAReviewOfThePersonMayUseItsModel() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source.Personal(5L, 1L, review)));
        when(teamAi.permits(1L, review)).thenReturn(true);
        when(routing.allowsInReview(1L, 5L, model)).thenReturn(true, false);

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
    }

    /** A person's review of team work that no team AI rule permits is refused before their choice is read. */
    @Test
    void shouldRefuseAPersonalReviewCallOfTeamWorkThatNoTeamAiRulePermits() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0)).thenReturn(Optional.of(new MentorCallSources.Source.Personal(5L, 1L, review)));
        when(teamAi.permits(1L, review)).thenReturn(false);

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT)))
                .isEqualTo(ProxyRefusal.TEAM_AI_NOT_PERMITTED);
        verifyNoInteractions(routing);
    }

    /**
     * A work place's call has no member to ask: it is sent on its review's workspace while the team AI rules permit the
     * work and the workspace's own routing allows the model, and refused otherwise.
     */
    @Test
    void shouldSendAWorkPlacesCallOnlyOnItsWorkspaceWhileTheWorkspacePermitsItsModel() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0))
                .thenReturn(Optional.of(new MentorCallSources.Source.WorkPlace(1L, review)))
                .thenReturn(Optional.of(new MentorCallSources.Source.WorkPlace(1L, review)))
                .thenReturn(Optional.of(new MentorCallSources.Source.WorkPlace(1L, review)))
                .thenReturn(Optional.of(new MentorCallSources.Source.WorkPlace(2L, review)));
        when(teamAi.permits(1L, review)).thenReturn(true, true, false);
        when(routing.allowsInReview(1L, null, model)).thenReturn(true, false);

        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isNull();
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT)))
                .isEqualTo(ProxyRefusal.TEAM_AI_NOT_PERMITTED);
        assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verify(routing, times(2)).allowsInReview(1L, null, model);
    }

    /**
     * Every other mentor call is refused: a call on another workspace than its review's, a person's or a team's, a call
     * without a review, and a call whose lease no longer holds the attempt.
     */
    @Test
    void shouldRefuseEveryOtherMentorCall() {
        UUID review = UUID.randomUUID();
        when(mentorCalls.source(id, 0))
                .thenReturn(Optional.of(new MentorCallSources.Source.Team(2L, UUID.randomUUID(), review)))
                .thenReturn(Optional.of(new MentorCallSources.Source.Personal(5L, 2L, review)))
                .thenReturn(Optional.of(new MentorCallSources.Source.Personal(5L, 1L, null)))
                .thenReturn(Optional.empty());

        for (int call = 0; call < 4; call++)
            assertThat(policy.refusal(request(UsageSourceType.MENTOR_ATTEMPT))).isEqualTo(ProxyRefusal.AI_CHOICE);
        verifyNoInteractions(routing, models);
    }

    /** The second attempt of a permitted review; {@code admitted} is the attempt that sealed it, or null. */
    private ReviewJobRepository.ReviewJobCall reviewJob(@Nullable Integer admitted) {
        var entity = new ReviewJob();
        entity.setId(id);
        RuntimeJobTestData.initialize(entity, 1L);
        RuntimeJobTestData.attempt(entity, 2);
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
        verifyNoInteractions(jobs, teamAi);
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
                .thenReturn(Optional.of(new ProductFeedbackDraftCalls.DraftCall(8L, "system", "report", 100)));
        assertThat(policy.refusal(request)).isNull();
        when(drafts.waiting(id, 3))
                .thenReturn(Optional.of(new ProductFeedbackDraftCalls.DraftCall(9L, "system", "report", 100)));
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
