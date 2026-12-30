package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.integrations.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentor.integrations.github.issuecomment.GitHubIssueCommentEventHandler;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolations;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.handler.AnswerAdmission;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.awaitility.core.ConditionTimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One review of a real pull request, from its request to its admitted results and the run that composes them, with only the container and the
 * model's judgement stubbed. The server requests the review's sandbox; the sandbox ({@link ReviewSandboxStub}) pulls its
 * run, which captures the work, and speaks the runner's protocol over the gateway with its own token; the review model
 * is a stub provider behind the real proxy. Between the capture and the first practice start the work may change, as it does on a live install.
 * A review whose readiness withholds every practice spends no attempt on it and shows no failed job.
 */
// The agent runtime without a cluster, as AgentRuntimeWithoutCluster builds it; the sandbox is the runner stub.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
// Its worker claims every queued review job of the shared database, so its context must not outlive the class.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class})
class ReviewEndToEndIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final int GATEWAY_PORT = FixedGatewayPort.pick();

    @DynamicPropertySource
    static void agentJobs(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.agent.enabled", () -> "true");
        // The Kubernetes sandbox runtime needs a fixed gateway port.
        registry.add("hephaestus.sandbox.gateway.port", () -> GATEWAY_PORT);
        // A review's sandbox reaches the gateway at this address, as the claim passes it.
        registry.add("hephaestus.agent.sandbox.gateway-url", () -> "http://127.0.0.1:" + GATEWAY_PORT);
        registry.add("hephaestus.sandbox.kubernetes.namespace", () -> "review-end-to-end");
        // The stub provider listens on this host.
        registry.add("hephaestus.llm.egress.allow-loopback", () -> "true");
    }

    /** What happens to the work between its capture and the first practice start. */
    enum Between {
        NOTHING,
        THE_DISCUSSION_SYNC_FINISHES,
        /**
         * The provider's sync reads the head's merge state and its checks: GitHub's empty status-check rollup or
         * GitLab's report that the head has no pipeline. A webhook carries neither, so the occasion did not hold them.
         */
        THE_SYNC_READS_THE_HEAD_STATUS,
        A_REMARK_ARRIVES,
        A_REVIEW_COMMAND_ARRIVES,
        A_COMMENT_WITH_A_REVIEW_COMMAND_ARRIVES,
        /** A new head replaces the version that the occasion recorded. */
        A_COMMIT_IS_PUSHED
    }

    /** What the practice reads: the work and its discussion, or sources that leave the work record out. */
    enum Reads {
        THE_WORK,
        NOT_THE_RECORD
    }

    /** How the review was asked for: by a person, or by a provider event whose occasion the review then reads. */
    enum Asked {
        BY_REQUEST,
        BY_EVENT
    }

    @Autowired
    private ReviewSandboxStub sandbox;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private SandboxDispatcher dispatcher;

    @Autowired
    private AgentRuntimeTestSupport runtime;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private List<ItemSource> itemSources;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private PracticeService practiceService;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ReviewRequestPolicy requestPolicy;

    @Autowired
    private ReviewRequestService requests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ResultFreshness freshness;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ReviewFreshness reviewFreshness;

    @Autowired
    private ReviewIntegrationData reviewData;

    @Autowired
    private BoardStorageData boardData;

    @Autowired
    private BoardReviewRequestService boardRequests;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ScriptedGitLabNotes gitlab;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private GitLabProjectAdmission gitLabProjectAdmission;

    @Autowired
    private GitLabCalls gitLabCalls;

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private CredentialBundleConverter credentials;

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    /**
     * What the review left: its status and stop reason, the practice's status and reason, its results and whether each
     * still describes the work, the requests that reached the model provider, and what the runner sent and got.
     */
    private record Reviewed(
            Map<String, @Nullable Object> review,
            Map<String, @Nullable Object> practice,
            List<@Nullable String> outcomes,
            List<Currentness> currentness,
            int modelRequests,
            String calls) {}

    /**
     * The whole way of a requested review, up to its comment on the work. The outbox starts only after the text is
     * stored, as after a restart, and it runs twice. The sandbox can lose its lease after its text was accepted.
     */
    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITLAB, false", "GITHUB, true"})
    void shouldPostOneCommentOfARequestedReview(IdentityProviderType type, boolean writerLost) {
        boolean silent = SilentModeRows.isOn(jdbc);
        SilentModeRows.turnOff(jdbc);
        try {
            var onWork = delivering(type);
            // What a title lacks shows in the record alone. The mirror did not read the whole discussion, so a practice
            // that also reads the discussion could not say that something is missing.
            var practice = practice(
                    onWork.work().workspace(),
                    "names-its-change",
                    AboutRole.AUTHOR,
                    List.of(read("scm.pull-request.core")));
            practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
            practices.saveAndFlush(practice);
            sandbox.prepare(() -> {});
            sandbox.pointOutTitle("The title does not name what changed.", "The title names what changes.");
            String comment = "Name the part of the project that changed in the title.";

            runtime.settleWithComment(requested(onWork.work(), practice), comment, writerLost);

            assertThat(onWork.posted()).isEmpty();
            ActionTestSupport.drain(executor, jdbc);
            ActionTestSupport.drain(executor, jdbc);
            assertThat(onWork.posted())
                    .singleElement()
                    .satisfies(post -> assertThat(post.body()).contains(comment));
        } finally {
            SilentModeRows.set(jdbc, silent);
        }
    }

    /** A pull request whose comments a scripted provider keeps. */
    private record OnWork(Work work, ScriptedCommentThreads threads, String thread) {
        List<ScriptedCommentThreads.Comment> posted() {
            return threads.on(thread);
        }
    }

    /** A pull request in a workspace that posts automatic feedback on the work, at a scripted provider. */
    private OnWork delivering(IdentityProviderType type) {
        if (type == IdentityProviderType.GITHUB) {
            var work = workWithCurrentAccess(ensureGitHubProvider());
            var pull = work.pull();
            var repository = Objects.requireNonNull(pull.getRepository()).getNameWithOwner();
            github.head(repository, pull.getNumber(), pull.getHeadRefOid());
            return new OnWork(work, github.threads(), ScriptedGitHub.pullRequest(repository, pull.getNumber()));
        }
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(type, ScriptedGitLabNotes.SERVER)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(type, ScriptedGitLabNotes.SERVER)));
        var work = workWithCurrentAccess(provider);
        var pull = work.pull();
        var base = Objects.requireNonNull(pull.getBaseRefOid());
        gitlab.mergeRequestId(pull.getNumber(), pull.getNativeId());
        gitlab.diffVersion(
                pull.getNumber(),
                base,
                base,
                Objects.requireNonNull(pull.getHeadRefOid()),
                "README.md",
                "@@ -1 +1 @@\n-Before\n+After");
        return new OnWork(work, gitlab.threads(), ScriptedGitLabNotes.mergeRequest(pull.getNumber()));
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "true,true"})
    void shouldSealAProgramWithoutAModelCall(
            boolean fullPool, boolean spent, @Autowired JsonMapper json, @Autowired ReviewJobRepository jobs) {
        var work = work(IdentityProviderType.GITHUB);
        long workspace = work.workspace().getId();
        var practice = practice(work.workspace(), Reads.THE_WORK);
        runtime.useProgram(workspace, practice);
        if (fullPool) {
            long pool = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT call_pool_id FROM workspace_llm_model WHERE workspace_id=?", Long.class, workspace));
            assertThat(jdbc.update("UPDATE llm_call_pool SET max_concurrent_calls=1 WHERE id=?", pool))
                    .isOne();
            var busy = new ReviewJob();
            RuntimeJobTestData.initialize(busy, workspace);
            ReviewJobFixtures.withStatus(busy, ReviewJobStatus.RUNNING);
            busy.setConfigSnapshot(json.createObjectNode());
            busy.setStartedAt(Instant.now().minus(Duration.ofMinutes(2)));
            busy.setCallPoolId(pool);
            jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, busy));
        } else {
            assertThat(jdbc.update(
                            "UPDATE workspace_model_assignment SET enabled=false WHERE workspace_id=?", workspace))
                    .isOne();
        }
        if (spent) runtime.spendTheBudget(workspace);
        sandbox.prepare(() -> {});
        int calls = runtime.modelRequests();
        var review = requested(work, practice);
        runtime.settle(review);

        assertThat(sandbox.calls).anySatisfy(call -> assertThat(call.path()).isEqualTo("review/end"));
        assertThat(runtime.modelRequests()).isEqualTo(calls);
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id=?", String.class, review))
                .containsExactly("MET");
        var job = jdbc.queryForMap("""
                SELECT j.status, j.call_pool_id, r.feedback_writing
                FROM review_job j JOIN review r ON (r.id,r.workspace_id)=(j.review_id,j.workspace_id)
                WHERE j.workspace_id=? AND j.review_id=?
                """, workspace, review);
        assertThat(job).containsEntry("status", "COMPLETED").containsEntry("call_pool_id", null);
        assertThat(job).containsEntry("feedback_writing", "NOTHING_TO_SAY");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldTryADraftProgramWithoutAModelCall(boolean spent) {
        var work = work(IdentityProviderType.GITHUB);
        var draft = trialDraft(work, spent);
        runtime.useProgram(work.workspace().getId(), draft);
        sandbox.prepare(() -> {});
        int calls = runtime.modelRequests();
        var trial = reviews.request(trialRequest(work, draft));

        runtime.settle(trial);

        assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE");
        assertThat(membership(trial, draft)).containsEntry("state", "TRIED");
        assertThat(runtime.modelRequests()).isEqualTo(calls);
        assertNoResultAndNoFeedback(work, trial);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseATrialThatNeedsAnUnavailableModelOrBudget(boolean spent) {
        var work = work(IdentityProviderType.GITHUB);
        var request = trialRequest(work, trialDraft(work, spent));
        assertThatThrownBy(() -> reviews.request(request))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal -> assertThat(refusal.reason())
                                .isEqualTo(
                                        spent
                                                ? ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE
                                                : ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    private Practice trialDraft(Work work, boolean spent) {
        long workspace = work.workspace().getId();
        if (spent) runtime.spendTheBudget(workspace);
        else
            assertThat(jdbc.update(
                            "UPDATE workspace_model_assignment SET enabled=false WHERE workspace_id=?", workspace))
                    .isOne();
        var like = practice(work.workspace(), Reads.THE_WORK);
        return practiceVersions.create(new PracticeVersionService.NewPractice(
                workspace,
                "draft-title",
                like.getKind(),
                runtime.currentDefinition(workspace, like),
                null,
                0,
                null,
                PracticeState.DRAFT,
                null));
    }

    private ReviewRequest trialRequest(Work work, Practice practice) {
        var admin = persistUser("trial-admin-" + UUID.randomUUID());
        ensureMembership(work.workspace(), admin, Membership.WorkspaceRole.ADMIN);
        return trialRequest(work, practice, accountId(admin));
    }

    @Test
    void shouldMeasureThePracticeWhenTheWorkDidNotChange() {
        assertMeasured(review(Between.NOTHING));
    }

    @Test
    void shouldEvaluateTheRequestedBoardVersionAndKeepItCurrentAfterTheNextCapture() {
        var board = capturedBoard();
        var first = send(board, "Return cups at the counter");
        var firstReview = request(board, first);
        var firstResultId = measure(board, firstReview, first);
        assertThat(sandbox.calls).anySatisfy(call -> {
            assertThat(call.path()).isEqualTo("evidence");
            assertThat(call.status()).isEqualTo(200);
        });

        var second = send(board, "Return cups at the entrance");
        assertThat(reviewFreshness.capturedCurrentness(board.workspace(), firstReview))
                .isEqualTo(Currentness.CURRENT);

        var firstResult =
                results.findByIdAndWorkspaceId(firstResultId, board.workspace()).orElseThrow();
        assertThat(firstResult.citations())
                .extracting(citation -> citation.path("quote").asString())
                .containsExactly("Sticky note: Return cups at the counter");
        assertThat(freshness.states(board.workspace(), List.of(firstResult)))
                .containsEntry(firstResultId, Currentness.CURRENT);

        long otherWorkspace =
                Objects.requireNonNull(reviewData.scenario().workspace().getId());
        assertThatThrownBy(() -> reviewFreshness.startCurrentness(
                        otherWorkspace, new ReviewAssignmentId(firstReview, board.practice(), firstResult.getItemId())))
                .isInstanceOf(NoSuchElementException.class);

        UUID secondResult = measure(board, request(board, second), second);

        assertThat(results.findByIdAndWorkspaceId(firstResultId, board.workspace())
                        .orElseThrow()
                        .getEndReason())
                .isEqualTo(ResultEndReason.REPLACED);
        assertThat(results.findCurrentClaim(board.workspace(), board.practice(), firstResult.getItemId(), null))
                .map(Result::getId)
                .contains(secondResult);
    }

    @Test
    void shouldKeepTheNewerBoardVersionCurrentWhenItsEarlierVersionIsReviewedLater() {
        var board = capturedBoard();
        var earlier = send(board, "Return cups at the counter");
        var newer = send(board, "Return cups at the entrance");
        var newerReview = request(board, newer);
        var newerResultId = measure(board, newerReview, newer);
        var earlierReview = request(board, earlier);
        var earlierResultId = measure(board, earlierReview, earlier);

        assertThat(jdbc.queryForList(
                        "SELECT id FROM review WHERE workspace_id = ? AND id IN (?, ?) ORDER BY ordered_at, id",
                        UUID.class,
                        board.workspace(),
                        newerReview,
                        earlierReview))
                .containsExactly(newerReview, earlierReview);
        var earlierResult = results.findByIdAndWorkspaceId(earlierResultId, board.workspace())
                .orElseThrow();
        var newerResult =
                results.findByIdAndWorkspaceId(newerResultId, board.workspace()).orElseThrow();
        assertThat(earlierResult.getEndReason()).isEqualTo(ResultEndReason.OUTRANKED);
        assertThat(newerResult.getEndedAt()).isNull();
        assertThat(freshness.states(board.workspace(), List.of(newerResult)))
                .containsEntry(newerResultId, Currentness.CURRENT);
    }

    @Test
    void shouldKeepTheLaterReviewsResultWhenAChangedPracticeReviewsTheSameBoardVersionAgain() {
        var board = capturedBoard();
        var version = send(board, "Return cups at the counter");
        var firstReview = request(board, version);
        var firstResult = measure(board, firstReview, version);
        transactions.executeWithoutResult(status -> practiceVersions.append(
                practices.findById(board.practice()).orElseThrow(),
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.capturedBoard(), "Return every cup"),
                null));

        var secondReview = request(board, version);
        assertThat(secondReview).isNotEqualTo(firstReview);
        var secondResult = measure(board, secondReview, version);

        assertThat(results.findByIdAndWorkspaceId(firstResult, board.workspace())
                        .orElseThrow()
                        .getEndReason())
                .isEqualTo(ResultEndReason.REPLACED);
        assertThat(results.findByIdAndWorkspaceId(secondResult, board.workspace())
                        .orElseThrow()
                        .getEndedAt())
                .isNull();
    }

    @Test
    void shouldWithholdThePracticeWhenItsBoardVersionExpiresAfterCapture() {
        assertWithheldWhenVersionEndsAfterCapture(boardData::expire);
    }

    @Test
    void shouldWithholdThePracticeWhenItsBoardVersionIsDeletedAfterCapture() {
        assertWithheldWhenVersionEndsAfterCapture(version -> assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update("DELETE FROM captured_version WHERE id = ?", version))
                .isOne());
    }

    @Test
    void shouldDiscardEvidenceWhenTheBoardVersionIsWithdrawnDuringItsRead(
            @Autowired ReviewJobRepository jobs,
            @Autowired AnswerAdmission admission,
            @Autowired EvidenceFileReads files) {
        var board = capturedBoard();
        String note = "Return cups by the service hatch";
        var version = send(board, note);
        var review = request(board, version);
        var withdrawn = new AtomicBoolean();
        sandbox.prepare(() -> {
            var job = jobs.findByReviewIdAndWorkspaceIdAndStatusIn(
                            review, board.workspace(), List.of(ReviewJobStatus.RUNNING))
                    .orElseThrow();
            var identity = new AdmissionIdentity(job.getId(), board.workspace(), job.getAttempt(), job.getRunId());

            assertThat(admission.readAnswer(identity, snapshot -> {
                        var index = files.prepareManifest(snapshot, Set.of("context/snapshot/main.txt"), null);
                        return () -> {
                            var text = index.get().index().citableTexts().getFirst();
                            var captured = files.readText(snapshot, text.stagedPath(), text.sha256(), true)
                                    .orElseThrow();
                            assertThat(captured).contains(note);

                            // The independent writer commits after the read and before admission checks the version
                            // again.
                            assertThat(PostgreSQLTestContainer.ownerJdbc()
                                            .update(
                                                    "DELETE FROM captured_version WHERE workspace_id = ? AND id = ?",
                                                    board.workspace(),
                                                    version))
                                    .isOne();
                            withdrawn.set(true);
                            return captured;
                        };
                    }))
                    .isEmpty();
        });

        runtime.settle(review);

        assertThat(withdrawn).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM result WHERE workspace_id = ? AND review_id = ?",
                        UUID.class,
                        board.workspace(),
                        review))
                .isEmpty();
    }

    private void assertWithheldWhenVersionEndsAfterCapture(Consumer<UUID> end) {
        var board = capturedBoard();
        var version = send(board, "Return cups at the counter");
        var review = request(board, version);
        var assignment = new ReviewAssignmentId(review, board.practice(), itemId(board, review));
        sandbox.prepare(() -> {
            end.accept(version);
            assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                    .isEqualTo(new PracticeStartCheck(Currentness.UNVERIFIABLE, "NO_CURRENT_WORK"));
        });
        int calls = runtime.modelRequests();

        runtime.settle(review);

        assertThat(runtime.modelRequests()).isEqualTo(calls);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM result WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                        UUID.class,
                        board.workspace(),
                        review,
                        board.practice()))
                .isEmpty();
    }

    private record Board(Workspace workspace0, long account, long boardId, long practice) {
        long workspace() {
            return Objects.requireNonNull(workspace0.getId());
        }
    }

    private Board capturedBoard() {
        var course = reviewData.scenario(new ItemKind(ItemKind.CAPTURED_BOARD), DefinitionTestFixtures.capturedBoard());
        var workspace = course.workspace();
        boardData.takesBoardReviews(workspace, true);
        jdbc.update(
                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                course.account().getId());
        runtime.bindCloudReviewModel(workspace);
        return new Board(
                workspace,
                Objects.requireNonNull(course.account().getId()),
                BoardRows.board(Objects.requireNonNull(workspace.getId())),
                Objects.requireNonNull(course.practice().getId()));
    }

    /** A new version of the board, with {@code text} as its one note. */
    private UUID send(Board board, String text) {
        var version = boardData.version(board.workspace0(), board.boardId(), board.account(), text);
        boardData.item(board.workspace0(), board.boardId());
        return version;
    }

    private UUID request(Board board, UUID version) {
        return boardRequests.request(
                PersonActFixture.self(board.account()), board.workspace(), version, List.of(board.practice()));
    }

    private long itemId(Board board, UUID review) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id FROM review WHERE workspace_id = ? AND id = ?", Long.class, board.workspace(), review));
    }

    private UUID measure(Board board, UUID review, UUID version) {
        long id = itemId(board, review);
        var assignment = new ReviewAssignmentId(review, board.practice(), id);
        sandbox.prepare(() -> assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                .isEqualTo(PracticeStartCheck.current()));
        int calls = runtime.modelRequests();

        runtime.settle(review);

        assertThat(runtime.modelRequests() - calls).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT status FROM review_practice"
                                + " WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                        String.class,
                        board.workspace(),
                        review,
                        board.practice()))
                .containsExactly("DONE");
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM result WHERE workspace_id = ? AND review_id = ? AND practice_id = ?"
                        + " AND item_version = ? AND outcome = 'MET'",
                UUID.class,
                board.workspace(),
                review,
                board.practice(),
                version.toString()));
    }

    /**
     * Another workspace measured a practice of the same slug on its own pull request number 32. This workspace's sandbox
     * then starts, asks the model, stages and seals with its own credential, over the real gateway, while the tenancy
     * check throws on any statement that names no workspace. The other workspace's review stays as it was, and no
     * statement was refused, also none that a caller caught and only logged.
     */
    @Test
    void shouldLeaveAnotherWorkspacesReviewAsItWasWhileThisWorkspaceIsMeasured() {
        var other = work(IdentityProviderType.GITHUB);
        sandbox.prepare(() -> {});
        UUID otherReview = requested(other, practice(other.workspace(), Reads.THE_WORK));
        runtime.settle(otherReview);
        var recorded = recorded(otherReview);
        assertThat(recorded).anySatisfy(row -> assertThat(row).containsEntry("outcome", "MET"));
        double refused = TenancyViolations.count(meters);

        var reviewed = review(Between.NOTHING);

        assertMeasured(reviewed);
        assertThat(sandbox.calls).anySatisfy(call -> assertThat(call.path()).startsWith("results/"));
        assertThat(recorded(otherReview)).isEqualTo(recorded);
        assertThat(TenancyViolations.count(meters)).isEqualTo(refused);
    }

    /** What a review recorded: its status, each practice and membership, its results, and its job's seal. */
    private List<Map<String, @Nullable Object>> recorded(UUID reviewId) {
        var rows = new ArrayList<Map<String, @Nullable Object>>();
        rows.addAll(jdbc.queryForList("SELECT status, stop_reason FROM review WHERE id = ?", reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT practice_id, status, reason FROM review_practice WHERE review_id = ? ORDER BY practice_id",
                reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT practice_id, item_id, state, reason FROM review_item WHERE review_id = ?"
                        + " ORDER BY practice_id, item_id",
                reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT id, outcome, ended_at, end_reason FROM result WHERE review_id = ? ORDER BY id", reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT id, status, admission_attempt, admission_digest FROM review_job WHERE review_id = ?"
                        + " ORDER BY id",
                reviewId));
        return rows;
    }

    /**
     * The only server is lost while the sandbox measures. The driver reports SERVER_UNAVAILABLE, so the attempt
     * runs again: a lost server is never a finding about the work, nor a failed review.
     */
    @Test
    void shouldRunTheAttemptAgainWhenItsServerIsLostDuringExecution() {
        var lost = new AtomicReference<Map<String, @Nullable Object>>();
        sandbox.loseGatewayDuringNextMeasurement(runId -> lost.set(jdbc.queryForMap(
                "SELECT j.status AS job, j.capture IS NOT NULL AS prepared, r.state AS run, r.attempt,"
                        + " v.status AS review, v.stop_reason FROM review_job j JOIN agent_run r ON r.id = j.run_id"
                        + " JOIN review v ON v.id = j.review_id WHERE j.run_id = ?::uuid",
                runId)));

        var reviewed = review(Between.NOTHING);

        assertThat(lost.get())
                .as("the lost attempt waits for its next one, without spending a retry: %s", reviewed.calls())
                .containsEntry("job", "QUEUED")
                .containsEntry("prepared", true)
                .containsEntry("run", "QUEUED")
                .containsEntry("attempt", 0)
                .containsEntry("stop_reason", null);
        assertThat(lost.get().get("review")).isIn("QUEUED", "RUNNING");
        assertMeasured(reviewed);
    }

    @Test
    void shouldMeasureThePracticeWhenTheDiscussionSyncFinishesAfterTheCapture() {
        assertMeasured(review(Between.THE_DISCUSSION_SYNC_FINISHES));
    }

    @Test
    void shouldWithholdThePracticeAsReplacedWhenARemarkArrivesAfterTheCapture() {
        assertReplaced(review(Between.A_REMARK_ARRIVES));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCompleteTheReviewWhenAReviewCommandArrivesAfterTheCapture(IdentityProviderType provider) {
        var reviewed = review(provider, Asked.BY_REQUEST, Between.A_REVIEW_COMMAND_ARRIVES);
        assertThat(reviewed.review()).containsEntry("stop_reason", null);
        assertMeasured(reviewed);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCompleteTheRunningReviewWhenACommandAndItsAnswerArrive(
            IdentityProviderType provider,
            @Autowired GitHubIssueCommentEventHandler githubComments,
            @Autowired GitLabIssueCommentProcessor gitlabComments,
            @Autowired JsonMapper json) {
        var work = commandWork(provider);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {
            long command = remark(work.pull(), work.developer(), "/hephaestus review", "2026-10-01T12:00:00Z");
            storeCommandAnswer(
                    work,
                    provider,
                    command,
                    "Hephaestus did not start a review: a review of this " + workName(provider)
                            + " is already running.",
                    githubComments,
                    gitlabComments,
                    json);
        });

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldShowACurrentResultAfterTheReviewAnswersThatItHasNothingToPost(
            IdentityProviderType provider,
            @Autowired GitHubIssueCommentEventHandler githubComments,
            @Autowired GitLabIssueCommentProcessor gitlabComments,
            @Autowired JsonMapper json) {
        var work = commandWork(provider);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        long command = remark(work.pull(), work.developer(), "/hephaestus review", "2026-10-01T12:00:00Z");
        var answer = new ReviewRequest.CommentAnswer(IntegrationKind.fromName(provider.name()), command, null);
        sandbox.prepare(() -> {});
        UUID reviewId = requestedBy(work.developer(), work, answer, practice);
        runtime.settle(reviewId);
        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        long workspaceId = work.workspace().getId();
        UUID result = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM result WHERE workspace_id=? AND review_id=?", UUID.class, workspaceId, reviewId));
        assertThat(jdbc.queryForList(
                        "SELECT id FROM feedback WHERE workspace_id=? AND review_id=? AND destination='ON_WORK'",
                        UUID.class,
                        workspaceId,
                        reviewId))
                .isEmpty();
        var before = commandResult(work, result);
        assertThat(before.path("currentness").asString()).isEqualTo("CURRENT");

        String postedAnswer = storeCommandAnswer(
                work,
                provider,
                command,
                "Hephaestus reviewed this " + workName(provider) + " and has no comment to post here.",
                githubComments,
                gitlabComments,
                json);

        var after = commandResult(work, result);
        var stored = results.findByIdAndWorkspaceId(result, workspaceId).orElseThrow();
        var validity = freshness.sourceValidity(workspaceId, List.of(stored)).get(result);
        assertThat(List.of(after.path("currentness"), after.path("endReason"), after.path("summary")))
                .as("the developer's result after the answer, source validity %s", validity)
                .containsExactly(before.path("currentness"), before.path("endReason"), before.path("summary"));

        remark(work.pull(), work.developer(), "> " + postedAnswer.replace("\n", "\n> "), "2026-10-01T12:02:00Z");
        assertThat(commandResult(work, result).path("currentness").asString()).isEqualTo("STALE");
    }

    private JsonNode commandResult(Work work, UUID result) {
        return Objects.requireNonNull(client.get()
                .uri(
                        "/workspaces/{slug}/practices/results/{result}",
                        work.workspace().getWorkspaceSlug(),
                        result)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(work.developer())))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static String workName(IdentityProviderType provider) {
        return provider == IdentityProviderType.GITHUB ? "pull request" : "merge request";
    }

    private Work commandWork(IdentityProviderType type) {
        if (type == IdentityProviderType.GITHUB) return work(type);
        // Webhook admission checks the connection and sender against the configured GitLab instance.
        String url = gitLabCalls.defaultServerUrl();
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(type, url)));
        return work(provider, false);
    }

    private String storeCommandAnswer(
            Work work,
            IdentityProviderType provider,
            long command,
            String text,
            GitHubIssueCommentEventHandler githubComments,
            GitLabIssueCommentProcessor gitlabComments,
            JsonMapper json) {
        long workspaceId = work.workspace().getId();
        String key = "review-command:" + workspaceId + ":" + provider.name() + ":" + command;
        var action = ActionRequest.keyedByIdempotency(
                ActionKind.REVIEW_COMMAND_REPLY,
                workspaceId,
                key,
                key,
                json.createObjectNode(),
                new ActionRequest.Options(null, 10, null, null, RestoreScope.NotNeeded.INSTANCE));
        String body = text + "\n" + DeliveryKeys.replyMarker(action.deliveryKey());
        var pull = work.pull();
        var repository = Objects.requireNonNull(pull.getRepository());
        long noteId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var bot = json.createObjectNode()
                .put("id", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE))
                .put("login", "hephaestus[bot]")
                .put("username", "project_bot")
                .put("type", "Bot");
        String at = "2026-10-01T12:01:00Z";
        String url = pull.getHtmlUrl() + "#reply-" + noteId;
        if (provider == IdentityProviderType.GITHUB) {
            var delivery = json.createObjectNode().put("action", "created");
            delivery.set("sender", bot);
            delivery.putObject("repository")
                    .put("id", repository.getNativeId())
                    .put("full_name", repository.getNameWithOwner());
            delivery.putObject("issue").put("number", pull.getNumber()).putObject("pull_request");
            delivery.putObject("comment")
                    .put("id", noteId)
                    .put("node_id", "IC_" + noteId)
                    .put("body", body)
                    .put("html_url", url)
                    .put("created_at", at)
                    .put("updated_at", at)
                    .set("user", bot);
            var event = json.treeToValue(delivery, GitHubIssueCommentEventDTO.class);
            handle(githubComments, event);
        } else {
            var delivery = json.createObjectNode().put("object_kind", "note").put("event_type", "note");
            delivery.set("user", bot);
            delivery.putObject("project")
                    .put("id", repository.getNativeId())
                    .put("path_with_namespace", repository.getNameWithOwner());
            delivery.putObject("merge_request")
                    .put("id", pull.getNativeId())
                    .put("iid", pull.getNumber())
                    .put("target_project_id", repository.getNativeId());
            delivery.putObject("object_attributes")
                    .put("id", noteId)
                    .put("note", body)
                    .put("noteable_type", "MergeRequest")
                    .put("action", "create")
                    .put("url", url)
                    .put("created_at", at)
                    .put("updated_at", at)
                    .put("author_id", bot.path("id").asLong())
                    .put("noteable_id", pull.getNativeId())
                    .put("project_id", repository.getNativeId());
            var event = json.treeToValue(delivery, GitLabNoteEventDTO.class);
            new GitLabRouteTestFixtures.Deliveries(
                            connections,
                            connectionSettings,
                            gitLabProjectAdmission,
                            json,
                            transactions,
                            gitLabCalls.defaultServerUrl(),
                            deliveryProofs)
                    .handle(
                            work.workspace(),
                            repository,
                            event,
                            () -> transactions.executeWithoutResult(ignored -> {
                                var context = ProcessingContext.forWebhook(
                                        work.workspace().getId(), repository, "create", provider);
                                var parent = Objects.requireNonNull(gitlabComments.resolveParent(event, context));
                                gitlabComments.processNote(event, parent, context);
                            }));
        }
        assertThat(jdbc.queryForList(
                        "SELECT body FROM issue_comment WHERE issue_id=? AND provider_id=? AND native_id=?",
                        String.class,
                        pull.getId(),
                        pull.getProviderId(),
                        noteId))
                .as("the provider's storage path mirrored the answer")
                .containsExactly(body);
        return body;
    }

    @Test
    void shouldWithholdThePracticeWhenAReviewCommandArrivesWithOtherTextAfterTheCapture() {
        assertReplaced(review(Between.A_COMMENT_WITH_A_REVIEW_COMMAND_ARRIVES));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldMeasureTheEventPracticeWhenTheWorkDidNotChange(IdentityProviderType provider) {
        assertMeasured(review(provider, Asked.BY_EVENT, Between.NOTHING));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldMeasureTheEventPracticeWhenTheSyncReadsTheHeadStatusAfterTheOccasion(IdentityProviderType provider) {
        assertMeasured(review(provider, Asked.BY_EVENT, Between.THE_SYNC_READS_THE_HEAD_STATUS));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldWithholdTheEventPracticeAsReplacedWhenARemarkArrivesAfterTheCapture(IdentityProviderType provider) {
        assertReplaced(review(provider, Asked.BY_EVENT, Between.A_REMARK_ARRIVES));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldWithholdTheEventPracticeAsReplacedWhenACommitReplacesTheOccasion(IdentityProviderType provider) {
        assertReplaced(review(provider, Asked.BY_EVENT, Between.A_COMMIT_IS_PUSHED));
    }

    /**
     * The mark on the work hides a stored result: the colleague still sees that the review ended, without its words,
     * and their standing no longer counts it. No erasure runs here, so nothing is said about what one deletes (#6208).
     */
    @Test
    void shouldHideAColleaguesResultAndDropItFromTheirStandingWhenTheWorkIsMarkedErased() {
        var work = work(IdentityProviderType.GITHUB);
        var colleague = persistUser("review-colleague-" + UUID.randomUUID());
        ensureMembership(work.workspace(), colleague, Membership.WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)",
                work.pull().getId(),
                colleague.getId());
        var practice = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        // Only a result of a practice that gives feedback counts toward a standing.
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(practice);
        sandbox.prepare(() -> {});
        var review = requested(work, practice);
        runtime.settle(review);
        assertColleagueReads(work, colleague, review, "STRENGTH", true);

        assertThat(jdbc.update(
                        "UPDATE issue SET authored_text_erased = TRUE WHERE id = ?",
                        work.pull().getId()))
                .isEqualTo(1);

        assertColleagueReads(work, colleague, review, "NOT_OBSERVED", false);
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, review))
                .as("the result stays stored")
                .containsExactly("MET");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldShowEachPracticeCardOnlyToItsReader(boolean programOnly) {
        var provider = ensureGitHubProvider();
        var earlier = work(provider, true);
        var assignee = member(earlier, "card-reader", Membership.WorkspaceRole.MEMBER);
        var authorPractice = practice(earlier.workspace(), Reads.THE_WORK);
        var assignedPractice = practice(
                earlier.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        for (var practice : List.of(authorPractice, assignedPractice)) {
            practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
            practices.saveAndFlush(practice);
        }
        var workspace = earlier.workspace();
        if (programOnly) {
            runtime.useProgram(workspace.getId(), authorPractice);
            runtime.useProgram(workspace.getId(), assignedPractice);
        }
        var repository = repositories
                .findByNameWithOwnerAndProviderId(
                        workspace.getAccountLogin() + "/quiet", Objects.requireNonNull(provider.getId()))
                .orElseThrow();
        var next = pullRequest(repository, earlier.developer(), 41);
        var nextItem = itemWriter.upsert(new ItemRegistration(
                workspace.getId(),
                earlier.item().kind(),
                next.getId(),
                earlier.item().parentId(),
                null));
        var current = new Work(workspace, nextItem, next, earlier.developer());
        for (var work : List.of(earlier, current))
            jdbc.update(
                    "INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)",
                    work.pull().getId(),
                    assignee.getId());

        sandbox.prepare(() -> {});
        sandbox.pointOutTitle("The title gives no purpose", "Name the purpose of the change in its title.");
        runtime.settle(requested(earlier, authorPractice, assignedPractice));
        var review = requested(current, authorPractice, assignedPractice);
        long author = accountId(earlier.developer());
        long assigned = accountId(assignee);
        String authorCard = "Describe the reason for the next export change.";
        String assignedCard = "Ask for a clear purpose before you start the retry work.";
        sandbox.writeCards(review, Map.of(author, authorCard, assigned, assignedCard));
        int before = runtime.modelRequests();
        runtime.settle(review);
        assertThat(runtime.modelRequests() - before).isEqualTo(programOnly ? 2 : 4);

        assertThat(jdbc.queryForList(
                        "SELECT person_account_id FROM feedback WHERE workspace_id=? AND review_id=?"
                                + " AND destination='PRACTICE_PAGE'",
                        Long.class,
                        workspace.getId(),
                        review))
                .containsExactlyInAnyOrder(author, assigned);
        String detail = "/workspaces/{slug}/practices/feedback/practice-page";
        var slug = workspace.getWorkspaceSlug();
        assertThat(colleagueRead(detail, slug, "mock-jwt-user-sub-" + author).toString())
                .contains(authorCard)
                .doesNotContain(assignedCard);
        assertThat(colleagueRead(detail, slug, "mock-jwt-user-sub-" + assigned).toString())
                .contains(assignedCard)
                .doesNotContain(authorCard);
    }

    private void assertColleagueReads(Work work, User colleague, UUID review, String standing, boolean words) {
        var token = "mock-jwt-user-sub-" + accountId(colleague);
        var slug = work.workspace().getWorkspaceSlug();
        var standings = colleagueRead("/workspaces/{slug}/practices/standings", slug, token);
        assertThat(standings
                        .valueStream()
                        .filter(entry -> entry.path("slug").asString().equals("about-its-assignee"))
                        .map(entry -> entry.path("standing").asString()))
                .containsExactly(standing);
        var listed = colleagueRead("/workspaces/{slug}/practice-profile/reviews", slug, token)
                .path("content")
                .path(0);
        assertThat(listed.path("review").path("id").asString()).isEqualTo(review.toString());
        assertThat(listed.path("results").path(0).path("outcome").asString()).isEqualTo("MET");
        assertThat(listed.path("results").path(0).hasNonNull("summary")).isEqualTo(words);
    }

    private JsonNode colleagueRead(String path, String slug, String token) {
        return Objects.requireNonNull(client.get()
                .uri(path, slug)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private void assertReplaced(Reviewed reviewed) {
        assertThat(reviewed.currentness()).as(reviewed.calls()).doesNotContain(Currentness.CURRENT);
    }

    private void assertMeasured(Reviewed reviewed) {
        assertThat(sandbox.calls)
                .as(reviewed.calls())
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("completions"))
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("end"));
        assertThat(reviewed.practice()).as(reviewed.calls()).containsEntry("status", "DONE");
        assertThat(reviewed.practice())
                .as("an item review reviews the item itself")
                .containsEntry("level", "ITEM");
        assertThat(reviewed.outcomes()).as(reviewed.calls()).containsExactly("MET");
        assertThat(reviewed.review()).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(reviewed.currentness())
                .as("the feedback still describes the work, so it can be delivered and shown")
                .containsExactly(Currentness.CURRENT);
        assertThat(reviewed.modelRequests())
                .as("the proxy reached the provider once")
                .isEqualTo(1);
    }

    private Reviewed review(Between between) {
        return review(IdentityProviderType.GITHUB, Asked.BY_REQUEST, between);
    }

    /**
     * A capture reads what its open practices declare, so a retry whose remaining practices read only the code once
     * captured no work record and could not prepare. Every practice's inputs carry that record, so the capture still
     * reads its source. Git checkouts are off here, so the practice requires the discussion instead of the diff.
     */
    @Test
    void shouldMeasureThePracticeWhenNoOpenPracticeReadsTheWorkRecord() {
        var reviewed = review(IdentityProviderType.GITHUB, Asked.BY_REQUEST, Between.NOTHING, Reads.NOT_THE_RECORD);
        assertThat(sandbox.calls)
                .as(reviewed.calls())
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("completions"));
        assertThat(reviewed.modelRequests()).isEqualTo(1);
    }

    @Test
    void shouldCreateNoJobAndNoRunWhenSelectionWithholdsEveryPractice() {
        var work = work(IdentityProviderType.GITHUB);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        var checks = practice(
                work.workspace(),
                "waits-for-its-checks",
                AboutRole.AUTHOR,
                List.of(
                        read("scm.pull-request.core"),
                        new PracticeReadSource(PullRequestChecksRecord.KIND, ReadNeed.REQUIRED)));

        UUID reviewId = requested(work, assignee, checks);

        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(membership(reviewId, checks))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "NO_CHECKS_REPORTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId))
                .isZero();
        assertThat(runs(work)).isZero();
        assertNoResultAndNoFeedback(work, reviewId);
    }

    /**
     * ADR 0125 decision 1: the answer is the same for In-house and No AI. The workspace has only a model that is not
     * declared In-house. The author's choice also covers the practice that is about nobody.
     */
    @ParameterizedTest
    @EnumSource(
            value = AiChoice.class,
            names = {"NO_AI", "IN_HOUSE_ONLY"})
    void shouldAnswerAnotherRequesterAlikeWhenTheAuthorChoseNoAiOrInHouse(AiChoice choice) {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var nobody = practice(work.workspace(), "about-nobody", null, List.of(read("scm.pull-request.core")));
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(work.developer(), choice);

        UUID reviewId = requestedBy(requester, work, author, nobody);

        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(jdbc.queryForList(
                        "SELECT state, reason, detail::text AS detail FROM review_item WHERE review_id = ?", reviewId))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "WITHHELD")
                        .containsEntry("reason", "ROLE_UNAVAILABLE")
                        .containsEntry("detail", null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId))
                .isZero();
        assertNoResultAndNoFeedback(work, reviewId);
    }

    /** An outage comes before anybody's choice, whichever kind of model is off and also when the budget is spent. */
    @ParameterizedTest
    @CsvSource({"NO_AI,UNDECLARED", "IN_HOUSE_ONLY,UNDECLARED", "NO_AI,IN_HOUSE", "IN_HOUSE_ONLY,IN_HOUSE"})
    void shouldAnswerEverybodyAlikeWhenNoModelIsReady(AiChoice choice, String tier) {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(work.developer(), choice);
        runtime.spendTheBudget(work.workspace().getId());
        assertThat(jdbc.update(
                        "UPDATE workspace_model_assignment SET enabled = false, data_handling_tier = ?"
                                + " WHERE workspace_id = ?",
                        tier,
                        work.workspace().getId()))
                .isPositive();

        for (User asking : List.of(requester, work.developer()))
            assertThatThrownBy(() -> requestedBy(asking, work, author))
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            rejected -> assertThat(rejected.reason())
                                    .isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    /** The reply to a comment is public, so what else would stop the review must not tell the two choices apart. */
    @ParameterizedTest
    @CsvSource({"NO_AI,true", "IN_HOUSE_ONLY,true", "NO_AI,false", "IN_HOUSE_ONLY,false"})
    void shouldReplyToTheAuthorAlikeWhenTheBudgetIsSpentOrNoPracticeIsInUse(AiChoice choice, boolean budgetSpent) {
        var work = work(IdentityProviderType.GITHUB);
        if (budgetSpent) {
            practice(work.workspace(), Reads.THE_WORK);
            runtime.spendTheBudget(work.workspace().getId());
        }
        choose(work.developer(), choice);
        // Only a person who has signed in can ask by a comment.
        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(work.developer()));
        var ended = mock(ReviewEnded.class);
        var commands = new ReviewCommandListener(requests, ended, mock(ReviewRepository.class), transactions);

        commands.on(new BotCommandReceivedEvent(
                IntegrationKind.GITHUB,
                work.workspace().getId(),
                work.item().itemId(),
                work.developer().getProviderId(),
                work.developer().getNativeId(),
                44L,
                "address"));

        verify(ended)
                .notStarted(
                        work.workspace().getId(),
                        work.item().itemId(),
                        new ReviewRequest.CommentAnswer(IntegrationKind.GITHUB, 44L, "address"),
                        ReviewEnded.NotStarted.AI_UNAVAILABLE);
    }

    @Test
    void shouldTellAnInHouseAuthorThatTheirChoiceKeepsTheModelFromTheirWork() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        choose(work.developer(), AiChoice.IN_HOUSE_ONLY);

        assertThatThrownBy(() -> requested(work, author, assignee))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.MEMBER_AI_DECLINED);
                    assertThat(refusal.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.OWN_AI_CHOICE.label());
                });
    }

    /** In-house limits the reviews of the person's own work. They can still ask for a review of a teammate's. */
    @Test
    void shouldReviewATeammatesWorkWhenThePersonWhoAsksChoseInHouse() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(requester, AiChoice.IN_HOUSE_ONLY);

        UUID reviewId = requestedBy(requester, work, author);

        assertThat(membership(reviewId, author)).containsEntry("state", "LISTED");
    }

    /** The choice of a person who only holds a role covers the practice about them, and not the author's review. */
    @Test
    void shouldReviewTheAuthorsWorkWhenOnlyTheAssigneeChoseInHouse() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var about = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        User assignee = member(work, "assignee", Membership.WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)",
                work.pull().getId(),
                assignee.getId());
        choose(assignee, AiChoice.IN_HOUSE_ONLY);

        UUID reviewId = requested(work, author, about);

        assertThat(membership(reviewId, author)).containsEntry("state", "LISTED");
        assertThat(membership(reviewId, about))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
    }

    private User member(Work work, String name, Membership.WorkspaceRole role) {
        User saved = persistUser(name + "-" + UUID.randomUUID());
        saved.setProviderId(work.developer().getProviderId());
        User member = users.saveAndFlush(saved);
        ensureMembership(work.workspace(), member, role);
        return member;
    }

    private void choose(User user, AiChoice choice) {
        assertThat(jdbc.update(
                        "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?",
                        choice.name(),
                        accountId(user)))
                .isEqualTo(1);
    }

    @Test
    void shouldRunOnlyTheReadyPracticesWhenSelectionWithholdsSome() {
        var work = work(IdentityProviderType.GITHUB);
        var ready = practice(work.workspace(), Reads.THE_WORK);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});

        UUID reviewId = requested(work, ready, assignee);

        assertThat(membership(reviewId, ready)).containsEntry("state", "LISTED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(await().atMost(Duration.ofSeconds(30))
                        .until(
                                () -> jdbc.queryForObject(
                                        "SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId),
                                count -> count > 0))
                .isEqualTo(1);
        assertThat(runs(work)).isEqualTo(1);

        runtime.settle(reviewId);

        assertThat(sandbox.calls)
                .as("only the ready practice starts")
                .filteredOn(call -> call.path().startsWith("results/"))
                .extracting(ReviewSandboxStub.Call::path)
                .containsExactly("results/" + ready.getSlug());
        assertThat(membership(reviewId, ready)).containsEntry("state", "JUDGED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(ready.getId());
        assertThat(reviewRow(reviewId))
                .as("a practice withheld on purpose is not a runtime that fell short")
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
    }

    /**
     * The runner saves a failure for each practice and seals the attempt. Each failure ends its practice, and the
     * completed attempt spends no retry.
     */
    @Test
    void shouldCloseTheReviewWithoutAnotherAttemptWhenEachPracticeFailed() {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        sandbox.failPrograms();
        UUID reviewId = requested(work, first, second);

        runtime.settle(reviewId);

        for (var practice : List.of(first, second))
            assertThat(membership(reviewId, practice))
                    .containsEntry("state", "WITHHELD")
                    .containsEntry("reason", "WORKFLOW_FAILED");
        assertThat(practicesWithResults(work, reviewId)).isEmpty();
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "EXECUTION_INCOMPLETE");
        assertThat(jdbc.queryForObject("SELECT status FROM review_job WHERE review_id = ?", String.class, reviewId))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state FROM agent_run WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as("one attempt measured, and no run waits")
                .containsExactly("REVIEW/ENDED");
        assertThat(sandbox.calls)
                .as("each practice ends once")
                .filteredOn(call -> call.path().startsWith("results/"))
                .extracting(ReviewSandboxStub.Call::path)
                .containsExactlyInAnyOrder("results/" + first.getSlug(), "results/" + second.getSlug());
    }

    @Test
    void shouldMeasureOnlyTheActivePracticeWhenAnotherWasStoppedWhileTheReviewWaited() {
        var work = work(IdentityProviderType.GITHUB);
        var active = practice(work.workspace(), Reads.THE_WORK);
        var stopped = practice(
                work.workspace(), "stopped-meanwhile", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, active, stopped);
        assertThat(membership(reviewId, stopped)).containsEntry("state", "LISTED");

        setState(work, stopped, PracticeState.STOPPED);
        runtime.settle(reviewId);

        assertThat(sandbox.calls)
                .as("only the active practice starts")
                .filteredOn(call -> call.path().startsWith("results/"))
                .extracting(ReviewSandboxStub.Call::path)
                .containsExactly("results/" + active.getSlug());
        assertThat(membership(reviewId, active)).containsEntry("state", "JUDGED");
        assertThat(membership(reviewId, stopped))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "PRACTICE_STOPPED");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(active.getId());

        setState(work, stopped, PracticeState.ACTIVE);
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** The resume comes before the queued review starts, and the review still leaves the practice out. */
    @Test
    void shouldEndAQueuedReviewWithoutAModelCallWhenItsOnlyPracticeWasStoppedAndResumed() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});
        int providerRequests = runtime.modelRequests();
        UUID reviewId = requested(work, practice);

        setState(work, practice, PracticeState.STOPPED);
        setState(work, practice, PracticeState.ACTIVE);
        runtime.settle(reviewId);

        assertCompletedWithoutMeasurement(reviewId, 0);
        assertThat(runtime.modelRequests()).isEqualTo(providerRequests);
        assertThat(membership(reviewId, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "PRACTICE_STOPPED");
        assertThat(reviewRow(reviewId)).containsEntry("status", "PARTIAL");
        assertNoResultAndNoFeedback(work, reviewId);
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** No review of the item waits, so the stopped practice alone decides the refusal. */
    @Test
    void shouldRefuseARequestWhileItsOnlyPracticeIsStoppedAndReviewItAfterTheResume() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});

        setState(work, practice, PracticeState.STOPPED);
        assertThatThrownBy(() -> requested(work, practice))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal -> assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE));
        assertThat(reviewsOf(work)).isEmpty();

        setState(work, practice, PracticeState.ACTIVE);
        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** The stop comes after the capture: the review finishes with its result. */
    @Test
    void shouldFinishARunningReviewWhenItsPracticeIsStopped() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> setState(work, practice, PracticeState.STOPPED));

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(practice.getId());
        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
    }

    private void setState(Work work, Practice practice, PracticeState state) {
        practiceService.setState(
                WorkspaceContext.fromWorkspace(work.workspace(), Set.of(), null), practice.getSlug(), state);
    }

    private List<@Nullable UUID> reviewsOf(Work work) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ?",
                UUID.class,
                work.workspace().getId());
    }

    /** The mirror has not read the whole discussion, so a practice that requires it whole is not ready at capture. */
    @Test
    void shouldCompleteTheAttemptWithoutASandboxWhenCaptureReadinessWithholdsEveryPractice() {
        var work = work(IdentityProviderType.GITHUB);
        var whole = wholeDiscussion(work);
        sandbox.prepare(() -> {});
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, whole);
        runtime.settle(reviewId);

        assertCompletedWithoutMeasurement(reviewId, 0);
        assertThat(runtime.modelRequests()).isEqualTo(providerRequests);
        assertThat(membership(reviewId, whole))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "READINESS_REFUSED");
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertNoResultAndNoFeedback(work, reviewId);
    }

    /** Selection withholds one practice for its role, and capture withholds the other: the review was not ready. */
    @Test
    void shouldEndAsNotReadyWhenSelectionAndCaptureEachWithholdAPractice() {
        var work = work(IdentityProviderType.GITHUB);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        var whole = wholeDiscussion(work);
        sandbox.prepare(() -> {});

        UUID reviewId = requested(work, assignee, whole);
        runtime.settle(reviewId);

        assertCompletedWithoutMeasurement(reviewId, 0);
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(membership(reviewId, whole))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "READINESS_REFUSED");
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertNoResultAndNoFeedback(work, reviewId);
    }

    private List<@Nullable Long> practicesWithResults(Work work, UUID reviewId) {
        return jdbc.queryForList(
                "SELECT practice_id FROM result WHERE workspace_id = ? AND review_id = ?",
                Long.class,
                work.workspace().getId(),
                reviewId);
    }

    private void assertNoResultAndNoFeedback(Work work, UUID reviewId) {
        assertThat(practicesWithResults(work, reviewId)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback WHERE workspace_id = ? AND review_id = ?",
                        Long.class,
                        work.workspace().getId(),
                        reviewId))
                .isZero();
    }

    @Test
    void shouldQueueAFreeContinuationWhenTheDeadlineLeavesAPracticeOpenAndTheDiscussionChanges() throws Exception {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, first, second);
        UUID measuringRun = Objects.requireNonNull(
                jdbc.queryForObject("SELECT run_id FROM review_job WHERE review_id = ?", UUID.class, reviewId));
        sandbox.reachDeadlineAfterNextStage(() -> {
            assertThat(List.of(membership(reviewId, first), membership(reviewId, second)))
                    .extracting(member -> member.get("state"))
                    .containsExactlyInAnyOrder("JUDGED", "LISTED");
            remark(work.pull(), work.developer(), "A remark after staging", "2026-10-01T12:00:00Z");
            assertThat(reviewFreshness.capturedCurrentness(work.workspace().getId(), reviewId))
                    .isEqualTo(Currentness.STALE);
        });

        dispatcher.dispatch();
        sandbox.drive(reviewId);

        assertThat(jdbc.queryForMap(
                        "SELECT state, stop_reason, attempt AS spent, lease_epoch FROM agent_run WHERE id = ?",
                        measuringRun))
                .as("the measuring run queues its second attempt without spending a retry")
                .containsEntry("state", "QUEUED")
                .containsEntry("stop_reason", null)
                .containsEntry("spent", 0)
                .containsEntry("lease_epoch", 1);
        assertThat(jdbc.queryForObject("SELECT run_id FROM review_job WHERE review_id = ?", UUID.class, reviewId))
                .isEqualTo(measuringRun);
        assertThat(reviewRow(reviewId)).containsEntry("status", "QUEUED");
        assertThat(List.of(membership(reviewId, first), membership(reviewId, second)))
                .extracting(member -> member.get("state"))
                .containsExactlyInAnyOrder("JUDGED", "LISTED");

        runtime.settle(reviewId);

        assertThat(reviewRow(reviewId))
                .as("the continuation measures the practice that the deadline left open")
                .containsEntry("status", "COMPLETE")
                .containsEntry("stop_reason", null);
        assertThat(jdbc.queryForList("SELECT status FROM review_practice WHERE review_id = ?", String.class, reviewId))
                .containsExactly("DONE", "DONE");
    }

    /**
     * Nothing moves between the attempt that saved one practice and its continuation. The attempt seals nothing early:
     * the continuation measures the open practice, and no practice is owed.
     */
    @Test
    void shouldMeasureTheOpenPracticeInTheContinuationWhenNothingMoved() throws Exception {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, first, second);
        sandbox.reachDeadlineAfterNextStage(() -> {});

        runtime.settle(reviewId);

        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(jdbc.queryForList("SELECT status FROM review_practice WHERE review_id = ?", String.class, reviewId))
                .as("the continuation measures the practice that the deadline left open")
                .containsExactly("DONE", "DONE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_item WHERE review_id = ? AND state = 'WITHHELD'",
                        Integer.class,
                        reviewId))
                .as("no practice is owed")
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE review_id = ?", Integer.class, reviewId))
                .isEqualTo(2);
    }

    /**
     * A push between the attempt that saved one practice and its continuation moves the version. The continuation goes
     * on with the copy that the first attempt captured, so both results are about one version.
     */
    @Test
    void shouldMeasureTheOpenPracticeOnTheKeptCopyWhenAPushMovesTheVersion() throws Exception {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, first, second);
        sandbox.reachDeadlineAfterNextStage(() -> jdbc.update(
                "UPDATE issue SET head_ref_oid=? WHERE id=?",
                "c".repeat(40),
                work.pull().getId()));

        runtime.settle(reviewId);

        assertThat(jdbc.queryForList("SELECT status FROM review_practice WHERE review_id = ?", String.class, reviewId))
                .containsExactly("DONE", "DONE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT item_version) FROM result WHERE review_id = ?", Integer.class, reviewId))
                .isEqualTo(1);
    }

    /**
     * The only server crashes after the attempt saved its practice and before it sealed. The next attempt finds no
     * open practice. It keeps the saved result and goes straight to the feedback step.
     */
    @Test
    void shouldWriteFeedbackFromSavedResultsWhenTheNextAttemptFindsNoOpenPractice() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(this::expireLease);
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertFinishedWithoutAnotherMeasurement(reviewId, work);
        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(runtime.modelRequests() - providerRequests).isEqualTo(1);
    }

    @Test
    void shouldRefuseTheMeasuringSandboxTokenAfterItHandsOnToTheFeedbackSandbox() {
        boolean silent = SilentModeRows.isOn(jdbc);
        SilentModeRows.turnOff(jdbc);
        try {
            var work = delivering(IdentityProviderType.GITHUB).work();
            // The title alone must supply all the evidence for the practice.
            var practice = practice(
                    work.workspace(), "names-its-change", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
            practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
            practices.saveAndFlush(practice);
            sandbox.prepare(() -> {});
            sandbox.checkHandoff();
            sandbox.pointOutTitle("The title gives no purpose", "Name the purpose of the change in its title.");

            UUID reviewId = requested(work, practice);
            runtime.settle(reviewId);

            assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE");
            assertThat(sandbox.calls)
                    .contains(new ReviewSandboxStub.Call("feedback/evidence", 409, ""))
                    .as("calls of the measuring and feedback sandboxes")
                    .filteredOn(call -> call.path().startsWith("retired/"))
                    .hasSize(2)
                    .allSatisfy(call -> assertThat(call.status()).isIn(401, 403, 409, 410));
        } finally {
            SilentModeRows.set(jdbc, silent);
        }
    }

    /**
     * The pull request moved on before the next attempt. The result still describes the version it measured.
     */
    @Test
    void shouldKeepWhatALostAttemptSavedWhenTheWorkMovedOn() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(runId -> {
            jdbc.update(
                    "UPDATE issue SET head_ref_oid = ? WHERE id = ?",
                    "c".repeat(40),
                    work.pull().getId());
            expireLease(runId);
        });

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertFinishedWithoutAnotherMeasurement(reviewId, work);
        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(reviewRow(reviewId).get("status")).isNotEqualTo("FAILED");
    }

    /**
     * A practice that only a merge can concern does not apply to open work. Its capture admits that result without a
     * sandbox. The attempt completes without a feedback call.
     */
    @Test
    void shouldCompleteWithoutFeedbackWhenCaptureFindsEveryPracticeInapplicable(
            @Autowired HistoryCustodyQuery history) {
        var work = work(IdentityProviderType.GITHUB);
        var merged = practice(
                work.workspace(),
                "concerns-a-merge",
                AboutRole.AUTHOR,
                List.of(read("scm.pull-request.core")),
                new AppliesWhen(
                        List.of(new AppliesWhenClause(null, null, null, true)), "The pull request is not merged."));
        sandbox.prepare(() -> {});

        UUID reviewId = requested(work, merged);
        runtime.settle(reviewId);

        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state || '/' || coalesce(stop_reason, '') FROM agent_run"
                                + " WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as(sandbox.calls.toString())
                .containsExactly("REVIEW/ENDED/COMPLETED");
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, reviewId))
                .containsExactly("DOES_NOT_APPLY");
        assertThat(jdbc.queryForMap("SELECT status, error_message FROM review_job WHERE review_id = ?", reviewId))
                .containsEntry("status", "COMPLETED")
                .containsEntry("error_message", null);

        var job = jdbc.queryForMap("""
            SELECT id, capture #>> '{sourceSummary,capturedAt}' AS captured
            FROM review_job WHERE review_id=? AND workspace_id=? AND admission_digest IS NOT NULL
            """, reviewId, work.workspace().getId());
        var receipt = new HistoryCustodyQuery.Receipt(reviewId, (UUID) Objects.requireNonNull(job.get("id")));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_attempt_input WHERE job_id=? AND workspace_id=?",
                        Long.class,
                        receipt.producingJobId(),
                        work.workspace().getId()))
                .isZero();
        assertThat(history.capturedAt(work.workspace().getId(), List.of(receipt)))
                .containsEntry(
                        receipt,
                        Instant.parse(
                                Objects.requireNonNull(job.get("captured")).toString()));
    }

    @Test
    void shouldKeepTheSavedEvidenceWhenTheLostAttemptHasADamagedIndex() {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID review = requested(work, first, second);
        String evidence =
                "SELECT id, evidence_copy_id, evidence::text AS evidence FROM result WHERE review_id=? AND workspace_id=?";
        var saved = new AtomicReference<Map<String, @Nullable Object>>();
        sandbox.crashAfterNextStage(run -> {
            saved.set(jdbc.queryForMap(evidence, review, work.workspace().getId()));
            assertThat(jdbc.update("""
                UPDATE review_attempt_input SET sha256=repeat('0',64)
                WHERE workspace_id=? AND copy_id=? AND path='INDEX.json'
                """, work.workspace().getId(), saved.get().get("evidence_copy_id")))
                    .isOne();
            expireLease(run);
        });
        int before = runtime.modelRequests();
        runtime.settle(review);
        assertThat(saved.get().get("evidence")).isNotNull();
        assertThat(jdbc.queryForList(evidence, review, work.workspace().getId()))
                .hasSize(2)
                .contains(saved.get())
                .extracting(row -> row.get("evidence_copy_id"))
                .doesNotHaveDuplicates();
        assertThat(runtime.modelRequests() - before).isEqualTo(2);
    }

    /**
     * As above, but one practice was still open after the crash. A new capture would find it not ready, but the next
     * attempt measures it on the copy that the lost attempt captured: both results name that copy.
     */
    @Test
    void shouldMeasureTheOpenPracticeOnTheKeptCopyWhenTheAttemptThatCapturedItWasLost() {
        var work = work(IdentityProviderType.GITHUB);
        discussionReadWhole(work, true);
        var first = wholeDiscussion(work, "reads-the-whole-discussion");
        var second = wholeDiscussion(work, "reads-the-whole-discussion-too");
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(runId -> {
            discussionReadWhole(work, false);
            // As a server that died during a capture of this job leaves it.
            jdbc.update("""
                    INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                    SELECT gen_random_uuid(),workspace_id,id,'CAPTURING',jsonb_build_object('attempt',attempt,
                        'identities','[]'::jsonb,'writers','[]'::jsonb,'repositories','[]'::jsonb)
                    FROM review_job WHERE run_id=?::uuid
                    """, runId);
            expireLease(runId);
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, first, second);
        runtime.settle(reviewId);

        assertThat(List.of(membership(reviewId, first), membership(reviewId, second)))
                .as(sandbox.calls.toString())
                .extracting(member -> member.get("state"))
                .containsExactly("JUDGED", "JUDGED");
        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(jdbc.queryForList("SELECT evidence_copy_id FROM result WHERE review_id = ?", UUID.class, reviewId))
                .hasSize(2)
                .doesNotContainNull()
                .satisfies(copies -> assertThat(copies.getFirst()).isEqualTo(copies.getLast()));
        assertThat(runtime.modelRequests() - providerRequests)
                .as("no practice is measured twice")
                .isEqualTo(2);
    }

    /**
     * The attempt ended while it prepared: its job completed with no error, and its run ended completed. No sandbox
     * measured, and the attempt spent no retry: the run's spent attempts stay at {@code spent}.
     */
    private void assertCompletedWithoutMeasurement(UUID reviewId, int spent) {
        assertThat(jdbc.queryForMap(
                        "SELECT j.status AS job, j.error_message, j.execution_started_at, r.state AS run,"
                                + " r.stop_reason AS run_stop, r.attempt AS spent"
                                + " FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.review_id = ?",
                        reviewId))
                .as(sandbox.calls.toString())
                .containsEntry("job", "COMPLETED")
                .containsEntry("error_message", null)
                .containsEntry("execution_started_at", null)
                .containsEntry("run", "ENDED")
                .containsEntry("run_stop", "COMPLETED")
                .containsEntry("spent", spent);
        assertThat(sandbox.calls)
                .as("the attempt stops at its preparation")
                .anySatisfy(
                        call -> assertThat(call.path() + " " + call.status()).isEqualTo("runtime 409"))
                .noneMatch(call -> call.path().startsWith("results/")
                        || call.path().equals("completions")
                        || call.path().equals("review/end"));
    }

    /**
     * An admin starts a trial and loses the role while it runs. The workspace asked for the trial, so it runs to its end.
     * Only an admin can read what it found, at the time of the read, and a trial sends no feedback.
     */
    @Test
    void shouldFinishATrialAndShowNothingOfItToItsRequesterWhoIsNoAdminAnyMore() {
        var work = work(IdentityProviderType.GITHUB);
        long workspace = work.workspace().getId();
        var practice = practice(work.workspace(), Reads.THE_WORK);
        var admin = persistUser("trial-admin-" + UUID.randomUUID());
        ensureMembership(work.workspace(), admin, Membership.WorkspaceRole.ADMIN);
        long account = accountId(admin);
        var request = trialRequest(work, practice, account);
        UUID trial = reviews.request(request);
        assertThat(reviews.request(request)).isEqualTo(trial);
        sandbox.prepare(() -> {
            readTrial(work, trial, account).expectStatus().isOk().expectBody(Void.class);
            jdbc.update(
                    "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                    workspace,
                    account);
        });

        runtime.settle(trial);

        assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(reviews.request(request)).isEqualTo(trial);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, trial))
                .isOne();
        assertThat(membership(trial, practice)).containsEntry("state", "TRIED");
        readTrial(work, trial, account).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(jdbc.queryForList(
                        "SELECT kind FROM agent_run WHERE workspace_id = ?",
                        String.class,
                        work.workspace().getId()))
                .containsExactly("REVIEW");
        assertNoResultAndNoFeedback(work, trial);
    }

    /** The repository closes after the trial. Its outcome stays, and a second trial does not start. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldQuoteATrialOnlyWhileItsRequesterCanOpenTheWork(IdentityProviderType type) {
        var work = workWithCurrentAccess(
                type == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider());
        WorkspaceTestFixtures.enabledGitLabFeatures(
                jdbc, Objects.requireNonNull(work.pull().getRepository()).getId());
        long admin = caseAdmin(work);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});
        var started = Objects.requireNonNull(startTrial(work, practice, admin)
                .expectStatus()
                .isAccepted()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
        runtime.settle(started.id());
        var open = Objects.requireNonNull(outcome(work, started.id(), admin));
        assertThat(open.summary()).isNotEmpty();

        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL, public_observation_at=NULL WHERE workspace_id=?",
                work.workspace().getId());

        var closed = Objects.requireNonNull(outcome(work, started.id(), admin));
        assertThat(closed.outcome()).isEqualTo(open.outcome());
        assertThat(closed.summary()).isEmpty();
        assertThat(closed.explanation()).isEmpty();
        assertThat(closed.problems()).isEmpty();
        assertThat(closed.citations()).isEmpty();
        startTrial(work, practice, admin).expectStatus().isNotFound().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec startTrial(Work work, Practice practice, long account) {
        return client.post()
                .uri("/workspaces/{slug}/practice-trials", work.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .bodyValue(Map.of(
                        "practiceSlug",
                        practice.getSlug(),
                        "itemId",
                        Long.toString(work.item().itemId())))
                .exchange();
    }

    private @Nullable TrialOutcomeDTO outcome(Work work, UUID trial, long account) {
        return Objects.requireNonNull(readTrial(work, trial, account)
                        .expectStatus()
                        .isOk()
                        .expectBody(TrialDTO.class)
                        .returnResult()
                        .getResponseBody())
                .outcome();
    }

    private ReviewRequest trialRequest(Work work, Practice practice, long account) {
        return ReviewRequest.builder()
                .requestKey(UUID.randomUUID())
                .requestDigest("d".repeat(64))
                .workspaceId(work.workspace().getId())
                .itemId(work.item().itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(account)
                .practiceIds(List.of(practice.getId()))
                .build();
    }

    @Autowired
    private CaseRetention caseRetention;

    @Autowired
    private OwnerScope caseOwners;

    @Autowired
    private EvidenceFolderPersonDataCatalog caseCopies;

    private Work caseWork() {
        var work = workWithCurrentAccess(ensureGitHubProvider());
        discussionReadWhole(work, true);
        return work;
    }

    private long caseAdmin(Work work) {
        return claimAdmin(member(work, "case-admin", Membership.WorkspaceRole.ADMIN));
    }

    private long claimAdmin(User reader) {
        long admin = accountId(reader);
        var account = accountRepository.findById(admin).orElseThrow();
        account.claim();
        accountRepository.saveAndFlush(account);
        return admin;
    }

    private WebTestClient.ResponseSpec keep(Work work, ItemRef item, Practice practice, long admin) {
        return client.post()
                .uri(
                        "/workspaces/{slug}/practice-trials/cases",
                        work.workspace().getWorkspaceSlug())
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + admin))
                .bodyValue(Map.of(
                        "trial", Map.of("practiceSlug", practice.getSlug(), "itemId", Long.toString(item.itemId()))))
                .exchange();
    }

    private SavedCaseDTO saved(Work work, ItemRef item, Practice practice, long admin) {
        return Objects.requireNonNull(keep(work, item, practice, admin)
                .expectStatus()
                .isCreated()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<@Nullable UUID> caseIds(Work work) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=?",
                        UUID.class,
                        work.workspace().getId());
    }

    private void eraseCasesOf(long account, PersonScope scope) {
        var store = caseCopies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> {
            caseOwners.ofJob(account);
            var selection = store.select(scope);
            assertThat(selection.rows()).hasSize(1);
            assertThat(store.erase(selection, scope)).isOne();
        });
    }

    @Test
    void shouldRunOneTestAfterTheOtherAndResumeWhenRepositoryAccessIsConfirmedAgain(
            @Autowired TrialComparisons comparisons,
            @Autowired ReviewPermission permission,
            @Autowired TrialStarts starts) {
        var work = caseWork();
        long ws = work.workspace().getId();
        long owner = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        var saved = saved(work, work.item(), practice, owner);
        var first = practice.getCurrentVersion();
        var second = practiceVersions.append(
                practice,
                DefinitionTestFixtures.withCriteria(runtime.currentDefinition(ws, practice), "Name each decision."),
                owner);
        var act = PersonActFixture.self(owner);
        sandbox.prepare(() -> {});
        var started = comparisons.start(
                act,
                ws,
                UUID.randomUUID(),
                new ComparisonRequestDTO(
                        saved.caseRef(),
                        List.of(
                                Objects.requireNonNull(first.getId()).toString(),
                                Objects.requireNonNull(second.getId()).toString())));
        var trials = started.reviewIds();
        assertThat(trials).hasSize(2);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL, public_observation_at=NULL WHERE workspace_id=?",
                ws);
        for (var trial : trials) {
            var run = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT run_id FROM review_job WHERE workspace_id=? AND review_id=?", UUID.class, ws, trial));
            assertThat(permission.ask(new AgentRunRef(run, ws)))
                    .isEqualTo(new ReviewPermission.Later(WaitReason.PAUSED));
        }
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now() WHERE workspace_id=?",
                ws);
        runtime.settleWith(trials.getFirst(), () -> {
            var waiting = jdbc.queryForList(
                    "SELECT id FROM review WHERE workspace_id=? AND kind='TRIAL' AND status='QUEUED'", UUID.class, ws);
            assertThat(waiting).hasSize(1);
            assertThat(transactions.<Boolean>execute(status -> starts.mustWait(ws, waiting.getFirst())))
                    .isTrue();
        });
        var copy = "SELECT evidence_copy_id FROM review_job WHERE workspace_id=? AND review_id=?";
        var captured = new AtomicReference<@Nullable UUID>();
        sandbox.loseGatewayDuringNextMeasurement(
                runId -> captured.set(jdbc.queryForObject(copy, UUID.class, ws, trials.getLast())));
        runtime.settle(trials.getLast());
        assertThat(captured.get()).as("the copy of the lost attempt").isNotNull();
        assertThat(jdbc.queryForObject(copy, UUID.class, ws, trials.getLast()))
                .as("the next attempt goes on with it")
                .isEqualTo(captured.get());
        for (var trial : trials) assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE");
        var report = comparisons.report(act, ws, started.comparisonId());
        assertThat(report.reviewIds()).isEqualTo(trials);
        assertThat(report.models()).containsOnlyKeys(trials);
    }

    /** The case belongs to a person, and the steps of its trials belong to the workspace. */
    @Test
    void shouldStoreTheStepsOfBothWorkflowVersionsThatACaseCompares(@Autowired TrialComparisons comparisons) {
        var work = caseWork();
        long ws = work.workspace().getId();
        long owner = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        var saved = saved(work, work.item(), practice, owner);
        var versions = List.of(
                Objects.requireNonNull(runtime.useModelProgram(
                                        ws, practice, "export default async () => ({status: \"MET\"});\n")
                                .getId())
                        .toString(),
                Objects.requireNonNull(runtime.useModelProgram(
                                        ws, practice, "export default async () => ({status: \"MET\"}); // changed\n")
                                .getId())
                        .toString());
        var act = PersonActFixture.self(owner);
        var request = new ComparisonRequestDTO(saved.caseRef(), versions);
        assertThat(comparisons.plan(act, ws, request).versions()).hasSize(2);
        sandbox.prepare(() -> {});
        int modelRequests = runtime.modelRequests();

        var started = comparisons.start(act, ws, UUID.randomUUID(), request);

        var trials = started.reviewIds();
        assertThat(trials).hasSize(2);
        for (var trial : trials) {
            runtime.settle(trial);
            assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE");
            assertThat(membership(trial, practice)).containsEntry("state", "TRIED");
            var steps = Objects.requireNonNull(client.get()
                    .uri(
                            "/workspaces/{slug}/practices/reviews/{review}/calls",
                            work.workspace().getWorkspaceSlug(),
                            trial)
                    .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + owner))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(ReviewCallsDTO.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(steps.calls())
                    .extracting(step -> step.kind() + " " + step.state())
                    .containsExactly("WORKFLOW SUCCEEDED", "AGENT SUCCEEDED");
        }
        assertThat(runtime.modelRequests()).isEqualTo(modelRequests + 2);
        var report = comparisons.report(act, ws, started.comparisonId());
        assertThat(report.models()).containsOnlyKeys(trials);
        assertThat(report.usage()).containsOnlyKeys(trials);
    }

    @Test
    void shouldCompareSavedWorkOnlyWhileThePrivateRepositoryListsTheReader(
            @Autowired RepositorySyncTargets targets,
            @Autowired SavedCases cases,
            @Autowired TrialComparisons comparisons,
            @Autowired SavedTrialInputs inputs) {
        var work = caseWork();
        long ws = work.workspace().getId();
        var reader = member(work, "case-admin", Membership.WorkspaceRole.ADMIN);
        long owner = claimAdmin(reader);
        var repository = Objects.requireNonNull(work.pull().getRepository());
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        repositories.saveAndFlush(repository);
        var monitor = monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                        ws, WorkspaceTestFixtures.sourceId(ws), repository.getNativeId())
                .orElseThrow();
        long provider = Objects.requireNonNull(repository.getProviderId());
        targets.recordRepositoryReaders(
                targets.beginReadersProof(ws, monitor.getId(), monitor.getNativeId(), provider),
                new ReaderListing.Listed(Set.of(reader.getNativeId())));

        var practice = wholeDiscussion(work, "discussion");
        var saved = saved(work, work.item(), practice, owner);
        assertThat(saved.reference()).isInstanceOfSatisfying(ProviderReference.Visible.class, reference -> {
            assertThat(reference.id()).isEqualTo(work.pull().getId().toString());
            assertThat(reference.origin().sourceKey()).isEqualTo(Long.toString(WorkspaceTestFixtures.sourceId(ws)));
        });
        var act = PersonActFixture.self(owner);
        assertThat(cases.list(act, ws, null, 10).content())
                .extracting(SavedCaseDTO::caseRef)
                .containsExactly(saved.caseRef());
        var version =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        var request = new ComparisonRequestDTO(saved.caseRef(), List.of(version));
        assertThat(comparisons.plan(act, ws, request).versions()).hasSize(1);
        var trials = comparisons.start(act, ws, UUID.randomUUID(), request).reviewIds();
        assertThat(trials).hasSize(1);
        var trial = trials.getFirst();
        assertThat(inputs.state(ws, trial)).isEqualTo(SavedTrialInputs.State.READY);
        assertThat(inputs.check(ws, trial)).isCloseTo(saved.expiresAt(), within(1, ChronoUnit.SECONDS));

        targets.recordRepositoryReaders(
                targets.beginReadersProof(ws, monitor.getId(), monitor.getNativeId(), provider),
                new ReaderListing.Listed(Set.of()));
        assertThat(cases.list(act, ws, null, 10).content()).isEmpty();
        assertThatThrownBy(() -> comparisons.start(act, ws, UUID.randomUUID(), request))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(inputs.state(ws, trial)).isEqualTo(SavedTrialInputs.State.PAUSED);
        assertThatThrownBy(() -> inputs.check(ws, trial))
                .as("a later attempt gets no copy")
                .isInstanceOf(ReviewSourceNotReadyException.class);
        jdbc.update("UPDATE review SET created_at=created_at - interval '15 minutes' WHERE id=?", trial);
        assertThat(inputs.state(ws, trial))
                .as("nobody can cancel it, so it ends")
                .isEqualTo(SavedTrialInputs.State.GONE);
    }

    @Test
    void shouldRefuseToSaveWhenRepositoryAccessIsUnconfirmed() {
        var work = caseWork();
        var admin = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL, public_observation_at=NULL WHERE workspace_id=?",
                work.workspace().getId());
        keep(work, work.item(), practice, admin)
                .expectStatus()
                .isEqualTo(422)
                .expectBody(JsonNode.class)
                .value(body -> assertThat(body.toString()).contains("review.refused.case-repository-unconfirmed"));
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldRefuseToSaveACaseForACapturedBoard() {
        var work = caseWork();
        var admin = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        long workspace = Objects.requireNonNull(work.workspace().getId());
        var board = itemWriter.upsert(new ItemRegistration(
                workspace, new ItemKind(ItemKind.CAPTURED_BOARD), BoardRows.board(workspace), null, null));

        keep(work, board, practice, admin)
                .expectStatus()
                .isEqualTo(422)
                .expectBody(JsonNode.class)
                .value(body -> assertThat(body.toString()).contains("review.refused.trial-kind-unreadable"));
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldEraseOnlyCasesOnTheRemovedItem(@Autowired @Qualifier("itemResultErasure") ItemErasure erasure) {
        var work = caseWork();
        var ws = work.workspace().getId();
        var practice = wholeDiscussion(work, "discussion");
        saved(work, work.item(), practice, caseAdmin(work));
        transactions.executeWithoutResult(status ->
                erasure.erase(ws, work.item().kind(), List.of(linkedIssue(work)), ItemErasure.Reason.REMOVED_HERE));
        assertThat(caseIds(work)).hasSize(1);
        transactions.executeWithoutResult(status ->
                erasure.erase(ws, work.item().kind(), List.of(work.pull().getId()), ItemErasure.Reason.REMOVED_HERE));
        assertThat(caseIds(work)).isEmpty();
    }

    private void restrict(User person) {
        jdbc.update("""
            INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)
            VALUES (?,?,?,'','ERASED')
            """, UUID.randomUUID(), person.getProviderId(), String.valueOf(person.getNativeId()));
    }

    @Test
    void shouldEndACaseWhenTheCommentWriterIsRemoved() {
        var work = caseWork();
        var writer = member(work, "removed-writer", Membership.WorkspaceRole.MEMBER);
        remark(work.pull(), writer, "A question", "2026-10-01T12:00:00Z");
        saved(work, work.item(), wholeDiscussion(work, "discussion"), caseAdmin(work));
        restrict(writer);
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldWaitForErasureBeforeReadingTheWork(@Autowired PersonDataCopyFence fence) throws Exception {
        var work = caseWork();
        var admin = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        var erasing =
                HeldTransaction.holdIn(transactions, jdbc, fence::holdForErasure, () -> restrict(work.developer()));
        var pending = CompletableFuture.supplyAsync(
                () -> keep(work, work.item(), practice, admin), Thread::startVirtualThread);
        erasing.commitAfter(
                pending,
                () -> assertThat(erasing.blockedStatements()).anyMatch(sql -> sql.contains("pg_advisory_lock_shared")));
        pending.get(30, TimeUnit.SECONDS).expectStatus().is4xxClientError().expectBody(Void.class);
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldRemoveCasesAndRefuseAnOverlappingSaveAtDisconnect(@Autowired ConnectionLifecycle lifecycle)
            throws Exception {
        var work = caseWork();
        long admin = caseAdmin(work);
        var practice = wholeDiscussion(work, "discussion");
        saved(work, work.item(), practice, admin);
        var source = connections
                .findActive(work.workspace().getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        var ending = HeldTransaction.holdIn(transactions, jdbc, () -> {
            assertThat(lifecycle.disconnect(
                            source,
                            ConnectionLifecycle.Cause.byAccount(
                                    "DISCONNECT",
                                    "ADMIN",
                                    null,
                                    UUID.randomUUID().toString(),
                                    null),
                            mock(ConnectionStrategy.class)))
                    .isTrue();
        });
        var pending = CompletableFuture.supplyAsync(
                () -> keep(work, work.item(), practice, admin), Thread::startVirtualThread);
        ending.commitAfter(pending, () -> assertThat(pending).isNotDone());
        pending.get(30, TimeUnit.SECONDS).expectStatus().is4xxClientError().expectBody(Void.class);
        assertThat(caseIds(work)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSerializeDisconnectAndErasureOfACommentWriterOnAnotherAdminsCompletedTrial(
            boolean disconnectFirst,
            @Autowired TrialComparisons comparisons,
            @Autowired ConnectionLifecycle lifecycle,
            @Autowired PersonDataCopyFence fence)
            throws Exception {
        var work = caseWork();
        long ws = work.workspace().getId();
        long owner = caseAdmin(work);
        var writer = member(work, "writer", Membership.WorkspaceRole.MEMBER);
        remark(work.pull(), writer, "Another person's words", "2026-10-01T12:00:00Z");
        var practice = wholeDiscussion(work, "discussion");
        var saved = saved(work, work.item(), practice, owner);
        var version =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        var act = PersonActFixture.self(owner);
        sandbox.prepare(() -> {});
        var trial = comparisons
                .start(act, ws, UUID.randomUUID(), new ComparisonRequestDTO(saved.caseRef(), List.of(version)))
                .reviewIds()
                .getFirst();
        runtime.settle(trial);
        assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE");
        assertNoResultAndNoFeedback(work, trial);
        var identity = new PersonIdentity(writer.getProviderId(), String.valueOf(writer.getNativeId()), null);
        long author = accountId(writer);
        var scope = new PersonScope(author, List.of(identity), List.of());
        var store = caseCopies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        var selection = Objects.requireNonNull(transactions.execute(status -> store.select(scope)));
        assertThat(selection.rows()).hasSize(1);
        var source = connections.findActive(ws, IntegrationKind.GITHUB).orElseThrow();
        Runnable erase = () -> {
            fence.holdForErasure();
            caseOwners.ofJob(author);
            store.erase(selection, scope);
        };
        Runnable disconnect = () -> assertThat(lifecycle.disconnect(
                        source,
                        ConnectionLifecycle.Cause.byAccount(
                                "DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                        mock(ConnectionStrategy.class)))
                .isTrue();
        Runnable first = disconnectFirst ? disconnect : erase;
        Runnable second = disconnectFirst ? erase : disconnect;
        var held = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForObject(
                        "SELECT id FROM review WHERE workspace_id=? AND id=? FOR UPDATE", UUID.class, ws, trial),
                first);
        var waiting = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> second.run()), Thread::startVirtualThread);
        held.commitAfter(waiting, () -> {
            assertThat(waiting).isNotDone();
            if (disconnectFirst)
                assertThat(held.blockedStatements()).anyMatch(sql -> sql.contains("calibration_reviews"));
        });
        waiting.get(30, TimeUnit.SECONDS);
        assertThat(caseIds(work)).isEmpty();
        assertThat(jdbc.queryForMap("SELECT saved_case_id FROM review WHERE workspace_id=? AND id=?", ws, trial))
                .containsEntry("saved_case_id", null);
    }

    @Test
    void shouldEraseACaseThatCopiedACommentByAnotherWriter() {
        var work = caseWork();
        long owner = caseAdmin(work);
        var author = member(work, "writer", Membership.WorkspaceRole.MEMBER);
        remark(work.pull(), author, "Another person's words", "2026-10-01T12:00:00Z");
        saved(work, work.item(), wholeDiscussion(work, "discussion"), owner);
        var identity = new PersonIdentity(author.getProviderId(), String.valueOf(author.getNativeId()), null);
        eraseCasesOf(owner, new PersonScope(null, List.of(identity), List.of()));
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldEndTheCaseWhenTheCommentWriterRefusesAi() {
        var work = caseWork();
        var author = member(work, "writer", Membership.WorkspaceRole.MEMBER);
        remark(work.pull(), author, "Another person's words", "2026-10-01T12:00:00Z");
        saved(work, work.item(), wholeDiscussion(work, "discussion"), caseAdmin(work));
        choose(author, AiChoice.NO_AI);
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
    }

    enum CaseContributor {
        PULL_REQUEST_AUTHOR,
        REVIEWER,
        LINKED_ISSUE_AUTHOR
    }

    @ParameterizedTest
    @EnumSource(CaseContributor.class)
    void shouldEraseARealCaptureForEachContributorAlone(CaseContributor role) {
        var work = caseWork();
        var owner = caseAdmin(work);
        var pull = work.pull();
        var reviewer = member(work, "reviewer", Membership.WorkspaceRole.MEMBER);
        var writer = member(work, "issue-maker", Membership.WorkspaceRole.MEMBER);
        jdbc.update("UPDATE issue SET author_id=? WHERE id=?", writer.getId(), linkedIssue(work));
        jdbc.update(
                """
            INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,submitted_at,state,is_dismissed,body)
            VALUES (?,?,?,?,now(),'APPROVED',false,'It reads well.')
            """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                pull.getProviderId(),
                pull.getId(),
                reviewer.getId());
        var practice = practice(
                work.workspace(),
                "decision-and-issue",
                AboutRole.AUTHOR,
                List.of(read("scm.pull-request.core"), read("scm.review-threads"), read("scm.linked-work-items")));
        var kept = saved(work, work.item(), practice, owner);
        assertThat(caseIds(work)).containsExactly(kept.caseRef());
        var person = switch (role) {
            case PULL_REQUEST_AUTHOR -> work.developer();
            case REVIEWER -> reviewer;
            case LINKED_ISSUE_AUTHOR -> writer;
        };
        var identity = new PersonIdentity(person.getProviderId(), String.valueOf(person.getNativeId()), null);
        eraseCasesOf(owner, new PersonScope(null, List.of(identity), List.of()));
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldSelectACapturedRoleWithoutMatchingAnyOtherCopyKey(@Autowired JsonMapper json) {
        var work = caseWork();
        var owner = caseAdmin(work);
        saved(work, work.item(), wholeDiscussion(work, "discussion"), owner);
        var author = work.developer();
        var identity = new PersonIdentity(author.getProviderId(), String.valueOf(author.getNativeId()), null);
        var selected = jdbc.queryForList(
                """
            SELECT id FROM public.person_calibration_captures(NULL,'[]'::jsonb,'{}'::bigint[],CAST(? AS jsonb))
            WHERE workspace_id=?
            """,
                UUID.class,
                json.writeValueAsString(List.of(identity)),
                work.workspace().getId());
        assertThat(selected).hasSize(1);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("""
            SELECT id FROM calibration_capture WHERE workspace_id=? AND account_id=?
            """, UUID.class, work.workspace().getId(), owner))
                .containsExactlyElementsOf(selected);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndACaseWhenItsInlineCommentOrDecisionGoes(
            boolean inline, @Autowired @Qualifier("scmDiscussionEntries") DiscussionEntries entries) {
        var work = caseWork();
        var pull = work.pull();
        var reviewer = member(work, "reviewer", Membership.WorkspaceRole.MEMBER);
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var decision = Objects.requireNonNull(
                jdbc.queryForObject("""
            INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,submitted_at,state,is_dismissed,body)
            VALUES (?,?,?,?,now(),'APPROVED',false,'') RETURNING id
            """, Long.class, nativeId, pull.getProviderId(), pull.getId(), reviewer.getId()));
        // The general comment and decision have the same provider ID in two different tables.
        jdbc.update("UPDATE issue_comment SET native_id=? WHERE issue_id=?", nativeId, pull.getId());
        if (inline) {
            var thread = Objects.requireNonNull(
                    jdbc.queryForObject("""
                INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id)
                VALUES (?,?,?) RETURNING id
                """, Long.class, nativeId, pull.getProviderId(), pull.getId()));
            jdbc.update(
                    """
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,
                    thread_id,author_id,created_at,line,original_line,path,body,html_url)
                VALUES (?,?,?,?,?,?,now(),1,1,'file.java','Comment',?)
                """,
                    nativeId,
                    pull.getProviderId(),
                    pull.getId(),
                    decision,
                    thread,
                    reviewer.getId(),
                    pull.getHtmlUrl() + "#inline");
            // A previous erasure can leave a row with no words. It must not end the new case.
            jdbc.update(
                    """
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,
                    thread_id,author_id,created_at,line,original_line,path,body,html_url)
                VALUES (?,?,?,?,?,?,now(),2,2,'file.java',NULL,?)
                """,
                    ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                    pull.getProviderId(),
                    pull.getId(),
                    decision,
                    thread,
                    reviewer.getId(),
                    pull.getHtmlUrl() + "#empty");
        }
        var practice = practice(
                work.workspace(),
                "comments",
                AboutRole.AUTHOR,
                List.of(
                        read("scm.pull-request.core"),
                        read("scm.general-review-comments"),
                        read("scm.pull-request.comments"),
                        read("scm.review-threads")));
        var kept = saved(work, work.item(), practice, caseAdmin(work));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).containsExactly(kept.caseRef());
        var review = itemWriter.upsert(new ItemRegistration(
                work.workspace().getId(),
                ScmItemEvents.PULL_REQUEST_REVIEW,
                decision,
                work.item().itemId(),
                null));
        var comment = new Entry(Kind.ISSUE_COMMENT, nativeId);
        var approval = new Entry(Kind.REVIEW_DECISION, nativeId);
        var line = new Entry(Kind.INLINE_COMMENT, nativeId);
        var requested = Set.of(comment, approval, line);
        assertThat(entries.present(review, requested)).isEqualTo(inline ? requested : Set.of(comment, approval));
        if (inline) {
            jdbc.update(
                    "UPDATE pull_request_review_comment SET body='Edited words' WHERE review_id=? AND body IS NOT NULL",
                    decision);
            ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
            caseRetention.purge();
            assertThat(caseIds(work)).containsExactly(kept.caseRef());
            jdbc.update(
                    "UPDATE pull_request_review_comment SET body='' WHERE review_id=? AND body IS NOT NULL", decision);
        } else jdbc.update("DELETE FROM pull_request_review WHERE id=?", decision);
        assertThat(entries.present(work.item(), requested))
                .isEqualTo(inline ? Set.of(comment, approval) : Set.of(comment));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldIgnoreAnotherItemsCommentAndAnIssueOnlyAnotherWorkspaceMonitors(
            @Autowired @Qualifier("scmDiscussionEntries") DiscussionEntries entries) {
        var work = caseWork();
        var other = caseWork();
        var ownIssue = new Entry(Kind.LINKED_ISSUE, linkedIssue(work));
        var otherIssue = new Entry(Kind.LINKED_ISSUE, linkedIssue(other));
        var otherComment = new Entry(
                Kind.ISSUE_COMMENT,
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT native_id FROM issue_comment WHERE issue_id=?",
                        Long.class,
                        other.pull().getId())));
        var requested = Set.of(ownIssue, otherIssue, otherComment);
        jdbc.update("UPDATE issue SET body=NULL WHERE id=?", ownIssue.id());
        assertThat(entries.present(work.item(), requested)).containsExactly(ownIssue);
        assertThat(entries.present(other.item(), requested)).containsExactlyInAnyOrder(otherIssue, otherComment);
        jdbc.update("UPDATE issue SET deleted_at=now() WHERE id=?", ownIssue.id());
        assertThat(entries.present(work.item(), requested)).isEmpty();
    }

    @Test
    void shouldEndBothOwnersCasesOnCommentRemovalAndKeepTheOtherItem() {
        var work = caseWork();
        var practice = wholeDiscussion(work, "discussion");
        saved(work, work.item(), practice, caseAdmin(work));
        saved(work, work.item(), practice, caseAdmin(work));
        var other = caseWork();
        var kept = saved(other, other.item(), wholeDiscussion(other, "discussion"), caseAdmin(other));
        jdbc.update(
                "UPDATE issue_comment SET body='Edited' WHERE issue_id=?",
                work.pull().getId());
        remark(work.pull(), work.developer(), "A later remark", "2026-10-01T12:00:00Z");
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).hasSize(2);
        jdbc.update(
                "DELETE FROM issue_comment WHERE issue_id=? AND body='Edited'",
                work.pull().getId());
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
        assertThat(caseIds(other)).containsExactly(kept.caseRef());
    }

    private long linkedIssue(Work work) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM issue WHERE repository_id=? AND number=31",
                Long.class,
                work.pull().requireRepository().getId()));
    }

    @Test
    void shouldKeepTheDeclaredGapAndEndTheCaseWhenItsLinkedIssueGoes() {
        var work = caseWork();
        var practice = practice(
                work.workspace(),
                "linked",
                AboutRole.AUTHOR,
                List.of(read("scm.pull-request.core"), read("scm.linked-work-items")));
        var kept = saved(work, work.item(), practice, caseAdmin(work));
        assertThat(kept.limitations()).contains("LINKED_WORK_NOT_PROVEN_COMPLETE");
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).containsExactly(kept.caseRef());
        jdbc.update("UPDATE issue SET deleted_at=now() WHERE id=?", linkedIssue(work));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
    }

    @Test
    void shouldEndTheSavedIssuePullRequestAndReviewOnProviderDeletion() {
        var work = caseWork();
        var ws = work.workspace().getId();
        long admin = caseAdmin(work);
        long pull = work.pull().getId();
        long issueId = linkedIssue(work);
        var issue = itemWriter.upsert(new ItemRegistration(
                ws, ScmItemEvents.ISSUE, issueId, work.item().parentId(), null));
        var reviewId = Objects.requireNonNull(jdbc.queryForObject(
                """
            INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,submitted_at,state,is_dismissed,body,commit_id)
            VALUES (?,?,?,?,now(),'COMMENTED',false,'It reads well.',?) RETURNING id
            """,
                Long.class,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                work.pull().getProviderId(),
                pull,
                member(work, "reviewer", Membership.WorkspaceRole.MEMBER).getId(),
                work.pull().getHeadRefOid()));
        var review = itemWriter.upsert(new ItemRegistration(
                ws, ScmItemEvents.PULL_REQUEST_REVIEW, reviewId, work.item().itemId(), null));
        var issuePractice = practiceVersions.create(new PracticeVersionService.NewPractice(
                ws,
                "issue",
                issue.kind(),
                DefinitionTestFixtures.definition(issue.kind(), "Read the issue", "Describe the issue.", null),
                null,
                0,
                null));
        var base = DefinitionTestFixtures.definition(review.kind(), "Read the review", "Describe the review.", null);
        var reviewPractice = practiceVersions.create(new PracticeVersionService.NewPractice(
                ws,
                "review",
                review.kind(),
                new PracticeDefinition(
                        base.name(),
                        new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED), Map.of()),
                        null,
                        AboutRole.REVIEWER,
                        base.reads(),
                        base.reviewedBy(),
                        base.criteria(),
                        base.script(),
                        base.scan(),
                        base.lineNotes(),
                        base.guidance()),
                null,
                0,
                null));
        var first = saved(work, issue, issuePractice, admin);
        var second = saved(work, work.item(), wholeDiscussion(work, "discussion"), admin);
        var third = saved(work, review, reviewPractice, admin);
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).containsExactlyInAnyOrder(first.caseRef(), second.caseRef(), third.caseRef());
        var event = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                ws,
                null,
                DataSource.WEBHOOK,
                "deleted",
                UUID.randomUUID().toString(),
                IdentityProviderType.GITHUB,
                null);
        transactions.executeWithoutResult(
                status -> publisher.publishEvent(new ScmDomainEvent.IssueDeleted(issueId, event)));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).containsExactlyInAnyOrder(second.caseRef(), third.caseRef());
        transactions.executeWithoutResult(
                status -> publisher.publishEvent(new ScmDomainEvent.ReviewDeleted(reviewId, pull, event)));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).containsExactly(second.caseRef());
        transactions.executeWithoutResult(
                status -> publisher.publishEvent(new ScmDomainEvent.PullRequestDeleted(pull, event)));
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(caseIds(work)).isEmpty();
    }

    private WebTestClient.ResponseSpec readTrial(Work work, UUID trial, long account) {
        return client.get()
                .uri(
                        "/workspaces/{slug}/practice-trials/{trial}",
                        work.workspace().getWorkspaceSlug(),
                        trial)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account))
                .exchange();
    }

    /**
     * An admin turns practices off while the review runs, and on again later. The review ends with that reason, and the
     * work does not count as reviewed: the next event reviews it, and so does the next request, also while the item's
     * cooldown would hold back another one.
     */
    @ParameterizedTest
    @EnumSource(Asked.class)
    void shouldReviewTheSameWorkAgainWhenPracticesWereOffDuringItsReviewAndAreOnAgain(Asked next) {
        var work = work(IdentityProviderType.GITHUB);
        long workspace = work.workspace().getId();
        var practice = practice(work.workspace(), Reads.THE_WORK);
        jdbc.update(
                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                accountId(work.developer()));
        sandbox.prepare(() -> jdbc.update("UPDATE workspace SET practices_enabled = false WHERE id = ?", workspace));

        UUID stopped = requested(work, practice);
        runtime.settle(stopped);

        assertThat(reviewRow(stopped))
                .containsEntry("status", "CANCELLED")
                .containsEntry("stop_reason", "PRACTICES_DISABLED");
        assertThat(membership(stopped, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "NOT_RUN");
        assertThat(practicesWithResults(work, stopped)).isEmpty();

        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", workspace);
        sandbox.prepare(() -> {});
        assertThat(requestPolicy.refusal(
                        WorkspacePortFixtures.reviewWorkspace(
                                workspaces.findById(workspace).orElseThrow()),
                        work.item().itemId(),
                        accountId(work.developer())))
                .as("a review that practices off ended starts no cooldown")
                .isEmpty();
        UUID again = next == Asked.BY_EVENT
                ? opened(work.workspace(), work.item(), work.pull(), IdentityProviderType.GITHUB, work.developer())
                : requested(work, practice);
        runtime.settle(again);

        assertThat(reviewRow(again)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(membership(again, practice)).containsEntry("state", "JUDGED");
        assertThat(practicesWithResults(work, again)).containsExactly(practice.getId());
    }

    private Map<String, @Nullable Object> reviewRow(UUID reviewId) {
        return jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE id = ?", reviewId);
    }

    private Map<String, @Nullable Object> membership(UUID reviewId, Practice practice) {
        return jdbc.queryForMap(
                "SELECT state, reason FROM review_item WHERE review_id = ? AND practice_id = ?",
                reviewId,
                practice.getId());
    }

    private long runs(Work work) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE workspace_id = ?",
                Long.class,
                work.workspace().getId()));
    }

    /** A practice that requires the whole discussion, on work whose mirror has not read it whole. */
    private Practice wholeDiscussion(Work work) {
        discussionReadWhole(work, false);
        return wholeDiscussion(work, "reads-the-whole-discussion");
    }

    private Practice wholeDiscussion(Work work, String slug) {
        return practice(
                work.workspace(),
                slug,
                AboutRole.AUTHOR,
                List.of(
                        read("scm.pull-request.core"),
                        new PracticeReadSource(new SourceKind("scm.general-review-comments"), ReadNeed.COMPLETE)));
    }

    private void discussionReadWhole(Work work, boolean whole) {
        jdbc.update(
                "UPDATE issue SET discussion_read_whole = ? WHERE id = ?",
                whole,
                work.pull().getId());
    }

    /** The crashed attempt's lease expires, and the reaper queues its run again, due at once. */
    private void expireLease(String runId) {
        jdbc.update(
                "UPDATE agent_run SET leased_until = clock_timestamp() - interval '1 second' WHERE id = ?::uuid",
                runId);
        reaper.reap();
        jdbc.update(
                "UPDATE agent_run SET available_at = clock_timestamp() - interval '1 second'"
                        + " WHERE id = ?::uuid AND state = 'QUEUED'",
                runId);
    }

    /** The next claim writes feedback without opening another practice. */
    private void assertFinishedWithoutAnotherMeasurement(UUID reviewId, Work work) {
        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state || '/' || coalesce(stop_reason, '') FROM agent_run"
                                + " WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as(sandbox.calls.toString())
                .containsExactly("REVIEW/ENDED/COMPLETED");
        assertThat(sandbox.calls).anySatisfy(call -> assertThat(call.path()).isEqualTo("feedback"));
        assertThat(sandbox.calls)
                .filteredOn(call -> call.path().equals("completions"))
                .hasSize(1);
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, reviewId))
                .containsExactly("MET");
        assertThat(jdbc.queryForMap(
                        "SELECT j.status AS job, j.error_message, r.attempt AS spent FROM review_job j"
                                + " JOIN agent_run r ON r.workspace_id = j.workspace_id AND r.kind = 'REVIEW'"
                                + " WHERE j.review_id = ?",
                        reviewId))
                .as("the saved answer means its attempt spends no retry")
                .containsEntry("job", "COMPLETED")
                .containsEntry("error_message", null)
                .containsEntry("spent", 0);
    }

    private static PracticeReadSource read(String source) {
        return new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED);
    }

    private Reviewed review(IdentityProviderType type, Asked asked, Between between) {
        return review(type, asked, between, Reads.THE_WORK);
    }

    /** A pull request by its developer, in a workspace that reviews it with the stub model. */
    private record Work(Workspace workspace, ItemRef item, PullRequest pull, User developer) {}

    private Work work(IdentityProviderType type) {
        var provider = type == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider();
        return work(provider, false);
    }

    private Work workWithCurrentAccess(IdentityProvider provider) {
        var work = work(provider, true);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                work.workspace().getId(),
                work.item().connectionId());
        return work;
    }

    private Work work(IdentityProvider provider, boolean deliver) {
        User persisted = persistUser("review-end-to-end-" + UUID.randomUUID());
        persisted.setProviderId(Objects.requireNonNull(provider.getId()));
        User developer = users.saveAndFlush(persisted);
        Workspace workspace = workspace(developer, provider, deliver);
        Repository repository = repository(workspace, provider);
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        PullRequest pull = pullRequest(repository, developer);
        ItemRef holder = itemWriter.importRoot(
                new ItemRegistration(workspace.getId(), new ItemKind("scm.repository"), repository.getId(), null, null),
                monitor.getConnectionId());
        ItemRef item = itemWriter.upsert(new ItemRegistration(
                workspace.getId(), new ItemKind("scm.pull_request"), pull.getId(), holder.itemId(), null));
        return new Work(workspace, item, pull, developer);
    }

    private Reviewed review(IdentityProviderType type, Asked asked, Between between, Reads reads) {
        var work = work(type);
        Workspace workspace = work.workspace();
        ItemRef item = work.item();
        PullRequest pull = work.pull();
        User developer = work.developer();
        Practice practice = practice(workspace, reads);
        // A review can start while the discussion sync still runs: the mirror has not read the whole discussion yet.
        if (between == Between.THE_DISCUSSION_SYNC_FINISHES)
            jdbc.update("UPDATE issue SET discussion_read_whole=FALSE WHERE id=?", pull.getId());
        sandbox.prepare(() -> {
            switch (between) {
                case NOTHING -> {}
                // The sync finishes and finds nothing new: the work did not change.
                case THE_DISCUSSION_SYNC_FINISHES ->
                    jdbc.update("UPDATE issue SET discussion_read_whole=TRUE WHERE id=?", pull.getId());
                case THE_SYNC_READS_THE_HEAD_STATUS ->
                    jdbc.update(
                            "UPDATE issue SET merge_state_status='CLEAN', head_check_state=?, head_check_sha=?"
                                    + " WHERE id=?",
                            type == IdentityProviderType.GITHUB ? "NONE" : "NO_PIPELINE",
                            pull.getHeadRefOid(),
                            pull.getId());
                case A_REMARK_ARRIVES -> remark(pull, developer, "A later remark", "2026-10-01T12:00:00Z");
                case A_REVIEW_COMMAND_ARRIVES -> remark(pull, developer, "/hephaestus review", "2026-10-01T12:00:00Z");
                case A_COMMENT_WITH_A_REVIEW_COMMAND_ARRIVES ->
                    remark(pull, developer, "/hephaestus review please", "2026-10-01T12:00:00Z");
                case A_COMMIT_IS_PUSHED ->
                    jdbc.update("UPDATE issue SET head_ref_oid=? WHERE id=?", "c".repeat(40), pull.getId());
            }
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId =
                asked == Asked.BY_EVENT ? opened(workspace, item, pull, type, developer) : requested(work, practice);
        runtime.settle(reviewId);
        return new Reviewed(
                jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE id = ?", reviewId),
                jdbc.queryForMap(
                        "SELECT status, reason, level FROM review_practice WHERE review_id = ? AND practice_id = ?",
                        reviewId,
                        practice.getId()),
                jdbc.queryForList(
                        "SELECT outcome FROM result WHERE review_id = ? AND practice_id = ?",
                        String.class,
                        reviewId,
                        practice.getId()),
                List.copyOf(freshness
                        .currentness(
                                workspace.getId(),
                                jdbc.query(
                                        "SELECT id FROM result WHERE review_id = ? AND practice_id = ? AND ended_at IS NULL",
                                        (row, index) -> new ResultFreshness.Claim(
                                                row.getObject("id", UUID.class),
                                                workspace.getId(),
                                                reviewId,
                                                practice.getId(),
                                                item.itemId(),
                                                null),
                                        reviewId,
                                        practice.getId()))
                        .values()),
                runtime.modelRequests() - providerRequests,
                sandbox.calls.toString());
    }

    private UUID requested(Work work, Practice... practices) {
        return requestedBy(work.developer(), work, practices);
    }

    private UUID requestedBy(User requester, Work work, Practice... practices) {
        return requestedBy(requester, work, null, practices);
    }

    private UUID requestedBy(
            User requester, Work work, ReviewRequest.@Nullable CommentAnswer commentAnswer, Practice... practices) {
        var pinned = itemSources.stream()
                .filter(source -> source.supports(work.item()))
                .findFirst()
                .orElseThrow()
                .pin(work.item(), null);
        return reviews.request(new ReviewRequest(
                work.workspace().getId(),
                work.item().itemId(),
                ReviewKind.ITEM,
                pinned.version(),
                ReviewOrigin.REQUEST,
                null,
                accountId(requester),
                null,
                null,
                null,
                null,
                Arrays.stream(practices).map(Practice::getId).toList(),
                Set.of(),
                Set.of(),
                commentAnswer,
                null,
                null,
                null,
                null));
    }

    /**
     * The provider reports the pull request as opened. Its occasion keeps the work as the webhook stored it, and the
     * occasion's review follows at once: the test profile has no quiet window.
     */
    private UUID opened(Workspace workspace, ItemRef item, PullRequest pull, IdentityProviderType type, User author) {
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                workspace.getId(),
                null,
                DataSource.WEBHOOK,
                "opened",
                UUID.randomUUID().toString(),
                type,
                author.getId());
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(
                new ScmDomainEvent.PullRequestCreated(ScmEventPayload.PullRequestData.from(pull), context)));
        try {
            return await().atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(100))
                    .until(
                            () -> jdbc
                                    .queryForList(
                                            "SELECT r.id FROM review r JOIN item_event e ON e.workspace_id=r.workspace_id"
                                                    + " AND e.id=r.event_id"
                                                    + " WHERE r.workspace_id=? AND r.item_id=?"
                                                    + " AND e.evidence->'record' IS NOT NULL",
                                            UUID.class,
                                            workspace.getId(),
                                            item.itemId())
                                    .stream()
                                    .findFirst()
                                    .orElse(null),
                            reviewId -> reviewId != null);
        } catch (ConditionTimeoutException timeout) {
            throw new AssertionError(
                    "The occasion did not start a review: "
                            + PostgreSQLTestContainer.ownerJdbc()
                                    .queryForList(
                                            "SELECT e.name,q.state,q.reason,e.evidence->>'unretained' AS unretained FROM item_event e LEFT JOIN review_occasion q USING(id,workspace_id,item_id)"
                                                    + " WHERE workspace_id=? AND item_id=?",
                                            workspace.getId(),
                                            item.itemId()),
                    timeout);
        }
    }

    private Workspace workspace(User developer, IdentityProvider provider, boolean deliver) {
        String slug = "review-end-to-end-" + System.nanoTime();
        Workspace workspace = createWorkspace(
                slug, "Review end to end", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureAdminMembership(workspace);
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        if (deliver) {
            boolean onGitHub = provider.getType() == IdentityProviderType.GITHUB;
            ConnectionConfig config =
                    onGitHub ? new GitHubPatConfig(null) : new GitLabConfig(provider.getServerUrl(), 42L, null);
            var connection = new Connection(
                    workspace.getId(), onGitHub ? IntegrationKind.GITHUB : IntegrationKind.GITLAB, config);
            connection.setCredentials(new BearerToken("test-review-post-" + slug, null), credentials);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            connections.saveAndFlush(connection);
            PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        } else {
            connectActivitySource(workspace, provider);
        }
        runtime.bindReviewModel(workspace);
        return workspace;
    }

    private Repository repository(Workspace workspace, IdentityProvider provider) {
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("quiet");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/quiet");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + workspace.getAccountLogin() + "/quiet");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        return repositories.saveAndFlush(repository);
    }

    private PullRequest pullRequest(Repository repository, User author) {
        return pullRequest(repository, author, 31);
    }

    private PullRequest pullRequest(Repository repository, User author, int issueNumber) {
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNumber(issueNumber);
        issue.setTitle("A linked issue");
        issue.setBody("What the change resolves.");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(author);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/" + issueNumber);
        issue.setCreatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue.setUpdatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue = issues.saveAndFlush(issue);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(issueNumber + 1);
        pull.setTitle("A quiet change");
        pull.setBody("Nothing happens on this pull request after its review starts.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + (issueNumber + 1));
        pull.setCreatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setUpdatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setHeadRefOid("e".repeat(40));
        pull.setBaseRefOid("f".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull.replaceClosingIssues(Set.of(issue));
        pull = pulls.saveAndFlush(pull);
        remark(pull, author, "A general remark", "2026-10-01T11:00:00Z");
        return pull;
    }

    private long remark(PullRequest pull, User author, String body, String at) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,?,?,'MEMBER',?,?)
                """,
                nativeId,
                pull.getProviderId(),
                pull.getId(),
                body,
                pull.getHtmlUrl() + "#" + UUID.randomUUID(),
                Timestamp.from(Instant.parse(at)),
                author.getId());
        return nativeId;
    }

    private Practice practice(Workspace workspace, Reads reads) {
        return practice(
                workspace,
                "states-its-change",
                AboutRole.AUTHOR,
                reads == Reads.NOT_THE_RECORD
                        ? List.of(
                                new PracticeReadSource(
                                        new SourceKind("scm.general-review-comments"), ReadNeed.REQUIRED),
                                new PracticeReadSource(new SourceKind("scm.pull-request.diff"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.OPTIONAL))
                        : List.of(
                                new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                                new PracticeReadSource(
                                        new SourceKind("scm.general-review-comments"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.review-threads"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.linked-work-items"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(PullRequestChecksRecord.KIND, ReadNeed.OPTIONAL)));
    }

    private Practice practice(
            Workspace workspace, String slug, @Nullable AboutRole about, List<PracticeReadSource> reads) {
        return practice(workspace, slug, about, reads, null);
    }

    private Practice practice(
            Workspace workspace,
            String slug,
            @Nullable AboutRole about,
            List<PracticeReadSource> reads,
            @Nullable AppliesWhen appliesWhen) {
        var kind = new ItemKind("scm.pull_request");
        var base = DefinitionTestFixtures.definition(
                kind, "States its change", "# The title states the change\n\nThe title names what changes.", null);
        var definition = new PracticeDefinition(
                base.name(),
                base.reviewOn(),
                appliesWhen,
                about,
                new PracticeReads(reads),
                base.reviewedBy(),
                base.criteria(),
                base.script(),
                base.scan(),
                base.lineNotes(),
                base.guidance());
        Practice practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, kind, definition, null, 0, null));
        practice.setFeedbackMode(FeedbackMode.OFF);
        return practices.saveAndFlush(practice);
    }
}
