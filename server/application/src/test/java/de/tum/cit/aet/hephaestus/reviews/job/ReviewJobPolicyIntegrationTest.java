package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxClaims;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPool;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPools;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PrivateReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewHoldReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart.SourceWait;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.hibernate.SessionFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class ReviewJobPolicyIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private ReviewJobPurgeContributor reviewPurge;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private LlmAdmissionService admission;

    @Autowired
    private RunModelAdmission runModels;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ReviewJobAssignments frozenAssignments;

    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private Workspace workspace;
    private final ReviewMethodVerifier methods = mock(ReviewMethodVerifier.class);

    /** A pool with no one waiting. */
    private static LlmCallPools idleCalls() {
        return LlmCallPermitsTestFixtures.idle();
    }

    @BeforeEach
    void setUp() {
        // The claim offers the next run of every workspace, so no run of another test may wait.
        databaseTestUtils.cleanDatabase();
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("tier-" + UUID.randomUUID()));
        SandboxReviewClaims.answering(policy, true);
        when(policy.route(any(), any())).thenAnswer(invocation -> {
            ReviewJob selected = invocation.getArgument(0);
            var snapshot = ConfigSnapshot.fromJson(selected.getConfigSnapshot(), mapper);
            return bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            selected.getWorkspaceId(),
                            ModelPurpose.PRACTICE_REVIEW,
                            Objects.requireNonNull(snapshot.model().dataHandlingTier()))
                    .map(this::route);
        });
    }

    @Autowired
    private ApplicationContext context;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldWithholdWithoutAModelWhenACompositionRunIsClaimedPastTheRetryLimit(boolean hadModel) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        if (!hadModel) {
            started.job().setConfigSnapshot(ReviewJob.programConfig(null));
            jobs.saveAndFlush(started.job());
        }
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        var composing = Objects.requireNonNull(
                        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())))
                .orElseThrow();
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries() + 1, composing.id());

        var claimed = claimLeased(jobs.findById(job.getId()).orElseThrow()).orElseThrow();

        assertThat(claimed.job().isHeldBy(claimed.fence())).isTrue();
        assertThat(claimed.withholdOnly())
                .isEqualTo(hadModel ? CompositionStop.RETRIES_EXHAUSTED : CompositionStop.NO_MODEL);
    }

    /**
     * #5527 row 1: a queued team job that no team AI rule permits is cancelled before every refusal but erasure, also
     * with saved results, a member who declined and spent retries. Nothing is bound and no sandbox starts.
     */
    @Test
    void shouldCancelATeamJobThatNoTeamAiRulePermitsBeforeEveryOtherRefusal() {
        var job = queuedOf(binding(DataHandlingTier.IN_HOUSE), "team.item", false);
        defaultTeamRule();
        SandboxReviewClaims.answering(policy, false);
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries() + 2, job.getRunId());

        assertThat(claimLeased(job, teamClaims(true))).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
        // The text is the one that a team's review request refuses with: it lives beside the rule.
        assertThat(cancelled.getErrorMessage()).isEqualTo(TeamAiPermission.NOT_PERMITTED);
        assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
        verify(policy, never()).route(any(), any());
    }

    /** #5527 rows 8 and 15: a permitted team job is claimed as any other; a refused one never runs again by itself. */
    @Test
    void shouldClaimPermittedTeamWorkAndNeverRerunARefusedOne() {
        var binding = binding(DataHandlingTier.IN_HOUSE);
        var permitted = queuedOf(binding, "team.item", false);
        var claimed = claimLeased(permitted, teamClaims(false)).orElseThrow();
        assertThat(claimed.withholdOnly()).isNull();

        var refused = queuedOf(binding, "team.item", false);
        doReturn(true).when(policy).refusesTeamWork(anyLong(), any());
        assertThat(claimLeased(refused, teamClaims(false))).isEmpty();
        doReturn(false).when(policy).refusesTeamWork(anyLong(), any());
        assertThat(claimLeased(refused, teamClaims(false))).isEmpty();
        assertThat(jobs.findById(refused.getId()).orElseThrow().getCancellationReason())
                .isEqualTo(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
    }

    /**
     * P2 rows 3 and 3b check the current team mentor setting. While it is on, the claim accepts team work.
     * When an admin turns it off, the next job is cancelled with the team reason.
     * The job stays cancelled if the admin turns the setting on again.
     */
    @Test
    void shouldClaimTeamWorkWhileTheTeamMentorIsOnAndCancelTheNextJobOnceItIsOff() {
        var binding = binding(DataHandlingTier.IN_HOUSE);
        defaultTeamRule();
        teamMentor(true);
        var permitted = queuedOf(binding, "team.item", false);
        assertThat(claimLeased(permitted, teamClaims(false)).orElseThrow().withholdOnly())
                .isNull();

        teamMentor(false);
        var refused = queuedOf(binding, "team.item", false);
        assertThat(claimLeased(refused, teamClaims(false))).isEmpty();
        var cancelled = jobs.findById(refused.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);

        teamMentor(true);
        assertThat(claimLeased(refused, teamClaims(false))).isEmpty();
        assertThat(jobs.findById(refused.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
    }

    /**
     * #5527 row 9 covers a team audience review of other work where a developer declined AI.
     * The team rule refuses the review without revealing a member's choice.
     */
    @Test
    void shouldRefuseATeamAudienceJobForTheTeamRuleBeforeItsDevelopersChoice() {
        var job = queuedOf(binding(DataHandlingTier.IN_HOUSE), "scm.pull_request", true);
        defaultTeamRule();
        SandboxReviewClaims.answering(policy, false);

        assertThat(claimLeased(job, teamClaims(false))).isEmpty();

        assertThat(jobs.findById(job.getId()).orElseThrow().getCancellationReason())
                .isEqualTo(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
    }

    /** #5527 row 2 claims an admitted team composition only to withhold with the team cause, never NO_AI. */
    @Test
    void shouldWithholdAnAdmittedCompositionOfTeamWorkWithTheTeamCause() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        Optional<AgentRunRef> composition = Objects.requireNonNull(
                transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())));
        assertThat(composition)
                .as("the measured review hands on to its composition")
                .isPresent();
        doReturn(true).when(policy).refusesTeamWork(anyLong(), any());

        var claimed = claimLeased(jobs.findById(job.getId()).orElseThrow(), teamClaims(false))
                .orElseThrow();

        assertThat(claimed.withholdOnly()).isEqualTo(CompositionStop.TEAM_AI_NOT_PERMITTED);
    }

    /**
     * #5527 row 12: a team AI rule that cannot be read refuses nothing and records no team reason. The run waits and
     * spends a retry, so past the limit the job ends as any job that ran out of retries.
     */
    @Test
    void shouldPutBackAJobWhoseTeamAiRuleCannotBeReadUntilItsRetriesRunOut() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doThrow(new IllegalStateException("The rule cannot be read"))
                .when(policy)
                .refusesTeamWork(anyLong(), any());

        assertThat(claimLeased(job, teamClaims(false))).isEmpty();
        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getCancellationReason()).isNull();
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT available_at BETWEEN now() + interval '30 seconds' AND now() + interval '1 minute'"
                                + " FROM agent_run WHERE id=?",
                        Boolean.class,
                        job.getRunId()))
                .as("back after a minute")
                .isTrue();

        jdbc.update(
                "UPDATE agent_run SET attempt=?, available_at=now() WHERE id=?",
                runs().reviewRetries() + 1,
                job.getRunId());
        assertThat(claimLeased(waiting, teamClaims(false))).isEmpty();
        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getCancellationReason()).isNull();
    }

    @Test
    void shouldRecognizeAProgramWithoutAFeedbackModelAfterTheTimeLimitChanges() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var reviews = List.of(job.getReviewId());
        jdbc.update("""
            UPDATE review_job SET feedback_producer='LEGACY',
                config_snapshot=jsonb_build_object('programsOnly', true, 'timeoutSeconds', 600, 'feedback', config_snapshot)
            WHERE id=? AND workspace_id=?
            """, job.getId(), job.getWorkspaceId());
        assertThat(jobs.reviewsWithoutFeedbackModel(job.getWorkspaceId(), reviews))
                .isEmpty();

        jdbc.update(
                "UPDATE review_job SET config_snapshot=config_snapshot - 'feedback' WHERE id=? AND workspace_id=?",
                job.getId(),
                job.getWorkspaceId());
        assertThat(jobs.reviewsWithoutFeedbackModel(job.getWorkspaceId(), reviews))
                .containsExactly(job.getReviewId());
        assertThat(jobs.reviewsWithoutFeedbackModel(job.getWorkspaceId() + 1, reviews))
                .isEmpty();
    }

    @Test
    void shouldComposeOnlyForALegacyProducer() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        for (var producer : FeedbackProducer.values()) {
            jdbc.update("UPDATE review_job SET feedback_producer=? WHERE id=?", producer.name(), job.getId());
            var stored = jobs.findById(job.getId()).orElseThrow();
            assertThat(reviewRuns.composes(stored)).as(producer.name()).isEqualTo(producer == FeedbackProducer.LEGACY);
        }
    }

    @Test
    void shouldReportNoProducerBeforeTheSealAndStillComposeForTheJob() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));

        assertThat(jdbc.queryForObject(
                        "SELECT feedback_producer FROM review_job WHERE id=?", String.class, job.getId()))
                .as("the stored producer")
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT feedback_producer_reason FROM review_job WHERE id=?", String.class, job.getId()))
                .as("the stored reason")
                .isNull();
        var stored = jobs.findById(job.getId()).orElseThrow();
        assertThat(stored.getFeedbackProducer()).isNull();
        assertThat(reviewRuns.composes(stored))
                .as("an unsealed job composes as a LEGACY one")
                .isTrue();
    }

    @Test
    void shouldRefuseToComposeAReviewWhoseSealChoseTheMentor() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=?, feedback_producer='MENTOR' WHERE id=?",
                "a".repeat(64),
                job.getId());

        assertThatThrownBy(() ->
                        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE kind='REVIEW_COMPOSE' AND concurrency_key=?",
                        Integer.class,
                        ReviewRunKind.subject(job.getReviewId())))
                .isZero();
    }

    @Test
    void shouldCompleteAMentorReviewWhoseLeaseWasLostWithoutAModelOrAComposition() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=?, feedback_producer='MENTOR' WHERE id=?",
                "a".repeat(64),
                job.getId());
        Boolean requeued = transactions.execute(
                status -> reviewRuns.requeue(job.getId(), started.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null));
        assertThat(requeued).isTrue();

        assertThat(claimLeased(jobs.findById(job.getId()).orElseThrow()))
                .as("the claim ends the job instead of starting it")
                .isEmpty();

        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        assertThat(ended.getProcessingStatus()).isEqualTo(ProcessingStatus.PENDING);
        assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE kind='REVIEW_COMPOSE' AND concurrency_key=?",
                        Integer.class,
                        ReviewRunKind.subject(job.getReviewId())))
                .isZero();
    }

    @Test
    void shouldStartTheParentInTheTransactionThatLeasesTheJob() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        assertThat(parentStatus(job)).isEqualTo("QUEUED");

        assertThat(claimLeased(job)).isPresent();

        var claimed = jobs.findById(job.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(RuntimeJobTestData.runState(jdbc, claimed)).isEqualTo("LEASED");
        assertThat(parentStatus(job)).isEqualTo("RUNNING");
        assertThat(jdbc.queryForObject(
                        "SELECT checks->>'startedAt' FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        job.getWorkspaceId(),
                        job.getReviewId()))
                .isNotNull();
    }

    @ParameterizedTest
    @CsvSource({
        "CANCELLED, CANCELLED_BY_REQUESTER",
        "REPLACED, REPLACED",
        "SOURCES_MOVED, SOURCES_MOVED",
        "STALE_ROLLOUT_REVISION, STALE_ROLLOUT_REVISION",
        "CANCELLED_BY_ADMIN, REVIEW_ENDED"
    })
    void shouldCancelTheJobWithItsParentsStopWhenItsParentEndedBeforeTheClaim(
            String stop, ReviewJobCancellationReason expected) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        // The review's own cancellation never reached this job, as after a restart between its commit and listener.
        jdbc.update(
                "UPDATE review SET status='CANCELLED',completed_at=clock_timestamp(),stop_reason=? WHERE workspace_id=? AND id=?",
                stop,
                job.getWorkspaceId(),
                job.getReviewId());

        assertThat(claimLeased(job)).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason())
                .as("the job keeps the reason that its review recorded")
                .isEqualTo(expected);
        assertThat(cancelled.getStartedAt()).isNull();
        assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
        assertThat(parentStatus(job)).isEqualTo("CANCELLED");
        assertThat(claimLeased(job)).isEmpty();
    }

    /** An earlier release queued the composition of a closed review again, to read its comment and edit it. */
    @Test
    void shouldCancelAWaitingCompositionWhoseReviewIsComplete() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        transactions.executeWithoutResult(
                status -> assertThat(reviewRuns.continueToCompose(job.getId(), started.fence()))
                        .isPresent());
        jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=clock_timestamp() WHERE workspace_id=? AND id=?",
                job.getWorkspaceId(),
                job.getReviewId());
        UUID waiting = postedFeedbackWithReadback(job);
        var before = storedFeedback(waiting);

        assertThat(claimLeased(jobs.findById(job.getId()).orElseThrow())).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.REVIEW_ENDED);
        assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
        assertThat(parentStatus(job)).isEqualTo("COMPLETE");
        assertThat(storedFeedback(waiting)).isEqualTo(before);
    }

    /**
     * Posted feedback of the job's review as the last release left it when the composer could still correct the comment:
     * the composition has the provider's readback and no stop.
     */
    private UUID postedFeedbackWithReadback(ReviewJob job) {
        var item = jdbc.queryForMap(
                "SELECT item_id, item_kind FROM review WHERE workspace_id=? AND id=?",
                job.getWorkspaceId(),
                job.getReviewId());
        var developer = accounts.saveAndFlush(new Account("Developer"));
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')",
                job.getWorkspaceId(),
                developer.getId());
        var at = Instant.now();
        var posted = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(job.getWorkspaceId())
                .reviewId(job.getReviewId())
                .itemId((Long) item.get("item_id"))
                .itemKind((String) item.get("item_kind"))
                .developerId(Objects.requireNonNull(developer.getId()))
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Check the exception type.")
                .createdAt(at)
                .deliveredAt(at)
                .build();
        var copy = RetainedFeedbackTestData.posted(
                posted, FeedbackCopyKind.SUMMARY, 0, "PRR_posted", "https://github.com/review/posted");
        context.getBean(FeedbackRepository.class).saveAndFlush(posted);
        context.getBean(FeedbackCopyRepository.class).saveAndFlush(copy);
        jdbc.update("""
                UPDATE feedback SET composition=jsonb_build_object('readback', jsonb_build_array(jsonb_build_object(
                    'copyId', CAST(? AS text), 'status', 'FOUND', 'body', body, 'renderedBody', '<p>' || body || '</p>',
                    'anchor', NULL, 'resolved', false, 'outdated', false)))
                WHERE id=?
                """, copy.getId(), posted.getId());
        return posted.getId();
    }

    private String storedFeedback(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT jsonb_build_array(to_jsonb(f), to_jsonb(c))::text
                FROM feedback f JOIN feedback_copy c ON c.workspace_id=f.workspace_id AND c.feedback_id=f.id
                WHERE f.id=?
                """, String.class, id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EVENT", "REQUEST"})
    void shouldClaimAQueuedReviewAlthoughAReviewSettingThatIsNotAboutItChangedWhileItWaited(String origin) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        jdbc.update(
                "UPDATE review SET origin=?, rollout_revision=rollout_revision+1 WHERE workspace_id=? AND id=?",
                origin,
                job.getWorkspaceId(),
                job.getReviewId());

        assertThat(claimLeased(job)).isPresent();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @Test
    void shouldSkipAClaimWhileCancellationHoldsItsParentLock() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var claims = claimService(jobs);
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                assertThat(jdbc.queryForObject(
                                "SELECT status FROM review WHERE workspace_id=? AND id=? FOR UPDATE",
                                String.class,
                                job.getWorkspaceId(),
                                job.getReviewId()))
                        .isEqualTo("QUEUED");
                assertThat(CompletableFuture.supplyAsync(() -> claimLeased(job, claims), requests)
                                .orTimeout(10, TimeUnit.SECONDS)
                                .join())
                        .isEmpty();
            });
        }
        assertUnclaimed(job);
        assertThat(parentStatus(job)).isEqualTo("QUEUED");
    }

    /** Leases the job's run as its sandbox's pull does, and starts the job in the same transaction. */
    private Optional<ReviewJobClaimService.ClaimResult> claimLeased(ReviewJob job) {
        return claimLeased(job, claimService(jobs));
    }

    private Optional<ReviewJobClaimService.ClaimResult> claimLeased(ReviewJob job, ReviewJobClaimService claims) {
        UUID run = jobs.findById(job.getId()).orElseThrow().getRunId();
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, run));
        var kind = AgentRunKind.valueOf(Objects.requireNonNull(
                jdbc.queryForObject("SELECT kind FROM agent_run WHERE id=?", String.class, run)));
        return Objects.requireNonNull(transactions.execute(status -> agentRuns
                .claimSubject(job.getWorkspaceId(), subject, Set.of(kind))
                .flatMap(lease -> claims.claimLeased(lease.fence()).map(started -> {
                    // ReviewComposeSandboxKind#claimed starts a composition's window in its claim transaction.
                    if (lease.kind() == AgentRunKind.REVIEW_COMPOSE) claims.startCompositionWindow(lease);
                    return started;
                }))));
    }

    private int runAttempt(ReviewJob job) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT attempt FROM agent_run WHERE id=?", Integer.class, job.getRunId()));
    }

    private String runKind(ReviewJob job) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT kind FROM agent_run WHERE id=?",
                String.class,
                jobs.findById(job.getId()).orElseThrow().getRunId()));
    }

    @Test
    void shouldFailAnAttemptWhosePreparationCannotSucceedWithOnlyItsBoundedDiagnosis() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var failure = new JobPreparationException(
                JobPreparationException.Reason.REVIEW_RANGE_UNAVAILABLE, "token=private path=/private/repository");

        results(new SimpleMeterRegistry())
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        var failed = jobs.findById(job.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getErrorMessage()).isNotBlank().doesNotContain("private");
        var diagnosis = Objects.requireNonNull(failed.getCapture()).path("preparationFailure");
        assertThat(diagnosis.path("stage").asString()).isEqualTo("INPUTS");
        assertThat(diagnosis.path("reason").asString()).isEqualTo("REVIEW_RANGE_UNAVAILABLE");
        assertThat(diagnosis.toString()).doesNotContain("private");
        assertThat(RuntimeJobTestData.runState(jdbc, failed)).isEqualTo("ENDED");
    }

    /**
     * A file kind that Hephaestus cannot read and an invalid stored record fail on every attempt, so neither spends a
     * retry. Only the invalid record counts as a refusal, because only a repair helps it.
     */
    @ParameterizedTest
    @CsvSource({"UNREADABLE_FILE_KIND, 0", "STORED_RECORD_INVALID, 1"})
    void shouldFailAnAttemptWhoseCaptureNoRetryCanPassWithoutARequeue(ItemCaptureCode code, double refusals) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var failure = new ItemCaptureException(code, "unreadable: eventId=9");

        results(metrics)
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        var failed = jobs.findById(job.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(RuntimeJobTestData.runState(jdbc, failed)).isEqualTo("ENDED");
        var diagnosis = Objects.requireNonNull(failed.getCapture()).path("preparationFailure");
        assertThat(diagnosis.path("reason").asString()).isEqualTo("REQUIRED_SOURCE_COLLECTION_FAILED");
        assertThat(diagnosis.path("captureCode").asString()).isEqualTo(code.name());
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "preparation")
                        .count())
                .isZero();
        assertThat(metrics.counter(
                                CoreMetrics.PRACTICE_REVIEW_REFUSED,
                                "phase",
                                "execution",
                                "reason",
                                "STORED_RECORD_INVALID")
                        .count())
                .isEqualTo(refusals);
    }

    /**
     * A call that finds a refusing writer in the attempt's capture puts the review back for an attempt that captures
     * again. Each return spends a retry, so a review whose every capture is refused ends.
     */
    @Test
    void shouldEndAReviewWhoseCapturesHoldWordsOfAPersonWhoRefusesAiEachTime() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        UUID run = Objects.requireNonNull(job.getRunId());
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries() - 1, run);
        var routes = mock(RunModelRoutes.class);
        when(routes.kindOf(anyLong(), any())).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        var calls = ReviewCallFixtures.calls(
                jobs,
                SandboxReviewClaims.permission(context, policy, mock(ReviewJobAssignments.class)),
                routes,
                mock(ReviewJobLifecycleService.class),
                context.getBean(AttemptCopyReceipts.class),
                reviewRuns,
                Objects.requireNonNull(transactions.getTransactionManager()));
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 1L, job.getWorkspaceId());
        writerWhoRefusesAi();

        for (int refusal = 1; refusal <= 2; refusal++) {
            var fence = claimLeased(jobs.findById(job.getId()).orElseThrow())
                    .orElseThrow()
                    .fence();
            var call = new CallAttempt(
                    CallSource.REVIEW, job.getId(), ReviewRunKind.attempt(fence.epoch()), run, job.getWorkspaceId());
            assertThat(calls.refusal(call, model)).as("nothing captured yet").isNull();
            jdbc.update(
                    "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',"
                            + "jsonb_build_object('attempt',CAST(? AS integer),'identities',CAST(? AS jsonb),"
                            + "'writers',CAST(? AS jsonb)))",
                    UUID.randomUUID(),
                    job.getWorkspaceId(),
                    job.getId(),
                    call.number(),
                    WRITER,
                    WRITER);

            assertThat(calls.refusal(call, model)).isEqualTo(AttemptCallScope.Refusal.INPUTS_OUTDATED);
            calls.inputsOutdated(call);
            // A second call of the same attempt finds it ended, and changes nothing.
            calls.inputsOutdated(call);

            var waiting = jobs.findById(job.getId()).orElseThrow();
            assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isEqualTo(runs().reviewRetries() - 1 + refusal);
            assertThat(waiting.getCancellationReason()).isNull();
            makeAvailable(run);
            jdbc.update("DELETE FROM person_evidence_copy WHERE job_id=?", job.getId());
        }

        assertThat(claimLeased(jobs.findById(job.getId()).orElseThrow())).isEmpty();
        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getCancellationReason()).isNull();
        assertThat(ended.getErrorMessage()).isEqualTo(ReviewRunKind.RETRIES_EXHAUSTED);
    }

    private static final String WRITER = """
            [{"providerType":"GITLAB","providerOrigin":"https://refusing-writer.example","subject":"42","teamId":null}]
            """;

    private void writerWhoRefusesAi() {
        var account = new Account("Writer");
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        var link = new Identity();
        link.setAccount(accounts.saveAndFlush(account));
        link.setProviderId(Objects.requireNonNull(context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://refusing-writer.example"))
                .getId()));
        link.setProviderUserKey("42");
        context.getBean(IdentityRepository.class).saveAndFlush(link);
    }

    @Test
    void shouldRequeueAnAttemptWhoseSourceIsNotReadyYetAndSpendARetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var failure = new ReviewSourceNotReadyException("the pushed commit is not synced yet");

        results(metrics)
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.runState(jdbc, waiting)).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject("SELECT attempt FROM agent_run WHERE id=?", Integer.class, job.getRunId()))
                .isEqualTo(1);
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "preparation")
                        .count())
                .isEqualTo(1);
    }

    /** The evidence folder and the capture of the work each have their own answer for a source that is not ready. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHoldAnAttemptThatCouldNotReadItsSourceBecauseTheProviderPausedTheTool(boolean captures) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var paused = mock(ReviewRunKind.class, delegatesTo(reviewRuns));
        doReturn(true).when(paused).toolPaused(any());
        var failure = captures
                ? new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "the repository could not be read")
                : new ReviewSourceNotReadyException("the repository could not be read");

        results(new SimpleMeterRegistry(), null, mock(ResultAdmissionService.class), paused)
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, waiting)).isEqualTo(AgentRunHold.SOURCE_PAUSED.name());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(RuntimeJobTestData.availableAt(jdbc, waiting))
                .isAfter(Instant.now().plus(Duration.ofMinutes(50)));

        worksAgain(job.getWorkspaceId(), IntegrationKind.SLACK);
        assertThat(RuntimeJobTestData.hold(jdbc, job))
                .as("Slack says nothing about the suspension of GitHub")
                .isEqualTo(AgentRunHold.SOURCE_PAUSED.name());

        worksAgain(job.getWorkspaceId(), IntegrationKind.GITHUB);
        var released = jobs.findById(job.getId()).orElseThrow();
        assertThat(RuntimeJobTestData.hold(jdbc, released)).isNull();
        assertThat(RuntimeJobTestData.availableAt(jdbc, released)).isBeforeOrEqualTo(Instant.now());
    }

    private void worksAgain(long workspaceId, IntegrationKind kind) {
        transactions.executeWithoutResult(status ->
                context.publishEvent(new ConnectionAccessRestoredEvent(0, workspaceId, kind, 1, true, Instant.now())));
    }

    @Test
    void shouldEndAnAttemptWhoseWorkspaceNoAttemptCanPrepareWithoutSpendingARetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var receivedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(20);
        jdbc.update(
                "UPDATE review_job SET execution_started_at = ? WHERE id = ? AND workspace_id = ?",
                Timestamp.from(receivedAt.minusSeconds(10)),
                job.getId(),
                job.getWorkspaceId());

        var results = results(metrics);
        transactions.executeWithoutResult(
                status -> results.invalidCapture(jobs.findById(job.getId()).orElseThrow(), fence));
        var failed = jobs.findById(job.getId()).orElseThrow();
        assertThat(failed.getStatus())
                .as("another attempt would meet the same cause, so none runs")
                .isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getCapture().path("preparationFailure").path("stage").asString())
                .isEqualTo("WORKSPACE");
        assertThat(RuntimeJobTestData.spent(jdbc, failed))
                .as("it spends no retry")
                .isZero();
        assertThat(RuntimeJobTestData.runState(jdbc, failed)).isEqualTo("ENDED");
        assertThat(metrics.find(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED).counters())
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }

    @ParameterizedTest
    @ValueSource(longs = {60, 3600})
    void shouldWaitWithoutSpendingARetryWhenTheProviderReturns502(long unavailableForSeconds) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        jdbc.update(
                "UPDATE review_job SET admitted_at=clock_timestamp() - make_interval(secs => ?) WHERE id=?",
                unavailableForSeconds,
                job.getId());
        var metrics = new SimpleMeterRegistry();
        var unanswered = results(metrics, new ModelCallFailure("upstream_status", 502));

        assertThat(transactions.<Boolean>execute(_ -> unanswered.waitForAvailability(
                        jobs.findById(job.getId()).orElseThrow(), fence, "PROVIDER_UNAVAILABLE")))
                .isTrue();

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getAdmissionDigest()).isNull();
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT available_at > clock_timestamp() FROM agent_run WHERE id=?",
                        Boolean.class,
                        job.getRunId()))
                .isTrue();
    }

    @Test
    void shouldCountARateLimitedAttemptApartAndSpendNoRetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var limited = results(metrics, new ModelCallFailure("upstream_status", 429));

        unavailable(limited, job, fence, "PROVIDER_UNAVAILABLE");

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "rate_limited")
                        .count())
                .isEqualTo(1);
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "provider_unreachable")
                        .count())
                .isZero();
    }

    @Test
    void shouldEndAReviewThatNoModelCallAnsweredPastItsOutageWindowAsProviderUnavailable() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        jdbc.update(
                "UPDATE review_job SET (submitted_at, admitted_at) = (SELECT t, t FROM (SELECT clock_timestamp()"
                        + " - make_interval(secs => ?) AS t) since) WHERE id=?",
                runs().modelOutageWindow().plusMinutes(1).toSeconds(),
                job.getId());
        var metrics = new SimpleMeterRegistry();
        var unanswered = results(metrics, new ModelCallFailure("upstream_stalled", null));

        unavailable(unanswered, job, fence, "PROVIDER_UNAVAILABLE");

        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.PROVIDER_UNAVAILABLE);
        assertThat(ended.getAdmissionDigest())
                .as("it admitted nothing about the work")
                .isNull();
        assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "provider_unreachable")
                        .count())
                .isZero();
    }

    @Test
    void shouldCountTheOutageWindowFromTheReviewsAdmissionNotFromItsSubmission() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        // The review waited for its pool longer than the window, but its pool admitted it just now.
        jdbc.update(
                "UPDATE review_job SET submitted_at=clock_timestamp() - make_interval(secs => ?) WHERE id=?",
                runs().modelOutageWindow().plusMinutes(1).toSeconds(),
                job.getId());
        var unanswered = results(new SimpleMeterRegistry(), new ModelCallFailure("upstream_stalled", null));

        unavailable(unanswered, job, fence, "PROVIDER_UNAVAILABLE");

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting))
                .as("an outage spends no retry")
                .isZero();
    }

    @Test
    void shouldKeepSavedPracticesThroughAnOutageAndWithholdTheRestPastItsWindow() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var admission = mock(ResultAdmissionService.class);
        when(admission.hasSavedResults(any())).thenReturn(true);
        var stalled = new ModelCallFailure("upstream_stalled", null);

        unavailable(results(new SimpleMeterRegistry(), stalled, admission), job, fence, "PROVIDER_UNAVAILABLE");

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus())
                .as("inside the window it waits, keeping what it staged")
                .isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        verify(admission, never()).finishInterrupted(any(), any());

        jdbc.update("UPDATE agent_run SET available_at=clock_timestamp() WHERE id=?", waiting.getRunId());
        var again = claimLeased(waiting).orElseThrow().fence();
        jdbc.update(
                "UPDATE review_job SET (submitted_at, admitted_at) = (SELECT t, t FROM (SELECT clock_timestamp()"
                        + " - make_interval(secs => ?) AS t) since) WHERE id=?",
                runs().modelOutageWindow().plusMinutes(1).toSeconds(),
                job.getId());
        unavailable(results(new SimpleMeterRegistry(), stalled, admission), waiting, again, "PROVIDER_UNAVAILABLE");

        verify(admission).finishInterrupted(any(), eq(ReviewStopReason.PROVIDER_UNAVAILABLE));
    }

    /** A revoked key, or the end of our own capacity lease: the sandbox reports no reply, but no outage caused it. */
    @ParameterizedTest
    @CsvSource({"upstream_status, 401", "capacity_lease_ended,"})
    void shouldSpendARetryWhenNoReplyCameForAnotherCauseThanAnOutage(String kind, @Nullable Integer status) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var refused = results(metrics, new ModelCallFailure(kind, status));

        unavailable(refused, job, fence, "PROVIDER_UNAVAILABLE");

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting))
                .as("it spends a retry")
                .isEqualTo(1);
    }

    @Test
    void shouldWaitForTheServerWithoutSpendingARetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var metrics = new SimpleMeterRegistry();
        var unreached = results(metrics, new ModelCallFailure("upstream_stalled", null));

        unavailable(unreached, job, fence, "SERVER_UNAVAILABLE");

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
    }

    @Test
    void shouldContinueACompositionThatTheProviderLeftUnansweredOnAFreshRunWithoutSpendingARetry() {
        var claim = composing();
        int spent = RuntimeJobTestData.spent(jdbc, claim.job());
        var deadline = runDeadline(claim.fence().runId());
        var metrics = new SimpleMeterRegistry();

        assertThat(handOn(claim, new ModelCallFailure("WebClientRequestException", null), metrics))
                .isTrue();

        var waiting = jobs.findById(claim.job().getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getRunId())
                .as("a fresh run continues it")
                .isNotEqualTo(claim.fence().runId());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isEqualTo(spent);
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "provider_unreachable")
                        .count())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT deadline FROM agent_run WHERE id=?", Timestamp.class, waiting.getRunId()))
                .as("the fresh run waits in the queue with no deadline")
                .isNull();

        jdbc.update("UPDATE agent_run SET available_at=clock_timestamp() WHERE id=?", waiting.getRunId());
        var continued = claimLeased(waiting).orElseThrow();
        assertThat(continued.fence().runId()).isEqualTo(waiting.getRunId());
        assertThat(runDeadline(continued.fence().runId()))
                .as("its claim starts its own work deadline")
                .isAfter(deadline);
    }

    @Test
    void shouldContinueARateLimitedCompositionWithoutSpendingARetryAndCountItApart() {
        var claim = composing();
        int spent = RuntimeJobTestData.spent(jdbc, claim.job());
        var metrics = new SimpleMeterRegistry();

        assertThat(handOn(claim, new ModelCallFailure("upstream_status", 429), metrics))
                .isTrue();

        var waiting = jobs.findById(claim.job().getId()).orElseThrow();
        assertThat(waiting.getRunId()).isNotEqualTo(claim.fence().runId());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isEqualTo(spent);
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "rate_limited")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldSpendARetryWhenTheProviderAnsweredTheCompositionsFailedCall() {
        var claim = composing();
        int spent = RuntimeJobTestData.spent(jdbc, claim.job());
        var metrics = new SimpleMeterRegistry();

        assertThat(handOn(claim, new ModelCallFailure("upstream_status", 400), metrics))
                .isTrue();

        var retry = jobs.findById(claim.job().getId()).orElseThrow();
        assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(retry.getRunId()).isNotEqualTo(claim.fence().runId());
        assertThat(RuntimeJobTestData.spent(jdbc, retry)).isEqualTo(spent + 1);
        assertThat(metrics.find(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED).counters().stream()
                        .mapToDouble(Counter::count)
                        .sum())
                .isZero();
    }

    @Test
    void shouldSpendARetryWhenACompositionHandsOnForAnotherCauseAfterATransientOutage() {
        var claim = composing();
        int spent = RuntimeJobTestData.spent(jdbc, claim.job());
        var metrics = new SimpleMeterRegistry();
        // A 503 that the loop retried, then a hand-on for its deadline: the outage did not stop the composition.
        assertThat(handOn(claim, new ModelCallFailure("upstream_status", 503), metrics, false))
                .isTrue();

        var waiting = jobs.findById(claim.job().getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getRunId())
                .as("a spent retry continues on a fresh run")
                .isNotEqualTo(claim.fence().runId());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isEqualTo(spent + 1);
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "provider_unreachable")
                        .count())
                .isZero();
    }

    @Test
    void shouldEndACompositionThatTheProviderLeftUnansweredPastItsOutageWindowAsProviderUnavailable() {
        var claim = composing();
        jdbc.update(
                "UPDATE review_job SET (submitted_at, admitted_at) = (SELECT t, t FROM (SELECT clock_timestamp()"
                        + " - make_interval(secs => ?) AS t) since) WHERE id=?",
                runs().modelOutageWindow().plusMinutes(1).toSeconds(),
                claim.job().getId());
        var metrics = new SimpleMeterRegistry();

        assertThat(handOn(claim, new ModelCallFailure("upstream_stalled", null), metrics))
                .isTrue();

        var ended = jobs.findById(claim.job().getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.PROVIDER_UNAVAILABLE);
        assertThat(ended.getAdmissionDigest()).as("its admitted results stay").isNotNull();
        assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
        assertThat(metrics.counter(AgentMetrics.AGENT_JOB_INFRA_RETRY_REQUEUED, "cause", "provider_unreachable")
                        .count())
                .isZero();
    }

    /** The claim of the run that composes an admitted review. */
    private ReviewJobClaimService.ClaimResult composing() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        Optional<AgentRunRef> composition = Objects.requireNonNull(
                transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())));
        assertThat(composition)
                .as("the measured review hands on to its composition")
                .isPresent();
        return claimLeased(jobs.findById(job.getId()).orElseThrow()).orElseThrow();
    }

    /** Ends the composition claim after a provider failure with {@code latestFailure} as the last failure. */
    private boolean handOn(
            ReviewJobClaimService.ClaimResult claim, ModelCallFailure latestFailure, SimpleMeterRegistry metrics) {
        return handOn(claim, latestFailure, metrics, true);
    }

    /** @param providerFailure whether a provider failure caused the server to close the attempt */
    private boolean handOn(
            ReviewJobClaimService.ClaimResult claim,
            ModelCallFailure latestFailure,
            SimpleMeterRegistry metrics,
            boolean providerFailure) {
        var outages = outages(metrics, latestFailure);
        var job = jobs.findById(claim.job().getId()).orElseThrow();
        return Boolean.TRUE.equals(
                transactions.execute(status -> outages.handOnComposition(job, claim.fence(), providerFailure)));
    }

    private Instant runDeadline(UUID runId) {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT deadline FROM agent_run WHERE id=?", Timestamp.class, runId))
                .toInstant();
    }

    private ProviderOutages outages(SimpleMeterRegistry metrics, @Nullable ModelCallFailure latestFailure) {
        var usage = mock(RunModelUsage.class, CALLS_REAL_METHODS);
        when(usage.latestFailure(anyLong(), any(), anyInt())).thenReturn(latestFailure);
        return new ProviderOutages(reviewRuns, usage, runs(), metrics);
    }

    @Test
    void shouldEndTheRunAtTheWorkDeadlineWithoutSpendingARetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(),
                        job.getWorkspaceId(),
                        ReviewRunKind.subject(job.getReviewId()),
                        AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                0);
        var sandbox = reviewSandboxRuns(claimService(jobs), results(new SimpleMeterRegistry()));
        transactions.executeWithoutResult(status -> sandbox.end(run, SandboxRunKind.Outcome.HANDED_ON, "DEADLINE"));
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.TIMED_OUT);
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id=?", String.class, fence.runId()))
                .isEqualTo("DEADLINE");
    }

    @Test
    void shouldEndAnAttemptWhenTheServerRecordedItsOwnError() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var claimed = jobs.findById(job.getId()).orElseThrow();
        transactions.executeWithoutResult(status -> jobs.recordDiagnosis(
                job.getId(),
                job.getWorkspaceId(),
                claimed.getAttempt(),
                fence.runId(),
                AttemptServerErrors.SERVER_ERROR_KEY,
                mapper.createObjectNode()
                        .put("attempt", claimed.getAttempt())
                        .put("request", "ADMIT")
                        .put("kind", "DATABASE")
                        .toString()));
        unavailable(results(new SimpleMeterRegistry()), job, fence, "SERVER_UNAVAILABLE");
        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getErrorMessage()).contains("admitted the results");
    }

    private void unavailable(ReviewAttemptResults results, ReviewJob job, AgentRunFence fence, String cause) {
        transactions.executeWithoutResult(
                status -> results.waitForAvailability(jobs.findById(job.getId()).orElseThrow(), fence, cause));
    }

    @Test
    void shouldRefuseAnAttemptWhoseWorkspaceExceedsItsBudgetAndEndItsRun() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var failure = new WorkspaceBudgetExceededException(2048, 1024);

        results(new SimpleMeterRegistry())
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        var refused = jobs.findById(job.getId()).orElseThrow();
        assertThat(refused.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        var output = Objects.requireNonNull(refused.getOutput());
        assertThat(refused.getOutcome()).isEqualTo(RefusalOutcome.WORKSPACE_REFUSED);
        assertThat(output.has("outcome")).isFalse();
        assertThat(output.path("reasonCode").asString()).isEqualTo("WORKSPACE_BUDGET_EXCEEDED");
        assertThat(refused.getCapture() == null
                        || refused.getCapture().path("preparationFailure").isMissingNode())
                .isTrue();
        assertThat(RuntimeJobTestData.runState(jdbc, refused)).isEqualTo("ENDED");
    }

    /**
     * An attempt that stops before it measures seals what earlier attempts staged, as the end of a sandbox does, and
     * withholds each open practice with a reason that the next edge carries when one applies: a version that is no
     * longer readable never ran the practice, and a workspace over its budget is more than a sandbox holds. Any other
     * stop keeps its own failure.
     */
    @ParameterizedTest
    @CsvSource({
        "VERSION_UNAVAILABLE, NOT_RUN",
        "SOURCE_TOO_LARGE, EVIDENCE_TOO_LARGE",
        "CONTRACT_INVALID, PREPARATION_FAILED",
        "UNREADABLE_FILE_KIND, READINESS_REFUSED",
        "STORED_RECORD_INVALID, PREPARATION_FAILED",
        "WORKSPACE_BUDGET, EVIDENCE_TOO_LARGE"
    })
    void shouldSealSavedWorkWithACarriedReasonWhenTheAttemptStopsBeforeItMeasures(
            String cause, ReviewStopReason expected) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var admission = mock(ResultAdmissionService.class);
        when(admission.hasSavedResults(any())).thenReturn(true);
        RuntimeException failure = switch (cause) {
            case "VERSION_UNAVAILABLE" -> new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "moved");
            case "SOURCE_TOO_LARGE" -> new ItemCaptureException(ItemCaptureCode.SOURCE_TOO_LARGE, "too large");
            case "UNREADABLE_FILE_KIND" -> new ItemCaptureException(ItemCaptureCode.UNREADABLE_FILE_KIND, "binary");
            case "STORED_RECORD_INVALID" ->
                new ItemCaptureException(ItemCaptureCode.STORED_RECORD_INVALID, "invalid: eventId=9");
            case "WORKSPACE_BUDGET" -> new WorkspaceBudgetExceededException(2048, 1024);
            default ->
                new JobPreparationException(
                        JobPreparationException.Reason.INPUT_CONTRACT_INVALID, "a contract no attempt meets");
        };

        results(new SimpleMeterRegistry(), null, admission)
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        verify(admission).finishInterrupted(any(), eq(expected));
        var ended = jobs.findById(job.getId()).orElseThrow();
        assertThat(ended.getStatus())
                .as("a seal that admitted nothing leaves the job to its terminal path")
                .isEqualTo(ReviewJobStatus.FAILED);
        assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
    }

    @Test
    void shouldSealNothingWhenAnAttemptThatSavedNothingStopsBeforeItMeasures() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var fence = claimLeased(job).orElseThrow().fence();
        var admission = mock(ResultAdmissionService.class);
        var failure = new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "moved");

        results(new SimpleMeterRegistry(), null, admission)
                .unprepared(
                        jobs.findById(job.getId()).orElseThrow(),
                        fence,
                        PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure),
                        failure);

        verify(admission, never()).finishInterrupted(any(), any());
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.FAILED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepSavedPracticesWhenTheWorkflowFailsAtTheRetryLimit(boolean atLimit) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        int spent = runs().reviewRetries() - (atLimit ? 0 : 1);
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", spent, job.getRunId());
        var fence = claimLeased(job).orElseThrow().fence();
        var admission = mock(ResultAdmissionService.class);
        when(admission.hasSavedResults(any())).thenReturn(true);
        var results = results(new SimpleMeterRegistry(), null, admission);
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(),
                        job.getWorkspaceId(),
                        ReviewRunKind.subject(job.getReviewId()),
                        AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                spent);
        var sandbox = reviewSandboxRuns(claimService(jobs), results);
        transactions.executeWithoutResult(
                status -> sandbox.end(run, SandboxRunKind.Outcome.HANDED_ON, "WORKFLOW_FAILED", "The program failed."));
        if (atLimit) {
            verify(admission).finishInterrupted(any(), eq(ReviewStopReason.EXECUTION_INCOMPLETE));
        } else {
            verify(admission, never()).finishInterrupted(any(), any());
            assertThat(RuntimeJobTestData.spent(jdbc, jobs.findById(job.getId()).orElseThrow()))
                    .isEqualTo(spent + 1);
        }
    }

    @Test
    void shouldStartTheJobOfARunThatItsSandboxLeasedInTheSameTransaction() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));

        assertThat(claimLeased(job)).isPresent();

        var claimed = jobs.findById(job.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(RuntimeJobTestData.runState(jdbc, claimed)).isEqualTo("LEASED");
        assertThat(parentStatus(job)).isEqualTo("RUNNING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldHydrateAWideClaimOnceAndRecheckSuppressionAtBinding(boolean suppressAtBinding) {
        var binding = binding(DataHandlingTier.IN_HOUSE);
        var job = queuedOf(binding, "scm.pull_request", false);
        withThirtyTwoPractices(job);
        var assignments = spy(frozenAssignments);
        var routing = mock(RunModelRoutes.class);
        when(routing.routeForPeople(anyLong(), any(), any())).thenReturn(Optional.of(route(binding)));
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(anyLong())).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var sources = mock(SourceSuppressions.class);
        var sourceReads = new AtomicInteger();
        when(sources.cause(anyLong(), any(), anyLong()))
                .thenAnswer(ignored -> sourceReads.incrementAndGet() == 3 && suppressAtBinding
                        ? SourceSuppression.PERSON_RESTRICTED
                        : SourceSuppression.NONE);
        var realPolicy = new ReviewMemberAiPolicy(
                routing,
                runModels,
                preferences,
                mock(Removals.class),
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(PrivateReviewRequesters.class));
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var claims = new ReviewJobClaimService(
                jobs,
                realPolicy,
                SandboxReviewClaims.permission(context, realPolicy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);

        var statistics = context.getBean(EntityManagerFactory.class)
                .unwrap(SessionFactory.class)
                .getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long before = statistics.getPrepareStatementCount();
            var result = claimLeased(job, claims);
            assertThat(statistics.getPrepareStatementCount() - before)
                    .as("Hibernate statements for the claim, including writes, with external policy reads stubbed")
                    .isLessThanOrEqualTo(67);
            assertThat(result.isPresent()).isEqualTo(!suppressAtBinding);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }

        verify(assignments, times(1)).load(any(ReviewJob.class));
        assertThat(sourceReads.get())
                .as("one read of the shared work for each check, not one for each practice")
                .isEqualTo(suppressAtBinding ? 3 : 4);
        verify(routing, times(suppressAtBinding ? 1 : 2)).routeForPeople(anyLong(), any(), any());
        if (suppressAtBinding) {
            var cancelled = jobs.findById(job.getId()).orElseThrow();
            assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
            assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
        }
    }

    @Test
    void shouldEndTheRunWithItsJobWhenASandboxLeasesTheRunOfACancelledReview() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        jdbc.update(
                "UPDATE review SET status='CANCELLED',completed_at=clock_timestamp(),stop_reason='CANCELLED' WHERE workspace_id=? AND id=?",
                job.getWorkspaceId(),
                job.getReviewId());

        assertThat(claimLeased(job)).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
    }

    @Test
    void shouldPutTheRunBackWithoutSpendingAnAttemptWhileALifecycleWriteHoldsItsReview() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=? FOR UPDATE",
                        String.class,
                        job.getWorkspaceId(),
                        job.getReviewId());
                assertThat(CompletableFuture.supplyAsync(() -> claimLeased(job), requests)
                                .orTimeout(10, TimeUnit.SECONDS)
                                .join())
                        .isEmpty();
            });
        }
        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.runState(jdbc, waiting)).isEqualTo("QUEUED");
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
    }

    @Test
    void shouldHandAMeasuredReviewOnToTheRunThatComposesIt() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        UUID measuring = started.fence().runId();

        var composing = Objects.requireNonNull(
                        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())))
                .orElseThrow();

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getRunId()).isEqualTo(composing.id());
        assertThat(jdbc.queryForObject("SELECT kind FROM agent_run WHERE id=?", String.class, composing.id()))
                .isEqualTo("REVIEW_COMPOSE");
        assertThat(jdbc.queryForMap("SELECT state, stop_reason FROM agent_run WHERE id=?", measuring))
                .as("the job keeps its measuring run as history")
                .containsEntry("state", "ENDED")
                .containsEntry("stop_reason", "HANDED_OFF");
        assertThat(waiting.getHandedOffRunId()).isEqualTo(measuring);
        Optional<AgentRunRef> again = Objects.requireNonNull(
                transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())));
        assertThat(again).as("a stale claim hands nothing on").isEmpty();
    }

    @Test
    void shouldHandOffOnceAndKeepTheHandedOffRunUntilItsJobIsDeleted() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        UUID measuring = started.fence().runId();
        var composing = Objects.requireNonNull(
                        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())))
                .orElseThrow();

        assertThatThrownBy(() -> jdbc.update("UPDATE review_job SET handed_off_run_id=NULL WHERE id=?", job.getId()))
                .hasMessageContaining("a review job keeps the run that it handed off");
        var composition = claimLeased(jobs.findById(job.getId()).orElseThrow()).orElseThrow();
        int attempt = jobs.findById(job.getId()).orElseThrow().getAttempt();
        Integer handedOffAgain = transactions.execute(
                status -> jobs.handOffToRun(job.getId(), composition.fence().runId(), attempt, UUID.randomUUID()));
        assertThat(handedOffAgain).as("a composition cannot hand off again").isZero();
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> jdbc.update("DELETE FROM review_job WHERE id=?", job.getId())))
                .rootCause()
                .hasMessageContaining("a handed-off run is deleted with its review job");
        assertThat(jobs.findById(job.getId())).isPresent();

        // Retention returns both runs of the job it deletes, in the same transaction.
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE review_job SET status='CANCELLED', processing_status='DONE',
                      completed_at=now() - interval '400 days'
                    WHERE id=?""", job.getId());
            List<UUID> ended = jobs.deleteUnreferencedTerminalRowsOlderThan(Instant.now(), 500).stream()
                    .flatMap(deleted -> deleted.runs().stream())
                    .toList();
            assertThat(ended).containsExactlyInAnyOrder(composing.id(), measuring);
            agentRuns.retireAll(ended);
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE id=?", Integer.class, measuring))
                .isZero();
    }

    /**
     * #5381: a person's erasure completes when one of their review jobs handed its measuring run on. The deferred
     * trigger review_job_deletes_handed_off_run refuses a commit that deletes the job and keeps that run.
     */
    @Test
    void shouldCompleteThePersonsErasureWhenTheirReviewJobHandedOff() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        UUID measuring = started.fence().runId();
        var composing = Objects.requireNonNull(
                        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())))
                .orElseThrow();
        long developer = Objects.requireNonNull(accounts.saveAndFlush(new Account("Developer of a handed-off review"))
                .getId());
        jdbc.update(
                "UPDATE review SET requested_by_id=? WHERE id=? AND workspace_id=?",
                developer,
                job.getReviewId(),
                workspace.getId());
        var admin = new Account("Handed-off review erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        UUID request =
                personData.preview(adminId, developer, List.of()).request().getId();

        personData.requestErasure(request, adminId, true, false);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE id=?", Integer.class, job.getId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE id IN (?,?)", Integer.class, measuring, composing.id()))
                .as("the job's run and the measuring run that handed it on")
                .isZero();
    }

    @Test
    void shouldDeleteTheHandedOffRunWithTheWorkspace() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        UUID measuring = started.fence().runId();
        transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence()));

        transactions.executeWithoutResult(status -> {
            reviewPurge.deleteWorkspaceData(workspace.getId());
            agentRuns.deleteWorkspace(workspace.getId());
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE id=?", Integer.class, measuring))
                .isZero();
        assertThat(jobs.findById(job.getId())).isEmpty();
    }

    private AgentCapacityProperties runs() {
        return agentRuns.capacity();
    }

    private Instant leasedUntil(ReviewJob job) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT leased_until FROM agent_run WHERE id=?", Instant.class, job.getRunId()));
    }

    private String parentStatus(ReviewJob job) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT status FROM review WHERE workspace_id=? AND id=?",
                String.class,
                job.getWorkspaceId(),
                job.getReviewId()));
    }

    /** The steps after a sandbox's attempt, with the real job and run writes and nothing of its measurement. */
    private ReviewAttemptResults results(SimpleMeterRegistry metrics) {
        return results(metrics, null);
    }

    /** @param latestFailure the newest failed model call of the attempt's claim, as the proxy recorded it */
    private ReviewAttemptResults results(SimpleMeterRegistry metrics, @Nullable ModelCallFailure latestFailure) {
        return results(metrics, latestFailure, mock(ResultAdmissionService.class));
    }

    private ReviewAttemptResults results(
            SimpleMeterRegistry metrics, @Nullable ModelCallFailure latestFailure, ResultAdmissionService admission) {
        return results(metrics, latestFailure, admission, reviewRuns);
    }

    private ReviewAttemptResults results(
            SimpleMeterRegistry metrics,
            @Nullable ModelCallFailure latestFailure,
            ResultAdmissionService admission,
            ReviewRunKind runKind) {
        var preparation = mock(ReviewAttemptPreparation.class);
        when(preparation.owned(any(), any()))
                .thenAnswer(call -> jobs.findById(call.getArgument(0)).orElseThrow());
        var terminal = new ReviewJobTerminal(jobs, agentRuns, context);
        return new ReviewAttemptResults(
                jobs,
                admission,
                preparation,
                terminal,
                runKind,
                context.getBean(ReviewEnd.class),
                outages(metrics, latestFailure),
                transactions,
                mapper,
                metrics,
                new ReviewJobTelemetry(metrics, Tracer.NOOP));
    }

    private ReviewJobClaimService claimService(ReviewJobRepository repository) {
        return claimService(repository, blockedBudgets(LlmBudgetBlockReason.NONE));
    }

    private ReviewJobClaimService claimService(ReviewJobRepository repository, RunModelBudgets budgets) {
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var metrics = new SimpleMeterRegistry();
        return new ReviewJobClaimService(
                repository,
                policy,
                SandboxReviewClaims.permission(context, policy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);
    }

    /** The claim; a job of it has saved results when {@code staged} says so. */
    private ReviewJobClaimService teamClaims(boolean staged) {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        when(assignments.hasSavedResults(any())).thenReturn(staged);
        return new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);
    }

    private void teamMentor(boolean on) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", on, workspace.getId());
    }

    /** The team AI rule as the server wires it: the test workspace has the team mentor off, so it refuses team work. */
    private void defaultTeamRule() {
        var rule = context.getBean(TeamAiReviewCheck.class);
        doAnswer(call -> !rule.permits(call.getArgument(0), call.getArgument(1)))
                .when(policy)
                .refusesTeamWork(anyLong(), any());
    }

    /** A queued job of a new review of an item of this kind, with a team audience when {@code teamAudience} says so. */
    private ReviewJob queuedOf(WorkspaceModelAssignment binding, String itemKind, boolean teamAudience) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var currentBinding = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspace.getId(), ModelPurpose.PRACTICE_REVIEW, binding.getDataHandlingTier())
                    .orElseThrow();
            var job = new ReviewJob();
            RuntimeJobTestData.initialize(job, workspace.getId());
            Long item = jdbc.queryForObject(
                    "INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                    Long.class,
                    workspace.getId(),
                    itemKind,
                    (job.getReviewId().getLeastSignificantBits() & Long.MAX_VALUE) | 1);
            UUID team = null;
            if (teamAudience) {
                team = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                        team,
                        workspace.getId());
            }
            jdbc.update(
                    "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,"
                            + " audience, audience_team_id) VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), ?, ?, ?)",
                    job.getReviewId(),
                    workspace.getId(),
                    item,
                    item,
                    workspace.getId(),
                    "ITEM_REVISION",
                    teamAudience ? "TEAM" : "PERSONAL",
                    team);
            job.setInput(new ReviewJobInput(
                    Objects.requireNonNull(item),
                    List.of(new ReviewAssignmentId(job.getReviewId(), 1, Objects.requireNonNull(item)))));
            job.setConfigSnapshot(ConfigSnapshot.from(currentBinding, resolver)
                    .withPriceSnapshot(admission.admit(currentBinding).price())
                    .toJson(mapper));
            return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
        }));
    }

    private void assertUnclaimed(ReviewJob job) {
        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, queued))
                .as("a wait spends no retry")
                .isZero();
        assertThat(RuntimeJobTestData.runState(jdbc, queued)).isEqualTo("QUEUED");
        assertThat(queued.getStartedAt()).isNull();
        assertThat(queued.getExecutionStartedAt()).isNull();
    }

    /** A model pool, the binding's model in it, and a claim service that admits to it with a real permit worker. */
    private record PoolScenario(
            long poolId,
            String slug,
            WorkspaceModelAssignment selected,
            ReviewJobClaimService claims,
            LlmCallPools pools) {}

    private PoolScenario poolScenario() {
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        return poolScenario(assignments);
    }

    private PoolScenario poolScenario(ReviewJobAssignments assignments) {
        var selected = binding(DataHandlingTier.IN_HOUSE);
        var pool = new LlmCallPool();
        pool.setSlug("queued-claim-" + UUID.randomUUID());
        pool.setDisplayName("Queued claims");
        // Eight calls, two of them the interactive reserve: measurements may hold six, one per practice session.
        pool.setMaxConcurrentCalls(8);
        pool = context.getBean(LlmCallPoolRepository.class).saveAndFlush(pool);
        var selectedModel = Objects.requireNonNull(selected.getInstanceModel());
        jdbc.update("UPDATE llm_model SET call_pool_id=? WHERE id=?", pool.getId(), selectedModel.getId());
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var pools = LlmCallPermitsTestFixtures.pools(context);
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, pools),
                agentRuns,
                reviewRuns);
        return new PoolScenario(pool.getId(), pool.getSlug(), selected, claims, pools);
    }

    /** A measurement of another workspace that the pool admitted and that runs since {@code started}. */
    private ReviewJob runningMeasurement(PoolScenario pool, ReviewJob like, Instant started) {
        var busyWorkspace = workspaces.saveAndFlush(TestEntities.activeWorkspace("busy-pool-" + UUID.randomUUID()));
        var running = new ReviewJob();
        RuntimeJobTestData.initialize(running, busyWorkspace.getId());
        ReviewJobFixtures.withStatus(running, ReviewJobStatus.RUNNING);
        running.setConfigSnapshot(like.getConfigSnapshot());
        running.setStartedAt(started);
        running.setCallPoolId(pool.poolId());
        return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, running));
    }

    /** A running measurement of {@code practices} practices, which the pool admitted {@code started}. */
    private ReviewJob runningMeasurement(PoolScenario pool, ReviewJob like, Instant started, int practices) {
        var running = runningMeasurement(pool, like, started);
        withPractices(running, practices);
        return running;
    }

    private void withPractices(ReviewJob job, int practices) {
        var input = new ReviewJobInput(
                1,
                LongStream.rangeClosed(1, practices)
                        .mapToObj(practice -> new ReviewAssignmentId(job.getReviewId(), practice, 1))
                        .toList());
        transactions.executeWithoutResult(status -> {
            var stored = jobs.findById(job.getId()).orElseThrow();
            stored.setInput(input);
            jobs.saveAndFlush(stored);
        });
    }

    /** A batch call of {@code job} that waits for the pool since {@code waited} ago. */
    private void waitingCall(PoolScenario pool, ReviewJob job, Duration waited) {
        waitingCall(pool, job, waited, AgentRunBand.BATCH);
    }

    private void waitingCall(PoolScenario pool, ReviewJob job, Duration waited, AgentRunBand band) {
        var rows = context.getBean(LlmCallPermitRepository.class);
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> rows.enqueue(new LlmCallPermitRepository.Request(
                id, pool.poolId(), "remote-" + id, band, job.getWorkspaceId(), job.getId(), 0)));
        jdbc.update(
                "UPDATE llm_call_permit SET acquired_at=clock_timestamp()-make_interval(secs => ?) WHERE id=?",
                waited.toSeconds(),
                id);
    }

    @Test
    void shouldStartAReviewOnlyWhenItsPoolHasRoomForItWhateverWorkspaceFillsIt() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        // Another workspace's review has just started on the pool; no call waits yet.
        var runningReview = runningMeasurement(pool, job, Instant.now());

        assertThat(claimLeased(job, pool.claims())).isEmpty();
        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getStartedAt())
                .as("a waiting review has started no budget")
                .isNull();
        assertThat(RuntimeJobTestData.spent(jdbc, waiting))
                .as("a wait spends no retry")
                .isZero();
        assertThat(RuntimeJobTestData.runState(jdbc, waiting)).isEqualTo("QUEUED");
        Instant waited = Instant.now();

        // The other review ends: its run and its job end together, as the holder ends them.
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE agent_run SET state='ENDED', ended_at=now(), leased_until=NULL, stop_reason='COMPLETED'"
                            + " WHERE id=?",
                    runningReview.getRunId());
            jdbc.update(
                    "UPDATE review_job SET status='COMPLETED', completed_at=now() WHERE id=?", runningReview.getId());
        });
        // The pool held the run for a later dispatch; that dispatch is now.
        expirePoolDeferral(job);

        assertThat(claimLeased(job, pool.claims())).isPresent();
        var admitted = jobs.findById(job.getId()).orElseThrow();
        assertThat(admitted.getCallPoolId()).isEqualTo(pool.poolId());
        assertThat(admitted.getAdmittedAt()).isNotNull();
        assertThat(admitted.getStartedAt())
                .as("its budget counts from its admission, not from its wait")
                .isAfterOrEqualTo(waited);
    }

    @Test
    void shouldAdmitAnotherReviewOnceTheNewestHasRunAWhileWithoutCongestion() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)));

        assertThat(claimLeased(job, pool.claims())).isPresent();
    }

    @Test
    void shouldHoldAReviewWhosePracticeSessionsDoNotFitThePoolBesideTheRunningMeasurement() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        // Six practice sessions fill the six calls that measurements may hold, though no call waits yet.
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)), 6);

        assertThat(claimLeased(job, pool.claims())).isEmpty();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
    }

    @Test
    void shouldReserveTheFreeSlotsForTheOldestReviewEvenWhenItIsWiderThanThePool() {
        var pool = poolScenario();
        var wide = queued(pool.selected());
        var narrow = queued(pool.selected());
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        jdbc.update("UPDATE llm_call_pool SET learned_limit=6 WHERE id=?", pool.poolId());
        withPractices(wide, 8);
        var running = runningMeasurement(pool, narrow, Instant.now().minus(Duration.ofMinutes(2)), 1);
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        var pass = admission.pass(reviews);

        assertThat(pass.admits(due(wide))).isTrue();
        assertThat(pass.admits(due(narrow)))
                .as("the oldest gets the pool's place in this pass")
                .isFalse();
        assertThat(claimLeased(wide, pool.claims())).isPresent();
        var admitted = jobs.findById(wide.getId()).orElseThrow();
        assertThat(admitted.getConfigSnapshot()
                        .path(ReviewPoolAdmission.SESSION_LIMIT)
                        .asInt())
                .isEqualTo(3);
        assertThat(admission.pass(reviews).admits(due(narrow))).isFalse();

        // This changes the room after the wide review's claim, before it prepares.
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE agent_run SET state='ENDED', ended_at=now(), leased_until=NULL, stop_reason='COMPLETED'"
                            + " WHERE id=?",
                    running.getRunId());
            jdbc.update("UPDATE review_job SET status='COMPLETED', completed_at=now() WHERE id=?", running.getId());
        });
        jdbc.update("UPDATE review_job SET started_at=clock_timestamp()-interval '2 minutes' WHERE id=?", wide.getId());
        assertThat(jobs.findById(wide.getId())
                        .orElseThrow()
                        .getConfigSnapshot()
                        .path(ReviewPoolAdmission.SESSION_LIMIT)
                        .asInt())
                .as("preparation keeps its reservation")
                .isEqualTo(3);
        assertThat(admission.pass(reviews).admits(due(narrow))).isTrue();
        assertThat(claimLeased(narrow, pool.claims())).isPresent();
    }

    @Test
    void shouldCountTheRoomOfThePoolsLearnedLimitWhenItFellBelowTheConfiguredOne() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)), 2);
        // The provider made the pool learn 3 calls: one is the interactive reserve, so measurements hold two.
        jdbc.update("UPDATE llm_call_pool SET learned_limit=3 WHERE id=?", pool.poolId());

        assertThat(claimLeased(job, pool.claims()))
                .as("two running sessions fill the learned room, though the configured eight calls had room")
                .isEmpty();

        jdbc.update("UPDATE llm_call_pool SET learned_limit=8 WHERE id=?", pool.poolId());
        expirePoolDeferral(job);
        assertThat(claimLeased(job, pool.claims())).isPresent();
    }

    @Test
    void shouldReserveOnlyTheOpenPracticeOfARetryAndAdmitAnotherReviewBesideIt() {
        var pool = poolScenario();
        var retry = queued(pool.selected());
        var another = queued(pool.selected());
        var poolAdmission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        jdbc.update("UPDATE llm_call_pool SET learned_limit=4 WHERE id=?", pool.poolId());
        long open = withThirtyTwoPractices(retry);
        var first = claimLeased(retry, pool.claims()).orElseThrow();
        transactions.executeWithoutResult(status -> {
            assertThat(jdbc.update(
                            "UPDATE review_item SET state='WITHHELD', reason='EXECUTION_FAILED'"
                                    + " WHERE workspace_id=? AND job_id=? AND practice_id<>?",
                            retry.getWorkspaceId(),
                            retry.getId(),
                            open))
                    .isEqualTo(31);
            assertThat(reviewRuns.requeue(retry.getId(), first.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                    .isTrue();
        });
        runningMeasurement(pool, another, Instant.now().minus(Duration.ofMinutes(2)));

        assertThat(poolAdmission.pass(reviews).admits(due(retry))).isTrue();
        assertThat(claimLeased(retry, pool.claims())).isPresent();
        var runningRetry = jobs.findById(retry.getId()).orElseThrow();
        assertThat(runningRetry
                        .getConfigSnapshot()
                        .path(ReviewPoolAdmission.SESSION_LIMIT)
                        .asInt())
                .isEqualTo(1);

        jdbc.update(
                "UPDATE review_job SET started_at=clock_timestamp()-interval '2 minutes' WHERE id=?", retry.getId());
        assertThat(poolAdmission.pass(reviews).admits(due(another))).isTrue();
        assertThat(claimLeased(another, pool.claims())).isPresent();
    }

    /** A retry with real assignments: an earlier attempt held a place in the pool and ended all but {@code open}. */
    private record Retry(ReviewJob job, long open) {}

    private Retry retryWithOneOpenPractice(PoolScenario pool) {
        var job = queuedOf(pool.selected(), "scm.pull_request", false);
        long open = withThirtyTwoPractices(job);
        var first = claimLeased(job, pool.claims()).orElseThrow();
        assertThat(jobs.findById(job.getId()).orElseThrow().getCallPoolId()).isEqualTo(pool.poolId());
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE review_item SET state='WITHHELD', reason='EXECUTION_FAILED'"
                            + " WHERE workspace_id=? AND job_id=? AND practice_id<>?",
                    job.getWorkspaceId(),
                    job.getId(),
                    open);
            assertThat(reviewRuns.requeue(job.getId(), first.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                    .isTrue();
        });
        return new Retry(job, open);
    }

    private void endLastPractice(Retry retry) {
        jdbc.update(
                "UPDATE review_item SET state='WITHHELD', reason='EXECUTION_FAILED'"
                        + " WHERE workspace_id=? AND job_id=? AND practice_id=?",
                retry.job().getWorkspaceId(),
                retry.job().getId(),
                retry.open());
    }

    /** @param byCode whether the last practice ended, or the capture alone decided that it does not apply */
    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false"})
    void shouldClaimAReviewWithoutOpenPracticesWhileItsPoolIsFullOrCongested(boolean full, boolean byCode) {
        var pool = poolScenario(frozenAssignments);
        var retry = retryWithOneOpenPractice(pool);
        var job = retry.job();
        var other = queued(pool.selected());
        var running = runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)), full ? 6 : 1);
        if (!full) waitingCall(pool, running, Duration.ofMinutes(2));
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);

        assertThat(admission.pass(reviews).admits(due(job)))
                .as("one practice still needs a model call")
                .isFalse();
        assertThat(claimLeased(job, pool.claims())).isEmpty();
        expirePoolDeferral(job);

        if (byCode)
            jdbc.update(
                    "UPDATE review_job SET capture='{\"readiness\":{\"applicability\":{\"pool-fixture-32\":"
                            + "{\"absent\":true}}}}'::jsonb WHERE id=?",
                    job.getId());
        else endLastPractice(retry);

        var pass = admission.pass(reviews);
        assertThat(pass.admits(due(job))).isTrue();
        assertThat(pass.admits(due(other)))
                .as("the pool stays closed for a review that measures")
                .isFalse();
        assertThat(admission.heldByReason(workspace.getId()))
                .containsExactly(entry(full ? ReviewHoldReason.FULL : ReviewHoldReason.CONGESTED, 1L));
        assertThat(claimLeased(job, pool.claims())).isPresent();
        var claimed = jobs.findById(job.getId()).orElseThrow();
        assertThat(claimed.getCallPoolId()).as("it takes no place").isNull();
        assertThat(runModels.sessionLimit(claimed.getConfigSnapshot())).isZero();
    }

    @Test
    void shouldLeaveThePoolsStartingPlaceToAReviewThatMeasures() {
        var pool = poolScenario(frozenAssignments);
        var retry = retryWithOneOpenPractice(pool);
        var other = queued(pool.selected());
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        startSandbox(retry.job());

        assertThat(admission.pass(reviews).admits(due(other))).isFalse();

        endLastPractice(retry);
        assertThat(admission.pass(reviews).admits(due(other))).isTrue();
    }

    @Test
    void shouldLetOneOfTwoServersClaimAReviewWithoutOpenPracticesWhileThePoolIsLocked() throws Exception {
        var pool = poolScenario(frozenAssignments);
        var retry = retryWithOneOpenPractice(pool);
        endLastPractice(retry);

        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var servers = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = servers.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM llm_call_pool WHERE id=? FOR UPDATE", pool.poolId());
                locked.countDown();
                awaitRelease(release);
            }));
            try {
                assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
                var a = servers.submit(
                        () -> claimLeased(retry.job(), pool.claims()).isPresent());
                var b = servers.submit(
                        () -> claimLeased(retry.job(), pool.claims()).isPresent());
                assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                        .containsExactlyInAnyOrder(true, false);
            } finally {
                release.countDown();
            }
            holder.get(30, TimeUnit.SECONDS);
        }
    }

    private long withThirtyTwoPractices(ReviewJob job) {
        var versions = context.getBean(PracticeVersionService.class);
        var kind = new ItemKind("scm.pull_request");
        var definition = DefinitionTestFixtures.definition(kind, "Pool fixture", "Pool fixture", null);
        var slots =
                RuntimeReviewTestData.assignment(1L, null).practice().method().models();
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(CAST(? AS jsonb))", String.class, mapper.writeValueAsString(slots)));
        var method = mapper.writeValueAsString(new ReviewMethod(1, digest, slots));
        long item = job.getInput().itemId();
        ReviewPeopleFixtures.author(
                jdbc,
                job.getReviewId(),
                Objects.requireNonNull(
                        accounts.saveAndFlush(new Account("Author")).getId()));
        var frozen = LongStream.rangeClosed(1, 32)
                .mapToObj(index -> {
                    var practice = versions.create(new PracticeVersionService.NewPractice(
                            job.getWorkspaceId(), "pool-fixture-" + index, kind, definition, null, 0, null));
                    jdbc.update(
                            "INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,method)"
                                    + " VALUES (?,?,?,?,'READY','ITEM',CAST(? AS jsonb))",
                            job.getReviewId(),
                            job.getWorkspaceId(),
                            practice.getId(),
                            practice.getCurrentVersion().getId(),
                            method);
                    jdbc.update(
                            """
                            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version,job_id)
                            SELECT ?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),item_version,?
                            FROM review WHERE workspace_id=? AND id=?
                            """,
                            job.getReviewId(),
                            job.getWorkspaceId(),
                            practice.getId(),
                            item,
                            item,
                            job.getWorkspaceId(),
                            item,
                            job.getWorkspaceId(),
                            job.getId(),
                            job.getWorkspaceId(),
                            job.getReviewId());
                    return new ReviewAssignmentId(job.getReviewId(), practice.getId(), item);
                })
                .toList();
        transactions.executeWithoutResult(status -> {
            var stored = jobs.findById(job.getId()).orElseThrow();
            stored.setInput(new ReviewJobInput(item, frozen));
            jobs.saveAndFlush(stored);
        });
        return frozen.getLast().practiceId();
    }

    @Test
    void shouldHoldTheRunSoItsSandboxGoesBackWhenTheLimitFallsBetweenDispatchAndClaim() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        withPractices(job, 3);
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)), 3);
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        // At the learned limit of eight, three running sessions and the review's three fit the six calls of
        // measurements, so a dispatch admitted the review and started its sandbox.
        int attempt = runAttempt(job);
        var ready =
                jdbc.queryForObject("SELECT available_at FROM agent_run WHERE id=?", Timestamp.class, job.getRunId());

        // The provider lowers the pool's limit before the review's sandbox claims its run: five calls, less their
        // reserve of two, hold three, and the three running sessions fill them.
        jdbc.update("UPDATE llm_call_pool SET learned_limit=5 WHERE id=?", pool.poolId());

        assertThat(claimLeased(job, pool.claims())).isEmpty();
        var run = jdbc.queryForMap(
                "SELECT state, hold_reason, available_at, deferred_until IS NOT NULL AS waits FROM agent_run WHERE id=?",
                job.getRunId());
        assertThat(run)
                .as("a held run waits but keeps the time it became ready")
                .containsEntry("state", "QUEUED")
                .containsEntry("hold_reason", AgentRunHold.MODEL_POOL.name())
                .containsEntry("available_at", ready)
                .containsEntry("waits", true);
        assertThat(runAttempt(job)).as("a hold spends no attempt").isEqualTo(attempt);
        expirePoolDeferral(job);
        assertThat(agentRuns.due(reviews, 0, 100))
                .anyMatch(due -> due.run().id().equals(job.getRunId()));
    }

    @Test
    void shouldGiveFiveWaitingFirstMeasurementsAStartBeforeAnOlderWarmRetry() {
        var pool = poolScenario();
        jdbc.update("UPDATE llm_call_pool SET learned_limit=2 WHERE id=?", pool.poolId());
        var retry = queueRetry(pool);
        jdbc.update("UPDATE review_job SET submitted_at=now() - interval '1 hour' WHERE id=?", retry.getId());
        var first = LongStream.range(0, 5)
                .mapToObj(offset -> {
                    var job = queued(pool.selected());
                    jdbc.update(
                            "UPDATE agent_run SET available_at=clock_timestamp()-interval '95 hours'"
                                    + " + make_interval(mins => ?) WHERE id=?",
                            (int) offset,
                            job.getRunId());
                    // Event reviews go newest job first: the first of these was submitted last.
                    jdbc.update(
                            "UPDATE review_job SET submitted_at=now() - make_interval(mins => ?) WHERE id=?",
                            (int) offset,
                            job.getId());
                    return job;
                })
                .toList();
        var kinds = EnumSet.of(AgentRunKind.REVIEW);
        assertThat(agentRuns.due(kinds, 0, 6).stream().map(run -> run.run().id()))
                .containsExactlyElementsOf(Stream.concat(first.stream(), Stream.of(retry))
                        .map(ReviewJob::getRunId)
                        .toList());

        var owner = SandboxOwnerFixtures.owner(
                context, new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())));
        var retrySandbox = owner.ensure(retry.getWorkspaceId(), subject(retry), AgentSandboxKind.REVIEW);
        assertThat(owner.lease(
                        retrySandbox,
                        kinds,
                        lease -> pool.claims().claimLeased(lease.fence()).isPresent()))
                .as("the warm retry leaves the only slot for a first measurement")
                .isEmpty();
        assertThat(owner.isLive(retrySandbox)).isFalse();
        assertThat(runAttempt(retry)).isZero();

        var dispatcher = new SandboxDispatcher(
                owner,
                agentRuns,
                List.of(reviewSandboxRuns(pool.claims())),
                Map.of(AgentSandboxKind.REVIEW, 2),
                new ReviewAttemptCustody(agentRuns)::releaseEnded,
                SandboxReviewClaims.poolAdmission(context, pool.pools()),
                new SimpleMeterRegistry());
        try {
            for (var job : first) {
                dispatcher.dispatch();
                assertThat(owner.hasLive(job.getWorkspaceId(), subject(job))).isTrue();
                assertThat(owner.hasLive(retry.getWorkspaceId(), subject(retry)))
                        .isFalse();
                var sandbox = owner.ensure(job.getWorkspaceId(), subject(job), AgentSandboxKind.REVIEW);
                assertThat(owner.lease(
                                sandbox,
                                kinds,
                                lease ->
                                        pool.claims().claimLeased(lease.fence()).isPresent()))
                        .isPresent();
                // End this fixture's measurement so the next pass has the same free slot.
                finishPoolMeasurement(job);
                owner.release(job.getWorkspaceId(), sandbox.id());
            }
        } finally {
            dispatcher.destroy();
        }
    }

    /**
     * A person's request goes first. Event reviews follow, newest job first, whatever their ready time. A backfill that
     * aged into the batch band waits behind them.
     */
    @Test
    void shouldOfferARequestThenTheNewestEventReviewThenAnAgedBackfill() {
        var pool = poolScenario();
        var request = queued(pool.selected(), AgentRunBand.INTERACTIVE);
        var olderEvent = queued(pool.selected(), AgentRunBand.BATCH);
        var newerEvent = queued(pool.selected(), AgentRunBand.BATCH);
        var backfill = queued(pool.selected(), AgentRunBand.BACKGROUND);
        // The ready times alone would offer the backfill first and the request last.
        submitted(backfill, "4 hours", "4 hours");
        submitted(newerEvent, "5 minutes", "3 hours");
        submitted(olderEvent, "2 hours", "2 hours");
        submitted(request, "1 minute", "1 minute");

        assertThat(agentRuns.due(EnumSet.of(AgentRunKind.REVIEW), 0, 500).stream()
                        .map(run -> run.run().id()))
                .containsSubsequence(
                        request.getRunId(), newerEvent.getRunId(), olderEvent.getRunId(), backfill.getRunId());
    }

    /** Sets when the job was submitted and when its run became ready. */
    private void submitted(ReviewJob job, String submittedAgo, String readyAgo) {
        jdbc.update(
                "UPDATE review_job SET submitted_at=now()-CAST(? AS interval) WHERE id=?", submittedAgo, job.getId());
        jdbc.update(
                "UPDATE agent_run SET available_at=clock_timestamp()-CAST(? AS interval) WHERE id=?",
                readyAgo,
                job.getRunId());
    }

    /** A queued job whose run is in {@code band}. A run's band is part of its identity, so it is inserted with it. */
    private ReviewJob queued(WorkspaceModelAssignment binding, AgentRunBand band) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var currentBinding = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspace.getId(), ModelPurpose.PRACTICE_REVIEW, binding.getDataHandlingTier())
                    .orElseThrow();
            var job = new ReviewJob();
            RuntimeJobTestData.initialize(job, workspace.getId());
            jdbc.update(
                    "INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,"
                            + " available_at, created_at) VALUES (?, ?, 'REVIEW', ?, ?, 'QUEUED', 0, 0,"
                            + " clock_timestamp(), clock_timestamp())",
                    job.getRunId(),
                    workspace.getId(),
                    band.name(),
                    ReviewRunKind.subject(job.getReviewId()) + ":" + job.getId());
            job.setConfigSnapshot(ConfigSnapshot.from(currentBinding, resolver)
                    .withPriceSnapshot(admission.admit(currentBinding).price())
                    .toJson(mapper));
            return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
        }));
    }

    @Test
    void shouldCapAWideRetryToLeaveOneOfThreeFreeSlotsForAFirstMeasurement() {
        var pool = poolScenario();
        jdbc.update("UPDATE llm_call_pool SET learned_limit=4 WHERE id=?", pool.poolId());
        var retry = queueRetry(pool);
        withPractices(retry, 8);
        var first = queued(pool.selected());
        jdbc.update(
                "UPDATE agent_run SET available_at=clock_timestamp()-interval '1 hour' WHERE id=?", first.getRunId());

        assertThat(claimLeased(retry, pool.claims()))
                .hasValueSatisfying(claimed -> assertThat(claimed.job()
                                .getConfigSnapshot()
                                .path(ReviewPoolAdmission.SESSION_LIMIT)
                                .asInt())
                        .isEqualTo(2));
        jdbc.update(
                "UPDATE review_job SET started_at=clock_timestamp()-interval '2 minutes' WHERE id=?", retry.getId());
        assertThat(claimLeased(first, pool.claims())).isPresent();
    }

    @Test
    void shouldKeepTheLastSlotForARetryThatRanksAheadByWorkspaceShare() {
        var pool = poolScenario();
        jdbc.update("UPDATE llm_call_pool SET learned_limit=3 WHERE id=?", pool.poolId());
        var retry = queueRetry(pool);
        var running = runningMeasurement(pool, retry, Instant.now().minus(Duration.ofMinutes(2)), 1);
        var first = new ReviewJob();
        RuntimeJobTestData.initialize(first, running.getWorkspaceId());
        first.setConfigSnapshot(retry.getConfigSnapshot());
        jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, first));
        jdbc.update(
                "UPDATE agent_run SET available_at=clock_timestamp()-interval '1 hour' WHERE id=?", first.getRunId());

        assertThat(agentRuns.due(EnumSet.of(AgentRunKind.REVIEW), 0, 2).stream()
                        .map(run -> run.run().id()))
                .containsExactly(retry.getRunId(), first.getRunId());
        assertThat(claimLeased(retry, pool.claims()))
                .as("the tentative retry lease must not increase its own workspace's count")
                .isPresent();
    }

    private ReviewJob queueRetry(PoolScenario pool) {
        var job = queued(pool.selected());
        var first = claimLeased(job, pool.claims()).orElseThrow();
        transactions.executeWithoutResult(status -> assertThat(
                        reviewRuns.requeue(job.getId(), first.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                .isTrue());
        return job;
    }

    private String subject(ReviewJob job) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, job.getRunId()));
    }

    private void finishPoolMeasurement(ReviewJob job) {
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE agent_run SET state='ENDED', ended_at=now(), leased_until=NULL, stop_reason='COMPLETED'"
                            + " WHERE id=?",
                    job.getRunId());
            jdbc.update("UPDATE review_job SET status='COMPLETED', completed_at=now() WHERE id=?", job.getId());
        });
    }

    private void expirePoolDeferral(ReviewJob job) {
        jdbc.update("UPDATE agent_run SET deferred_until=clock_timestamp() WHERE id=?", job.getRunId());
    }

    @Test
    void shouldLetNoNarrowerReviewPassAWideReviewThatThePoolHolds() {
        var pool = poolScenario();
        jdbc.update("UPDATE llm_call_pool SET learned_limit=8 WHERE id=?", pool.poolId());
        var wide = queued(pool.selected());
        withPractices(wide, 8);
        var narrow = queued(pool.selected());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var running = runningMeasurement(pool, narrow, Instant.now().minus(Duration.ofMinutes(2)), 6);

        var pass = admission.pass(reviews);
        assertThat(pass.admits(due(wide)))
                .as("the running measurement fills the pool")
                .isFalse();
        assertThat(pass.admits(due(narrow)))
                .as("a narrower review behind it waits too, so the wide one keeps its place")
                .isFalse();

        // The running review ends: an idle pool takes the wide review, however wide it is.
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE agent_run SET state='ENDED', ended_at=now(), leased_until=NULL, stop_reason='COMPLETED'"
                            + " WHERE id=?",
                    running.getRunId());
            jdbc.update("UPDATE review_job SET status='COMPLETED', completed_at=now() WHERE id=?", running.getId());
        });
        assertThat(admission.pass(reviews).admits(due(wide))).isTrue();
        var claimed = claimLeased(wide, pool.claims()).orElseThrow().job();
        assertThat(claimed.getConfigSnapshot()
                        .path(ReviewPoolAdmission.SESSION_LIMIT)
                        .asInt())
                .isEqualTo(6);
    }

    @Test
    void shouldHoldAReviewWhileAMeasuringCallWaitsLongerThanThePermitAging() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        var running = runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)));
        waitingCall(pool, running, Duration.ofMinutes(2));

        assertThat(claimLeased(job, pool.claims())).isEmpty();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
    }

    @Test
    void shouldNotHoldAReviewForAWaitingCallOfAComposition() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)));
        var composed = queued(pool.selected());
        var measured = claimLeased(composed, pool.claims()).orElseThrow();
        var composition = Objects.requireNonNull(transactions.execute(
                        status -> reviewRuns.continueToCompose(composed.getId(), measured.fence())))
                .orElseThrow();
        assertThat(jobs.findById(composed.getId()).orElseThrow().getRunId())
                .as("the composition took over the job")
                .isEqualTo(composition.id());
        waitingCall(pool, jobs.findById(composed.getId()).orElseThrow(), Duration.ofMinutes(2));

        assertThat(claimLeased(job, pool.claims())).isPresent();
    }

    @Test
    void shouldNotHoldAReviewForAWaitingInteractiveCall() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        var running = runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)));
        waitingCall(pool, running, Duration.ofMinutes(2), AgentRunBand.INTERACTIVE);

        assertThat(claimLeased(job, pool.claims())).isPresent();
    }

    @Test
    void shouldAdmitOneReviewForEachPoolInADispatchPassAndCountTheRestAsHeld() {
        var pool = poolScenario();
        var first = queued(pool.selected());
        var second = queued(pool.selected());
        var third = queued(pool.selected());
        var meters = new SimpleMeterRegistry();
        var admission = new ReviewPoolAdmission(
                jobs,
                pool.pools(),
                context.getBean(RunModelAdmission.class),
                context.getBean(ReviewAssignmentProgress.class),
                frozenAssignments,
                agentRuns,
                context.getBean(ActiveWorkspaceIds.class),
                SandboxReviewClaims.sourceHold(context),
                meters);
        var reviews = EnumSet.of(AgentRunKind.REVIEW);

        var pass = admission.pass(reviews);
        assertThat(pass.admits(due(first))).as("an idle pool takes one").isTrue();
        assertThat(pass.admits(due(second)))
                .as("the next waits for the first to show its load")
                .isFalse();
        pass.ended();
        assertThat(held(meters, pool)).isEqualTo(1);
        assertThat(held(meters, pool, "admitted")).isEqualTo(1);

        // The first review's sandbox starts but has not claimed its run yet: it still holds the pool's place.
        startSandbox(first);
        var next = admission.pass(reviews);
        assertThat(next.admits(due(second))).isFalse();
        assertThat(next.admits(due(third))).isFalse();
        next.ended();
        assertThat(held(meters, pool)).isEqualTo(2);
        assertThat(held(meters, pool, "starting"))
                .as("the reason names the starting sandbox")
                .isEqualTo(2);
        assertThat(held(meters, pool, "admitted")).isZero();
        assertThat(startingAge(meters, pool))
                .as("the starting sandbox's place has an age")
                .isNotNull();

        var empty = admission.pass(reviews);
        empty.ended();
        assertThat(held(meters, pool))
                .as("a pass that holds nothing resets the count")
                .isZero();
    }

    @Test
    void shouldGiveNoPlaceToAStartedReviewThatAHoldPutBackToALaterTime() {
        var pool = poolScenario();
        var budgetHeld = queued(pool.selected());
        var next = queued(pool.selected());
        // Its sandbox started, then its claim found the budget spent and put the run back for an hour.
        startSandbox(budgetHeld);
        jdbc.update(
                "UPDATE agent_run SET available_at=clock_timestamp() + interval '1 hour' WHERE id=?",
                budgetHeld.getRunId());
        var pass = SandboxReviewClaims.poolAdmission(context, pool.pools()).pass(EnumSet.of(AgentRunKind.REVIEW));

        assertThat(pass.admits(due(next)))
                .as("an idle sandbox of a run that is not due holds no place in the pool")
                .isTrue();
    }

    /** @param paused whether access to the trial's case paused, or another trial of its workspace started first */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldGiveThePoolToAnotherWorkspaceWhileATrialMustWait(boolean paused) {
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var pool = poolScenario(assignments);
        var trial = queued(pool.selected());
        if (paused)
            when(assignments.caseState(trial.getWorkspaceId(), trial.getReviewId()))
                    .thenReturn(SavedTrialInputs.State.PAUSED);
        else when(assignments.trialWaits(any())).thenReturn(true);
        var otherWorkspace = workspaces.saveAndFlush(TestEntities.activeWorkspace("other-pool-" + UUID.randomUUID()));
        var other = new ReviewJob();
        RuntimeJobTestData.initialize(other, otherWorkspace.getId());
        other.setConfigSnapshot(trial.getConfigSnapshot());
        jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, other));
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);
        startSandbox(trial);
        assertThat(admission.pass(reviews).admits(due(other)))
                .as("the trial's sandbox has the place until its claim")
                .isFalse();

        assertThat(claimLeased(trial, pool.claims())).isEmpty();

        assertThat(admission.pass(reviews).admits(due(other))).isTrue();
        var waiting = jobs.findById(trial.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, waiting)).isEqualTo(paused ? "SOURCE_PAUSED" : "MODEL_POOL");
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(agentRuns.isHeld(new AgentRunRef(waiting.getRunId(), waiting.getWorkspaceId())))
                .as("the wait gives the sandbox back")
                .isTrue();
    }

    @Test
    void shouldOpenThePoolAgainOnceTheReaperTakesBackTheSandboxOfAFinishedClaim() {
        var pool = poolScenario();
        var requeued = queued(pool.selected());
        var next = queued(pool.selected());
        // The review's sandbox leased its run, then its Pod exited at a rollout and the run went back to the queue.
        // The controller keeps the claim with Finished=True, and the row stays READY.
        String claim = startSandbox(requeued, "READY");
        var finished = new AtomicBoolean();
        var claims = mock(SandboxClaims.class);
        when(claims.list())
                .thenAnswer(call -> jdbc
                        .queryForList(
                                "SELECT claim_name FROM agent_sandbox WHERE state IN ('REQUESTED','READY')",
                                String.class)
                        .stream()
                        .map(name -> new SandboxClaims.ListedClaim(name, finished.get() && name.equals(claim)))
                        .toList());
        var reaper = SandboxOwnerFixtures.reaper(context, claims);
        var admission = SandboxReviewClaims.poolAdmission(context, pool.pools());
        var reviews = EnumSet.of(AgentRunKind.REVIEW);

        reaper.reap();
        assertThat(admission.pass(reviews).admits(due(next)))
                .as("a sandbox whose claim still runs keeps the pool's starting place")
                .isFalse();

        finished.set(true);
        reaper.reap();

        assertThat(admission.pass(reviews).admits(due(next)))
                .as("the sandbox of a finished claim gives the place back, so the pool starts its next review")
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_sandbox WHERE claim_name = ?", Long.class, claim))
                .isZero();
    }

    @Test
    void shouldTellAWorkspaceWhyItsDueReviewsWaitFromTheRowsAndNothingOfAnotherWorkspace() {
        var pool = poolScenario();
        var first = queued(pool.selected());
        queued(pool.selected());
        var other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("other-" + UUID.randomUUID()));
        // A fresh admission, as a server that ran no dispatch pass answers.
        var holds = SandboxReviewClaims.poolAdmission(context, pool.pools());

        assertThat(holds.heldByReason(workspace.getId()))
                .as("an idle pool takes one review in each pass, so both wait for their turn")
                .containsExactly(entry(ReviewHoldReason.ADMITTED, 2L));
        assertThat(holds.oldestStartingHold(workspace.getId())).isEmpty();

        // As on November 30: the first review's sandbox started, and it never claimed its run.
        startSandbox(first, "READY");

        assertThat(holds.heldByReason(workspace.getId()))
                .as("the review with its own sandbox is not held; the other waits for that sandbox")
                .containsExactly(entry(ReviewHoldReason.STARTING, 1L));
        assertThat(holds.oldestStartingHold(workspace.getId())).isPresent();
        assertThat(holds.heldByReason(other.getId()))
                .as("another workspace that has no due review sees nothing of this pool")
                .isEmpty();
        assertThat(holds.oldestStartingHold(other.getId())).isEmpty();
    }

    @Test
    void shouldTellAWorkspaceThatItsReviewWaitsForAFullPool() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        // Another workspace's review holds more sessions than the pool has.
        runningMeasurement(pool, job, Instant.now().minus(Duration.ofMinutes(2)), 32);

        assertThat(SandboxReviewClaims.poolAdmission(context, pool.pools()).heldByReason(workspace.getId()))
                .containsExactly(entry(ReviewHoldReason.FULL, 1L));
    }

    @Test
    void shouldAdmitAReviewWhoseSnapshotNamesNoPoolAndLeaveItToTheClaim() {
        var pool = poolScenario();
        var job = queued(pool.selected());
        // A snapshot of the current version that names no model: it fails past the version check.
        jdbc.update(
                "UPDATE review_job SET config_snapshot=jsonb_build_object('schemaVersion', ?) WHERE id=?",
                ConfigSnapshot.SCHEMA_VERSION,
                job.getId());
        var pass = SandboxReviewClaims.poolAdmission(context, pool.pools()).pass(EnumSet.of(AgentRunKind.REVIEW));

        assertThat(pass.admits(due(job))).isTrue();
    }

    /** Waits until PostgreSQL reports {@code waiters} backends blocked on a lock. */
    private void awaitLockWaiters(int waiters) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()",
                    Long.class);
            if (waiting != null && waiting >= waiters) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("the claims never waited for the pool's lock");
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("release latch timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A sandbox that has started for the job's run and has not claimed it yet. */
    private void startSandbox(ReviewJob job) {
        startSandbox(job, "REQUESTED");
    }

    /** @return the name of the sandbox's claim */
    private String startSandbox(ReviewJob job, String state) {
        UUID id = UUID.randomUUID();
        String claim = "review-" + UUID.randomUUID();
        jdbc.update(
                "INSERT INTO agent_sandbox(id,workspace_id,subject_key,kind,claim_name,shutdown_at)"
                        + " SELECT ?, r.workspace_id, r.concurrency_key, 'REVIEW', ?, now()+interval '1 hour'"
                        + " FROM agent_run r WHERE r.id=?",
                id,
                claim,
                job.getRunId());
        if ("READY".equals(state)) {
            jdbc.update("UPDATE agent_sandbox SET state = 'READY', address = '10.42.0.7' WHERE id = ?", id);
        }
        return claim;
    }

    private static AgentRuns.DueRun due(ReviewJob job) {
        return new AgentRuns.DueRun(
                new AgentRunRef(Objects.requireNonNull(job.getRunId()), job.getWorkspaceId()),
                AgentRunKind.REVIEW,
                "review:" + job.getId());
    }

    /** The held reviews of the pool, over every reason. */
    private static double held(SimpleMeterRegistry meters, PoolScenario pool) {
        return meters.find(AgentMetrics.AGENT_REVIEW_POOL_HELD).tag("pool", pool.slug()).gauges().stream()
                .mapToDouble(Gauge::value)
                .sum();
    }

    private static double held(SimpleMeterRegistry meters, PoolScenario pool, String reason) {
        var gauge = meters.find(AgentMetrics.AGENT_REVIEW_POOL_HELD)
                .tag("pool", pool.slug())
                .tag("reason", reason)
                .gauge();
        return gauge == null ? 0 : gauge.value();
    }

    private static @Nullable Double startingAge(SimpleMeterRegistry meters, PoolScenario pool) {
        var gauge = meters.find(AgentMetrics.AGENT_REVIEW_POOL_STARTING_AGE_SECONDS)
                .tag("pool", pool.slug())
                .gauge();
        return gauge == null ? null : gauge.value();
    }

    @Test
    void shouldAdmitOnlyOneOfTwoReviewsThatTwoServersClaimAtOnceOnAnIdlePool() throws Exception {
        var pool = poolScenario();
        var first = queued(pool.selected());
        var second = queued(pool.selected());

        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var servers = Executors.newVirtualThreadPerTaskExecutor()) {
            // A third transaction holds the pool's lock, so both claims read the pool only after both reached it.
            var holder = servers.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM llm_call_pool WHERE id=? FOR UPDATE", pool.poolId());
                locked.countDown();
                awaitRelease(release);
            }));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
            var a = servers.submit(() -> claimLeased(first, pool.claims()).isPresent());
            var b = servers.submit(() -> claimLeased(second, pool.claims()).isPresent());
            try {
                awaitLockWaiters(2);
            } finally {
                release.countDown();
            }
            holder.get(30, TimeUnit.SECONDS);
            assertThat(List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
    }

    private static RunModelBudgets blockedBudgets(LlmBudgetBlockReason reason) {
        var budgets = mock(RunModelBudgets.class);
        var decision = new LlmBudgetDecision(reason, reason);
        when(budgets.verdict(anyLong(), any())).thenAnswer(call -> {
            var route = call.getArgument(1, ModelRoute.class);
            return decision.forFunding(route == null ? null : route.funding());
        });
        return budgets;
    }

    @ParameterizedTest
    @EnumSource(UsageFundingSource.class)
    void shouldHoldThenCancelAnOldJobWhenNobodyChoseItsBudget(UsageFundingSource funding) {
        var slot = binding(DataHandlingTier.IN_HOUSE);
        var job = queued(slot);
        var target = new ModelTarget(funding, 8L, 9L, job.getWorkspaceId());
        var route = new ModelRoute(
                job.getWorkspaceId(),
                Objects.requireNonNull(slot.getId()),
                funding,
                slot.getDataHandlingTier(),
                target);
        doReturn(Optional.of(route)).when(policy).route(any(ReviewJob.class), any());
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(job.getWorkspaceId(), route)).thenReturn(LlmBudgetBlockReason.NOT_CHOSEN);
        var claims = claimService(jobs, budgets);
        String explanation = funding == UsageFundingSource.INSTANCE
                ? "Nobody has chosen a monthly budget for this workspace's shared AI models. "
                        + "An instance admin chooses an amount or No limit under AI models → Usage and budget."
                : "Nobody has chosen a monthly cap for this workspace's own AI provider. "
                        + "A workspace admin chooses an amount or No limit under AI models → Usage and budget.";

        try (var logs = new LogCapture(ReviewJobClaimService.class)) {
            assertThat(claimLeased(job, claims)).isEmpty();
            assertThat(logs.messagesAtLeast(Level.INFO))
                    .contains("Holding claim — " + explanation + " jobId=" + job.getId() + ", workspaceId="
                            + job.getWorkspaceId() + ", retryIn=PT1H");
        }
        var held = jobs.findById(job.getId()).orElseThrow();
        assertThat(held.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, held)).isEqualTo(AgentRunHold.BUDGET.name());
        assertThat(jdbc.queryForObject(
                        "SELECT engine_build FROM review WHERE id=? AND workspace_id=?",
                        String.class,
                        held.getReviewId(),
                        held.getWorkspaceId()))
                .isNull();
        assertThat(RuntimeJobTestData.spent(jdbc, held)).isZero();

        submitted(job, "8 days", "1 second");
        assertThat(claimLeased(job, claims)).isEmpty();
        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.BUDGET_EXHAUSTED);
        assertThat(cancelled.getErrorMessage())
                .isEqualTo("Cancelled. This job is more than 7 days old. " + explanation);
    }

    /** Anything that can hold the review would keep it open after its engine is gone. */
    @Test
    void shouldEndTheReviewOfAnotherEngineBeforeTheClaimAsksForItsPlanSourceBudgetOrPool() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        jdbc.update(
                "UPDATE review SET engine_build='another-build' WHERE id=? AND workspace_id=?",
                job.getReviewId(),
                job.getWorkspaceId());
        var budgets = mock(RunModelBudgets.class);
        var snapshots = mock(ReviewJobAssignments.class);
        var starts = mock(ReviewStart.class);
        var pools = mock(LlmCallPools.class);
        var modelAdmission = mock(RunModelAdmission.class);
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, snapshots),
                methods,
                snapshots,
                starts,
                budgets,
                modelAdmission,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, pools),
                agentRuns,
                reviewRuns);
        assertThat(claimLeased(job, claims)).isEmpty();
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM review WHERE id=? AND workspace_id=?",
                        String.class,
                        job.getReviewId(),
                        job.getWorkspaceId()))
                .isEqualTo("ENGINE_CHANGED");
        verifyNoInteractions(snapshots, starts, budgets, pools, modelAdmission);
    }

    @Test
    void shouldHoldPartlySavedWorkWhileItsBudgetCanBeRaised() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var budgets = blockedBudgets(LlmBudgetBlockReason.EXHAUSTED);
        var snapshots = mock(ReviewJobAssignments.class);
        when(snapshots.hasSavedResults(any())).thenReturn(true);
        var metrics = new SimpleMeterRegistry();
        var pools = mock(LlmCallPools.class);
        var modelAdmission = mock(RunModelAdmission.class);
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, snapshots),
                methods,
                snapshots,
                context.getBean(ReviewStart.class),
                budgets,
                modelAdmission,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, pools),
                agentRuns,
                reviewRuns);
        assertThat(claimLeased(job, claims)).isEmpty();
        var held = jobs.findById(job.getId()).orElseThrow();
        assertThat(held.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, held)).isEqualTo(AgentRunHold.BUDGET.name());
        assertThat(RuntimeJobTestData.spent(jdbc, held))
                .as("a hold spends no retry")
                .isZero();
        verifyNoInteractions(modelAdmission);
    }

    @ParameterizedTest
    @EnumSource(
            value = AgentRunHold.class,
            names = {"SOURCE", "SOURCE_PAUSED"})
    void shouldHoldADueReviewForItsSourceBeforeItsSandboxStarts(AgentRunHold hold) {
        var pool = poolScenario();
        var job = queued(pool.selected());
        var starts = mock(ReviewStart.class);
        when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId()))
                .thenReturn(hold == AgentRunHold.SOURCE_PAUSED ? SourceWait.PAUSED : SourceWait.REFUSED);
        var admission = new ReviewPoolAdmission(
                jobs,
                pool.pools(),
                context.getBean(RunModelAdmission.class),
                context.getBean(ReviewAssignmentProgress.class),
                frozenAssignments,
                agentRuns,
                context.getBean(ActiveWorkspaceIds.class),
                SandboxReviewClaims.sourceHold(context, starts),
                new SimpleMeterRegistry());

        // The dispatch opens no transaction around its pass, so the hold must bring its own.
        assertThat(admission.pass(EnumSet.of(AgentRunKind.REVIEW)).admits(due(job)))
                .isFalse();
        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, waiting)).isEqualTo(hold.name());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(RuntimeJobTestData.availableAt(jdbc, waiting))
                .isAfter(Instant.now().plus(Duration.ofMinutes(50)));
    }

    @ParameterizedTest
    @EnumSource(
            value = AgentRunHold.class,
            names = {"SOURCE", "SOURCE_PAUSED"})
    void shouldKeepAReviewQueuedAndItsAttemptsUnspentWhileTheToolRefusesItsWork(AgentRunHold hold) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var snapshots = mock(ReviewJobAssignments.class);
        when(snapshots.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var starts = mock(ReviewStart.class);
        when(starts.sourceWait(anyLong(), anyLong()))
                .thenReturn(hold == AgentRunHold.SOURCE_PAUSED ? SourceWait.PAUSED : SourceWait.REFUSED);
        var budgets = mock(RunModelBudgets.class);
        var modelAdmission = mock(RunModelAdmission.class);
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, snapshots),
                methods,
                snapshots,
                starts,
                budgets,
                modelAdmission,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, mock(LlmCallPools.class)),
                agentRuns,
                reviewRuns);

        assertThat(claimLeased(job, claims)).isEmpty();

        var waiting = jobs.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.hold(jdbc, waiting)).isEqualTo(hold.name());
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        assertThat(RuntimeJobTestData.availableAt(jdbc, waiting))
                .isAfter(Instant.now().plus(Duration.ofMinutes(50)));
        assertThat(RuntimeJobTestData.runState(jdbc, waiting)).isEqualTo("QUEUED");
        assertThat(agentRuns.isHeld(new AgentRunRef(waiting.getRunId(), waiting.getWorkspaceId())))
                .as("the wait gives the sandbox back")
                .isTrue();
        verifyNoInteractions(budgets, modelAdmission);
    }

    @Test
    void shouldClaimTheLastSavedHandoffOnlyToWithholdWithoutAdmittingAnyModelCall() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        // Every retry is spent: only the handoff that seals what is staged is left.
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries() + 1, job.getRunId());
        var budgets = mock(RunModelBudgets.class);
        var snapshots = mock(ReviewJobAssignments.class);
        when(snapshots.hasSavedResults(any())).thenReturn(true);
        when(snapshots.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var metrics = new SimpleMeterRegistry();
        var pools = mock(LlmCallPools.class);
        var modelAdmission = mock(RunModelAdmission.class);
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, snapshots),
                methods,
                snapshots,
                context.getBean(ReviewStart.class),
                budgets,
                modelAdmission,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, pools),
                agentRuns,
                reviewRuns);
        when(modelAdmission.withSessionLimit(any(), anyInt())).thenAnswer(call -> call.getArgument(0));
        assertThat(claimLeased(job, claims)).hasValueSatisfying(claimed -> {
            assertThat(claimed.withholdOnly()).isEqualTo(CompositionStop.RETRIES_EXHAUSTED);
            assertThat(claimed.job().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        });
        verifyNoInteractions(budgets, pools);
        // The claim reads the model that the job froze, and admits none.
        verify(modelAdmission).read(any());
        verify(modelAdmission).withSessionLimit(any(), anyInt());
        verifyNoMoreInteractions(modelAdmission);
    }

    @Test
    void shouldLeaseTheAttemptThatAClaimStartsOnTheDatabaseClock() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var assignmentSnapshots = mock(ReviewJobAssignments.class);
        when(assignmentSnapshots.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var metrics = new SimpleMeterRegistry();
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, assignmentSnapshots),
                methods,
                assignmentSnapshots,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);

        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, job.getRunId()));
        var claim = Objects.requireNonNull(transactions.execute(status -> agentRuns
                        .claimSubject(job.getWorkspaceId(), subject, Set.of(AgentRunKind.REVIEW))
                        .flatMap(lease -> claims.claimLeased(lease.fence()))))
                .orElseThrow();

        var claimed = jobs.findById(job.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(leasedUntil(claimed))
                .as("the claim leases the attempt for one lease from now")
                .isAfter(Instant.now().plus(runs().leaseTtl()).minusSeconds(60));
        assertThat(claim.fence())
                .as("the claim hands its holder the fence of the lease that the run holds")
                .isEqualTo(RuntimeJobTestData.fence(jdbc, claimed));
    }

    @Test
    void shouldRefuseAQueuedJobWhoseSnapshotTierDiffersFromTheBindingResolvedNow() {
        var inHouse = binding(DataHandlingTier.IN_HOUSE);
        var job = queued(inHouse);
        var routedElsewhere = binding(DataHandlingTier.CLOUD);
        doReturn(Optional.of(route(routedElsewhere))).when(policy).route(any(ReviewJob.class), any());

        assertThat(claimLeased(job)).isEmpty();
        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MODEL_UNAVAILABLE);
    }

    @Test
    void shouldCancelAQueuedJobWhenItsFrozenModelBecomesUnavailable() {
        var slot = binding(DataHandlingTier.IN_HOUSE);
        var job = queued(slot);
        var model = Objects.requireNonNull(slot.getInstanceModel());
        model.setEnabled(false);
        models.saveAndFlush(model);
        assertThat(claimLeased(job)).isEmpty();
        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MODEL_UNAVAILABLE);
        assertThat(jobs.findById(job.getId()).orElseThrow().getEvidenceCopyId()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_evidence_copy WHERE workspace_id=? AND job_id=?",
                        Long.class,
                        job.getWorkspaceId(),
                        job.getId()))
                .isZero();
    }

    @Test
    void shouldSpendNoCaptureWhenNoAttemptIsLeft() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries() + 1, job.getRunId());

        assertThat(claimLeased(job)).isEmpty();

        var stopped = jobs.findById(job.getId()).orElseThrow();
        assertThat(stopped.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(stopped.getEvidenceCopyId()).isNull();
        assertThat(stopped.getExecutionStartedAt()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_evidence_copy WHERE workspace_id=? AND job_id=?",
                        Long.class,
                        job.getWorkspaceId(),
                        job.getId()))
                .isZero();
    }

    /** The workspace has a ready review model, but the AI choice of a person of the job keeps every one from it. */
    @Test
    void shouldCancelAQueuedJobWhoseAiChoiceKeepsEveryReadyModelFromItWithTheChoiceReason() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doReturn(Optional.empty()).when(policy).route(any(ReviewJob.class), any());
        doReturn(true).when(policy).choiceExcludesEveryReadyModel(any(ReviewJob.class), any());

        assertThat(claimLeased(job)).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.MEMBER_AI_DECLINED);
        assertThat(cancelled.getErrorMessage())
                .isEqualTo("The AI choice of a person of this review does not allow it.");
    }

    /** The member who asked for a private review left while its job waited: nobody could read what it says. */
    @Test
    void shouldCancelAQueuedJobWhoseRequesterLeftTheWorkspaceBeforeAnyModelIsAsked() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doReturn(true).when(policy).requesterLeft(anyLong(), any());

        assertThat(claimLeased(job)).isEmpty();

        var cancelled = jobs.findById(job.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.REVIEW_ENDED);
        assertThat(RuntimeJobTestData.runState(jdbc, cancelled)).isEqualTo("ENDED");
        verify(policy, never()).route(any(), any());
    }

    @Test
    void shouldStillCancelAQueuedJobAsAModelOutageWhenNoChoiceExplainsTheEmptyBinding() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doReturn(Optional.empty()).when(policy).route(any(ReviewJob.class), any());
        doReturn(false).when(policy).choiceExcludesEveryReadyModel(any(ReviewJob.class), any());

        assertThat(claimLeased(job)).isEmpty();

        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MODEL_UNAVAILABLE);
    }

    /** The budget check must not lend its route to the start: a source can become restricted while it runs. */
    @Test
    void shouldNotStartAJobWhoseSourcesLoseTheirModelDuringTheBudgetCheck() {
        var slot = binding(DataHandlingTier.IN_HOUSE);
        var job = queued(slot);
        doReturn(Optional.of(route(slot)), Optional.empty()).when(policy).route(any(ReviewJob.class), any());

        assertThat(claimLeased(job)).isEmpty();

        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MODEL_UNAVAILABLE);
    }

    @Test
    void shouldWithholdAComposingJobWhoseAiChoiceKeepsEveryReadyModelFromItWithNoAi() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var started = claimLeased(job).orElseThrow();
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        Optional<AgentRunRef> composition = Objects.requireNonNull(
                transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), started.fence())));
        assertThat(composition)
                .as("the measured review hands on to its composition")
                .isPresent();
        doReturn(Optional.empty()).when(policy).route(any(ReviewJob.class), any());
        doReturn(true).when(policy).choiceExcludesEveryReadyModel(any(ReviewJob.class), any());

        var claimed = claimLeased(jobs.findById(job.getId()).orElseThrow(), teamClaims(false))
                .orElseThrow();

        assertThat(claimed.withholdOnly()).isEqualTo(CompositionStop.NO_AI);
    }

    /** As a job with saved results ends for No AI, so that its state does not tell which choice it was. */
    @Test
    void shouldCancelAJobWithSavedResultsWhoseAiChoiceKeepsEveryReadyModelFromIt() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doReturn(Optional.empty()).when(policy).route(any(ReviewJob.class), any());
        doReturn(true).when(policy).choiceExcludesEveryReadyModel(any(ReviewJob.class), any());

        assertThat(claimLeased(job, teamClaims(true))).isEmpty();

        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MEMBER_AI_DECLINED);
    }

    @Test
    void shouldCancelAQueuedJobAsModelUnavailableWhenItsPinnedMethodNoLongerMatchesItsModel() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        doThrow(new ReviewJobStateConflictException(
                        "The configured model or judgment options changed after the review was pinned"))
                .when(methods)
                .requireReviewModel(any(), any());

        assertThat(claimLeased(job)).isEmpty();

        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MODEL_UNAVAILABLE);
    }

    @Test
    void shouldKeepTheJobQueuedWhenModelAdmissionFailsUnexpectedly() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var failure = new IllegalStateException("Unexpected programming error");
        doThrow(failure).when(methods).requireReviewModel(any(), any());
        // The lease's transaction rolls back with the failure, so the run and its job wait for the next pull.
        assertThatThrownBy(() -> claimLeased(job)).isSameAs(failure);
        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.QUEUED, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHandAnAdmittedReviewOnToItsCompositionWhenItsSandboxClaimsItsReviewRun(boolean hadModel) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        if (!hadModel) {
            job.setConfigSnapshot(ReviewJob.programConfig(null));
            jobs.saveAndFlush(job);
        }
        // Attempt 0 admitted the results and lost its run before it handed them on.
        RuntimeJobTestData.passAttempt(jdbc, job);
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());

        int spent = RuntimeJobTestData.spent(jdbc, jobs.findById(job.getId()).orElseThrow());

        assertThat(claimedBySandbox(job, claimService(jobs))).isFalse();

        var handedOn = jobs.findById(job.getId()).orElseThrow();
        assertThat(handedOn.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(handedOn.getExecutionStartedAt()).isNull();
        assertThat(runKind(handedOn)).isEqualTo("REVIEW_COMPOSE");
        assertThat(RuntimeJobTestData.runState(jdbc, handedOn)).isEqualTo("QUEUED");
        assertThat(RuntimeJobTestData.spent(jdbc, handedOn))
                .as("a hand-on spends no attempt")
                .isEqualTo(spent);

        var claim = claimLeased(handedOn).orElseThrow();
        assertThat(claim.job().isHeldBy(claim.fence())).isTrue();
        if (hadModel) assertThat(claim.withholdOnly()).isNull();
        else {
            assertThat(claim.withholdOnly()).isEqualTo(CompositionStop.NO_MODEL);
            assertThat(claim.model()).isNull();
        }
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @Test
    void shouldNameTheCrashOfTheLastAttemptsReviewProgramsWhenTheNextClaimFindsTheRetriesSpent() {
        var job = crashedAtTheLastRetry();

        assertThat(claimLeased(job)).isEmpty();

        assertThat(jobs.findById(job.getId()).orElseThrow().getErrorMessage())
                .isEqualTo(ReviewRunKind.RETRIES_EXHAUSTED + " " + PROGRAM_CRASH);
    }

    @Test
    void shouldNameTheCrashOfTheLastAttemptsReviewProgramsWhenTheRunEndsWhileQueued() {
        var job = crashedAtTheLastRetry();

        // The reaper ends a queued run past its start window: the handler first, then the run, in one transaction.
        transactions.executeWithoutResult(status -> {
            reviewRuns.ended(job.run(), Integer.MAX_VALUE, AgentRunStopReason.DEADLINE);
            jdbc.update(
                    "UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until ="
                            + " NULL, stop_reason = 'DEADLINE', ended_at = clock_timestamp() WHERE id = ?",
                    job.getRunId());
        });

        var failed = jobs.findById(job.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getErrorMessage()).isEqualTo(ReviewRunKind.RETRIES_EXHAUSTED + " " + PROGRAM_CRASH);
    }

    private static final String PROGRAM_CRASH = "The workflow failed in the last attempt.";

    private ReviewJob crashedAtTheLastRetry() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        UUID runId = Objects.requireNonNull(job.getRunId());
        jdbc.update("UPDATE agent_run SET attempt=? WHERE id=?", runs().reviewRetries(), runId);
        var fence = claimLeased(job).orElseThrow().fence();
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, runId));
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), job.getWorkspaceId(), subject, AgentSandboxKind.REVIEW),
                fence,
                AgentRunKind.REVIEW,
                runs().reviewRetries());

        Boolean held = transactions.execute(status -> reviewSandboxRuns(claimService(jobs))
                .end(run, SandboxRunKind.Outcome.HANDED_ON, "WORKFLOW_FAILED", "The program failed."));
        assertThat(held).isTrue();

        var requeued = jobs.findById(job.getId()).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, requeued)).isEqualTo(runs().reviewRetries() + 1);
        // A claim that waits, as one that a lifecycle write blocks: a new lease epoch, no attempt, no spent retry.
        makeAvailable(runId);
        Boolean deferred = transactions.execute(status -> agentRuns
                .claimSubject(job.getWorkspaceId(), subject, Set.of(AgentRunKind.REVIEW))
                .map(lease -> agentRuns.defer(lease.fence(), AgentRuns.Deferral.LOCKED))
                .orElseThrow());
        assertThat(deferred).isTrue();
        makeAvailable(runId);
        assertThat(RuntimeJobTestData.spent(jdbc, jobs.findById(job.getId()).orElseThrow()))
                .isEqualTo(runs().reviewRetries() + 1);
        return requeued;
    }

    private void makeAvailable(UUID runId) {
        jdbc.update(
                "UPDATE agent_run SET available_at = clock_timestamp() - interval '1 second', deferred_until = NULL"
                        + " WHERE id=?",
                runId);
    }

    private ReviewSandboxRuns reviewSandboxRuns(ReviewJobClaimService claims) {
        return reviewSandboxRuns(claims, mock(ReviewAttemptResults.class));
    }

    private ReviewSandboxRuns reviewSandboxRuns(ReviewJobClaimService claims, ReviewAttemptResults results) {
        return new ReviewSandboxRuns(
                claims,
                mock(ReviewAttemptCustody.class),
                jobs,
                results,
                reviewRuns,
                agentRuns,
                mock(AttemptCopyReceipts.class),
                mock(ReviewAttemptMeasurements.class),
                context.getBean(AgentRunAuthority.class),
                runModels);
    }

    /** Leases the job's review run as its review sandbox's pull does; false when the sandbox has nothing to measure. */
    private boolean claimedBySandbox(ReviewJob job, ReviewJobClaimService claims) {
        var sandboxRuns = reviewSandboxRuns(claims);
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, job.getRunId()));

        return Boolean.TRUE.equals(transactions.execute(status -> agentRuns
                .claimSubject(job.getWorkspaceId(), subject, Set.of(AgentRunKind.REVIEW))
                .map(lease -> sandboxRuns.claimed(
                        new AgentSandboxes.LiveSandbox(
                                UUID.randomUUID(), job.getWorkspaceId(), subject, AgentSandboxKind.REVIEW),
                        lease))
                .orElseThrow()));
    }

    @Test
    void shouldClaimAContinuationOnlyToWithholdWhenTheBudgetIsSpent() {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        // Attempt 0 admitted the results and was handed on to compose them.
        RuntimeJobTestData.passAttempt(jdbc, job);
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0, admission_digest=? WHERE id=?",
                "a".repeat(64),
                job.getId());
        var budgets = blockedBudgets(LlmBudgetBlockReason.EXHAUSTED);
        var assignmentSnapshots = mock(ReviewJobAssignments.class);
        when(assignmentSnapshots.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var metrics = new SimpleMeterRegistry();
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, assignmentSnapshots),
                methods,
                assignmentSnapshots,
                context.getBean(ReviewStart.class),
                budgets,
                runModels,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);

        // The review sandbox's claim hands the review on; the composition run's own claim decides to withhold only.
        assertThat(claimedBySandbox(job, claims)).isFalse();
        assertThat(claimLeased(job, claims))
                .hasValueSatisfying(claim -> assertThat(claim.withholdOnly()).isEqualTo(CompositionStop.BUDGET));
        verify(assignmentSnapshots, times(2)).load(any(ReviewJob.class));

        var claimed = jobs.findById(job.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(runKind(claimed)).isEqualTo("REVIEW_COMPOSE");
        assertThat(claimed.getExecutionStartedAt()).isNull();
        assertThat(leasedUntil(claimed))
                .as("the claim leases the attempt for one lease from now")
                .isAfter(Instant.now().plus(runs().leaseTtl()).minusSeconds(60));
    }

    /** Nothing was erased: a source of a kind that no owner attributes cancels the claim with its own reason. */
    @Test
    void shouldCancelAClaimAsAttributionUnknownWhenNoOwnerAttributesASourceKind() {
        var cancelled = claimWithSourceSuppression(SourceSuppression.ATTRIBUTION_UNKNOWN);

        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    @Test
    void shouldCancelAClaimAsAnErasureWhenASourceNamesARestrictedPerson() {
        var cancelled = claimWithSourceSuppression(SourceSuppression.PERSON_RESTRICTED);

        assertThat(cancelled.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    /** Claims a job whose one source the suppression answers with {@code cause}; returns the job's row, which stays. */
    private ReviewJob claimWithSourceSuppression(SourceSuppression cause) {
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        var assignments = mock(ReviewJobAssignments.class);
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        when(assignments.load(any())).thenReturn(assigned);
        when(assignments.load(anyLong(), any(), any())).thenReturn(assigned);
        var sources = mock(SourceSuppressions.class);
        when(sources.cause(anyLong(), any(), anyLong())).thenReturn(cause);
        var realPolicy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                runModels,
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(PrivateReviewRequesters.class));
        var claims = new ReviewJobClaimService(
                jobs,
                realPolicy,
                SandboxReviewClaims.permission(context, realPolicy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                mock(RunModelBudgets.class),
                runModels,
                new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);

        assertThat(claimLeased(job, claims)).isEmpty();

        return jobs.findById(job.getId()).orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAClaimWhenItsFrozenAssignmentIsMissingOrTheJobIsUnderErasure(boolean erased) {
        // The fixture pins an assignment that no row holds.
        var job = queued(binding(DataHandlingTier.IN_HOUSE));
        when(policy.isJobSuppressed(any())).thenReturn(erased);
        var assignments = spy(frozenAssignments);
        var metrics = new SimpleMeterRegistry();
        var claims = new ReviewJobClaimService(
                jobs,
                policy,
                SandboxReviewClaims.permission(context, policy, assignments),
                methods,
                assignments,
                context.getBean(ReviewStart.class),
                mock(RunModelBudgets.class),
                runModels,
                new ReviewJobTelemetry(metrics, Tracer.NOOP),
                SandboxReviewClaims.poolAdmission(context, idleCalls()),
                agentRuns,
                reviewRuns);

        assertThat(claimLeased(job, claims)).isEmpty();

        var failed = jobs.findById(job.getId()).orElseThrow();
        if (erased) {
            assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
            assertThat(failed.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
            verifyNoInteractions(assignments);
            return;
        }
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getErrorMessage()).isNotBlank();
        assertThat(Objects.requireNonNull(failed.getCapture())
                        .path("preparationFailure")
                        .path("stage")
                        .asString())
                .isEqualTo("INPUTS");
        assertThat(claimLeased(job, claims)).isEmpty();
    }

    @Test
    void shouldServeAMemberWhoAcceptsTheCloudFromAnInHouseBindingWhenItIsTheOnlyOne() {
        var inHouse = binding(DataHandlingTier.IN_HOUSE);
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        var routing = new MemberAiRoutingAdapter(
                bindings, preferences, resolver, WorkspacePortFixtures.queries(workspaces), mock(Removals.class));

        assertThat(routing.binding(workspace.getId(), ModelPurpose.PRACTICE_REVIEW, 20L))
                .get()
                .extracting(WorkspaceModelAssignment::getId)
                .isEqualTo(inHouse.getId());
    }

    /**
     * A team review runs on the workspace's cloud model if its author chose Cloud or never chose. No AI and In-house
     * stop it, also when the author chose after the review was queued.
     */
    @ParameterizedTest
    @NullSource
    @EnumSource(AiChoice.class)
    void shouldClaimATeamReviewOnACloudModelUnlessItsAuthorChoseNoAiOrInHouse(@Nullable AiChoice choice) {
        var author = new Account("Author");
        if (choice != null) {
            author.setAiChoice(choice);
            author.setAiChoiceAt(Instant.now());
        }
        long authorId = Objects.requireNonNull(accounts.saveAndFlush(author).getId());
        var cloud = binding(DataHandlingTier.CLOUD);
        var job = queued(cloud);
        var authored = authoredBy(authorId);

        boolean claimed = claimLeased(job, authored.claims()).isPresent();

        var stored = jobs.findById(job.getId()).orElseThrow();
        if (choice == AiChoice.NO_AI || choice == AiChoice.IN_HOUSE_ONLY) {
            assertThat(claimed).isFalse();
            assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
            assertThat(stored.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.MEMBER_AI_DECLINED);
            return;
        }
        assertThat(claimed).isTrue();
        assertThat(stored.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(stored.getCancellationReason()).isNull();
        var model = ConfigSnapshot.fromJson(stored.getConfigSnapshot(), mapper).model();
        assertThat(model.modelId())
                .isEqualTo(Objects.requireNonNull(cloud.getInstanceModel()).getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCheckTheWritersNewInHouseChoiceEvenWithoutAFeedbackModel(boolean cloudReady) {
        var author = new Account("Author");
        long authorId = Objects.requireNonNull(accounts.saveAndFlush(author).getId());
        var cloud = binding(DataHandlingTier.CLOUD);
        var job = queued(cloud);
        job.setConfigSnapshot(ReviewJob.programConfig(null));
        jobs.saveAndFlush(job);
        cloud.setEnabled(cloudReady);
        bindings.saveAndFlush(cloud);
        var policy = authoredBy(authorId).policy();
        assertThat(policy.choiceExcludesModel(job, authorId)).isFalse();

        author.setAiChoice(AiChoice.IN_HOUSE_ONLY);
        author.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(author);

        assertThat(policy.choiceExcludesModel(job, authorId)).isTrue();
    }

    /** The workspace replaces its In-house model by a cloud one while the review waits. */
    @Test
    void shouldCancelAQueuedReviewOfAnInHouseAuthorWhenTheWorkspaceChangesToACloudModel() {
        var author = new Account("Author");
        author.setAiChoice(AiChoice.IN_HOUSE_ONLY);
        author.setAiChoiceAt(Instant.now());
        long authorId = Objects.requireNonNull(accounts.saveAndFlush(author).getId());
        var inHouse = binding(DataHandlingTier.IN_HOUSE);
        var job = queued(inHouse);
        inHouse.setEnabled(false);
        bindings.saveAndFlush(inHouse);
        binding(DataHandlingTier.CLOUD);

        assertThat(claimLeased(job, authoredBy(authorId).claims())).isEmpty();

        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MEMBER_AI_DECLINED);
    }

    /** The assignment names nobody, and a review of the workspace would run on this model. */
    @Test
    void shouldCancelAQueuedPrivateReviewOfAMemberWhoChoseCloudWhenOnlyAnUndeclaredModelIsReady() {
        var requester = new Account("Requester");
        requester.setAiChoice(AiChoice.CLOUD);
        requester.setAiChoiceAt(Instant.now());
        long requesterId =
                Objects.requireNonNull(accounts.saveAndFlush(requester).getId());
        var job = queued(binding(DataHandlingTier.UNDECLARED));
        var requesters = mock(PrivateReviewRequesters.class);
        when(requesters.requesterOf(anyLong(), any()))
                .thenReturn(Optional.of(new PrivateReviewRequesters.Requester(requesterId, true)));

        var claims = claimsOf(RuntimeReviewTestData.assignment(null, null), requesters)
                .claims();

        assertThat(claimLeased(job, claims)).isEmpty();
        assertThat(jobs.findById(job.getId()))
                .get()
                .extracting(ReviewJob::getStatus, ReviewJob::getCancellationReason)
                .containsExactly(ReviewJobStatus.CANCELLED, ReviewJobCancellationReason.MEMBER_AI_DECLINED);
    }

    private record AuthoredClaims(ReviewMemberAiPolicy policy, ReviewJobClaimService claims) {}

    /** The real AI choice policy, and claims that ask it, for a review whose only subject is {@code authorId}. */
    private AuthoredClaims authoredBy(long authorId) {
        return claimsOf(RuntimeReviewTestData.assignment(authorId, null), mock(PrivateReviewRequesters.class));
    }

    private AuthoredClaims claimsOf(ReviewAssignmentSnapshot assignment, PrivateReviewRequesters requesters) {
        var assigned = List.of(assignment);
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(assigned);
        when(assignments.load(anyLong(), any(), any())).thenReturn(assigned);
        var preferences = context.getBean(MemberAiPreferences.class);
        var removals = context.getBean(Removals.class);
        var routing = new MemberAiRoutingAdapter(
                bindings, preferences, resolver, WorkspacePortFixtures.queries(workspaces), removals);
        var realPolicy = new ReviewMemberAiPolicy(
                RunModelPortFixtures.routes(routing, resolver),
                runModels,
                preferences,
                removals,
                context.getBean(SourceSuppressions.class),
                assignments,
                (workspaceId, reviewId) -> true,
                requesters);
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        return new AuthoredClaims(
                realPolicy,
                new ReviewJobClaimService(
                        jobs,
                        realPolicy,
                        SandboxReviewClaims.permission(context, realPolicy, assignments),
                        methods,
                        assignments,
                        context.getBean(ReviewStart.class),
                        budgets,
                        runModels,
                        new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                        SandboxReviewClaims.poolAdmission(context, idleCalls()),
                        agentRuns,
                        reviewRuns));
    }

    private ModelRoute route(WorkspaceModelAssignment binding) {
        return RunModelPortFixtures.route(Objects.requireNonNull(workspace.getId()), binding, resolver);
    }

    private WorkspaceModelAssignment binding(DataHandlingTier tier) {
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setDataHandlingTier(tier);
        binding.setInstanceModel(model(tier));
        binding.setEnabled(true);
        return bindings.saveAndFlush(binding);
    }

    private LlmModel model(DataHandlingTier tier) {
        String slug = "tier-" + UUID.randomUUID();
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        var model = LlmCatalogTestFixtures.model(connection, slug, slug);
        model.setDataHandling(
                switch (tier) {
                    case IN_HOUSE -> DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null);
                    case CLOUD -> DataHandlingFacts.of(LlmDataOperator.PROVIDER, null);
                    case UNDECLARED -> new DataHandlingFacts();
                });
        model = models.save(model);
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("No charge for the declared test model.");
        price.setEffectiveFrom(Instant.now());
        prices.saveAndFlush(price);
        return model;
    }

    private ReviewJob queued(WorkspaceModelAssignment binding) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var currentBinding = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspace.getId(), ModelPurpose.PRACTICE_REVIEW, binding.getDataHandlingTier())
                    .orElseThrow();
            var job = new ReviewJob();
            RuntimeJobTestData.initialize(job, workspace.getId());

            job.setConfigSnapshot(ConfigSnapshot.from(currentBinding, resolver)
                    .withPriceSnapshot(admission.admit(currentBinding).price())
                    .toJson(mapper));
            return jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
        }));
    }
}
