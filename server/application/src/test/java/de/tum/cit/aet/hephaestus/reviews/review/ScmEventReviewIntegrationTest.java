package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.integrations.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumerProperties;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPublicationContext;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkflowFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendTransactions;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewModelBindingsAdapter;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewEventHistory;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventView.Stop;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentEventHandler;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor.SyncNoteData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteEventHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventMaintenance;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmOccasionEvidence;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRetainedOccasionEvidence;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemActions;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ScmEventReviewIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    @Autowired
    GitHubIssueCommentProcessor gitHubCommandComments;

    @Autowired
    GitLabIssueCommentProcessor gitLabCommandComments;

    @Autowired
    GitLabPullRequestReviewCommentProcessor gitLabDiffComments;

    @Autowired
    GitLabPullRequestReviewThreadProcessor gitLabThreads;

    @Autowired
    SharedEventRecorder applicationEvents;

    @Autowired
    ItemEventPersonDataCatalog itemEventCatalog;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    ReplaceToken tokenReplacement;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    RepositoryToMonitorRepository monitors;

    @Autowired
    RepositoryRepository repositories;

    @Autowired
    UserRepository users;

    /** Counts down when a delivery first loses a lock to another write and is retried. */
    private final CountDownLatch lockContention = new CountDownLatch(1);

    /**
     * Retries a delivery that lost a lock to another write, as the provider event inbox does without spending an
     * attempt ({@code ProviderEventConsumer}). A direct delivery bypasses the inbox, so it needs the same rule.
     */
    private final RetryTemplate contentionRetries = contentionRetries();

    @Autowired
    PullRequestRepository pulls;

    @Autowired
    HeadCheckRunsRecorder checkRuns;

    @Autowired
    PullRequestReviewRepository providerReviews;

    @Autowired
    AccountRepository accounts;

    @Autowired
    IdentityRepository identities;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ItemIndexService writer;

    @Autowired
    ScmItemService source;

    @Autowired
    ScmRetainedOccasionEvidence occasionEvidence;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ItemEventRepository events;

    @Autowired
    ReviewAssignmentQuery assignmentQuery;

    @Autowired
    ReviewMemberAiPolicy memberAi;

    @Autowired
    ReviewJobAssignments jobAssignments;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReviewService service;

    @Autowired
    ReviewMethodVerifier reviewMethods;

    @Autowired
    ReviewClosure closure;

    @Autowired
    ReviewRequestService requests;

    @Autowired
    ItemActions actions;

    @Autowired
    WebTestClient http;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    ApplicationContext context;

    @Autowired
    ReviewStart starts;

    @Autowired
    GitLabMergeRequestReadiness mergeRequestReadiness;

    @Autowired
    ScriptedGitLabNotes scriptedGitLab;

    @Autowired
    GitLabMergeRequestReadinessReader readinessReader;

    @Autowired
    GitHubPullRequestProcessor pullRequestProcessor;

    @Autowired
    IssueRepository issueRows;

    @Autowired
    ReviewIntegrationData resultData;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultStore resultStore;

    @Autowired
    ResultRepository resultRows;

    @Autowired
    ItemRepository itemRows;

    @Autowired
    PracticeRepository practices;

    @Autowired
    WorkflowFeedbackStore feedbackStore;

    @Autowired
    FeedbackPublicationContext publication;

    @Autowired
    FeedbackSendTransactions delivery;

    @Autowired
    FeedbackRepository feedbackRows;

    @Autowired
    FeedbackCopyRepository copyRows;

    @Autowired
    FeedbackSendQueue sendQueue;

    @Autowired
    ReviewOccasionPass reaper;

    @Autowired
    ReviewWakes wakes;

    @Autowired
    ReviewOccasions decisions;

    @Autowired
    ItemEventMaintenance maintenance;

    @Autowired
    OwnerScope occasionOwners;

    @Autowired
    ReviewOccasionRepository occasions;

    @Autowired
    ItemEventLedgerProperties ledger;

    @Autowired
    ItemEventService itemEvents;

    @Autowired
    ReviewItemRepository memberships;

    @Autowired
    ReviewSnapshotQuery snapshots;

    @Autowired
    Clock clock;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        when(models.models(anyLong(), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    @AfterEach
    void restoreInstanceDeliveryBrake() {
        SilentModeRows.turnOn(jdbc);
    }

    @Test
    void shouldReadRetainedRoleFactsWithTheApplicationMapper() {
        var human = mapper.readValue("""
                {"role":"AUTHOR","identity":{"providerId":1,"subject":"42","teamId":null},"human":true}
                """, RoleHolder.class);
        var unknown = mapper.readValue("""
                {"role":"AUTHOR","identity":{"providerId":1,"subject":"43","teamId":null},"human":false}
                """, RoleHolder.class);

        assertThat(human.human()).isTrue();
        assertThat(human.bot()).isFalse();
        assertThat(unknown.human()).isFalse();
        assertThat(unknown.bot()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,false,BOT_AUTHOR", "GITLAB,false,BOT_AUTHOR",
        "GITHUB,true,BOT_REVIEWER", "GITLAB,true,BOT_REVIEWER"
    })
    void shouldStartNoReviewOfWorkByAConfirmedBot(
            IdentityProviderType provider, boolean submittedReview, ReviewRequestReason reason) {
        var prepared = prepare(provider, submittedReview);
        roleHolderBecomes(prepared, User.Type.BOT);
        long workspace = prepared.item().workspaceId();

        publish(prepared);
        var event = event(prepared);
        assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(event.getReason()).isEqualTo(reason);
        // A permanent stop is recorded, so its durable listener completes the publication instead of retrying it.
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(jdbc.queryForList(
                                "SELECT status FROM event_publication WHERE event_type=?"
                                        + " AND serialized_event::jsonb->>'eventId'=? AND completion_date IS NULL",
                                String.class,
                                ItemEventRecorded.class.getName(),
                                event.getId().toString()))
                        .isEmpty());
        var refusal = catchThrowableOfType(
                ReviewRequestRejected.class,
                () -> service.request(request(prepared)
                        .origin(ReviewOrigin.REQUEST)
                        .requestedById(memberAccount(workspace))
                        .build()));

        assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
        assertThat(refusal.eventReason()).isEqualTo(reason);
        assertThat(refusal.getBody().getDetail()).isEqualTo("Hephaestus does not review work by bots.");
        assertThat(refusal.getBody().getProperties()).containsEntry("label", ReviewRefusal.BOT_WORK.label());
        assertThat(actionsForAnAdmin(prepared))
                .containsExactly(new ItemActions.ItemAction(
                        "REQUEST_REVIEW", false, ReviewRefusal.BOT_WORK.label().text()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITLAB,false", "GITHUB,true", "GITLAB,true"})
    void shouldRecordAnUnavailableRoleWithoutCallingAnOrganizationABot(
            IdentityProviderType provider, boolean submittedReview) {
        var prepared = prepare(provider, submittedReview);
        roleHolderBecomes(prepared, User.Type.ORGANIZATION);
        long workspace = prepared.item().workspaceId();
        var id = service.request(request(prepared)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(memberAccount(workspace))
                .build());

        assertThat(reviews.findById(id).orElseThrow()).satisfies(review -> {
            assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
            assertThat(review.getStopReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED);
        });
        assertThat(jdbc.queryForObject(
                        "SELECT state||':'||reason FROM review_item WHERE review_id=?", String.class, id))
                .isEqualTo("WITHHELD:ROLE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id=?", Long.class, id))
                .isZero();
        when(runtime.usage(workspace, id))
                .thenReturn(new ReviewUsageSnapshot(BigDecimal.ZERO, true, 0, 0, 0, List.of()));
        http.get()
                .uri(
                        "/workspaces/{slug}/practices/reviews/{id}",
                        workspaces.findById(workspace).orElseThrow().getWorkspaceSlug(),
                        id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + memberAccount(workspace)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].reason")
                .isEqualTo("ROLE_UNAVAILABLE");
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStartNoReviewWhenABotWroteTheWorkAndNoOneHoldsTheOtherRole(IdentityProviderType provider) {
        var prepared = prepare(provider, false);
        practiceAbout(prepared, "about-its-assignee", AboutRole.ASSIGNEE);
        roleHolderBecomes(prepared, User.Type.BOT);

        publish(prepared);

        var event = event(prepared);
        assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(event.getReason()).isEqualTo(ReviewRequestReason.BOT_AUTHOR);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=?",
                        Long.class,
                        prepared.item().workspaceId()))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStartNoReviewOfWorkByAPersonOutsideTheReviewScope(IdentityProviderType provider) {
        var prepared = prepare(provider, false);
        long workspace = prepared.item().workspaceId();
        ReviewSettingsFixtures.select(workspace, ReviewScopeMode.ALL, ReviewScopeMode.SELECTED);

        publish(prepared);
        var event = event(prepared);
        assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(event.getReason()).isEqualTo(ReviewRequestReason.OUT_OF_REVIEW_SCOPE);
        var refusal = catchThrowableOfType(
                ReviewRequestRejected.class,
                () -> service.request(request(prepared)
                        .origin(ReviewOrigin.REQUEST)
                        .requestedById(memberAccount(workspace))
                        .build()));

        assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.OUT_OF_REVIEW_SCOPE);
        assertThat(refusal.getBody().getDetail())
                .isEqualTo("This work or this person is outside the workspace’s review scope.");
        assertThat(refusal.getBody().getProperties()).containsEntry("label", ReviewRefusal.OUT_OF_REVIEW_SCOPE.label());
        long author = Objects.requireNonNull(authorScenario(prepared).account().getId());
        var outOfScope = new ItemActions.ItemAction(
                "REQUEST_REVIEW",
                false,
                ReviewRefusal.OUT_OF_REVIEW_SCOPE.label().text());
        assertThat(actions.forReader(workspace, author, prepared.item().itemId()))
                .containsExactly(outOfScope);
        // The author's choice is private, so an admin reads the same answer for each.
        assertThat(actionsForAnAdmin(prepared)).containsExactly(outOfScope);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", author);
        assertThat(actionsForAnAdmin(prepared)).containsExactly(outOfScope);
        assertThat(actions.forReader(workspace, author, prepared.item().itemId()))
                .containsExactly(new ItemActions.ItemAction(
                        "REQUEST_REVIEW",
                        false,
                        ReviewRefusal.OWN_AI_CHOICE.label().text()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace))
                .isZero();
    }

    /**
     * A pull request that arrives after its author's erasure names no author (#6208). A practice about its author has
     * nobody to be about. A practice about another person still selects it, so the claim must cancel the job.
     */
    @ParameterizedTest
    @CsvSource({"GITHUB,true", "GITLAB,true", "GITHUB,false", "GITLAB,false"})
    void shouldRunNoReviewOfAPullRequestThatArrivesAfterItsAuthorsErasure(
            IdentityProviderType provider, boolean authorErased) {
        var prepared = prepare(provider, false);
        long workspace = prepared.item().workspaceId();
        practiceAbout(prepared, "about-its-assignee", AboutRole.ASSIGNEE);
        var authorId = jdbc.queryForObject(
                "SELECT author_id FROM issue WHERE id=?",
                Long.class,
                prepared.item().sourceId());
        var author = users.findById(Objects.requireNonNull(authorId)).orElseThrow();
        var assignee = users.saveAndFlush(TestUserFactory.createUser(
                nativeId(),
                "late-assignee-" + UUID.randomUUID(),
                providers.findById(providerId(author)).orElseThrow()));
        TestUserFactory.ensureAccountForUser(accounts, identities, assignee);
        long requester = account(assignee);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,role_source,joined_at) VALUES (?,?,'MEMBER','PERSON',now())",
                workspace,
                requester);
        if (authorErased) databaseTestUtils.erase(providerId(author), Long.toString(author.getNativeId()), "");

        var late = anotherPullRequest(prepared, 4).item();
        jdbc.update("INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)", late.sourceId(), assignee.getId());
        var id = service.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(late.itemId())
                .kind(ReviewKind.ITEM)
                .version(source.pin(late, null).version())
                .practiceIds(List.of())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(requester)
                .build());

        assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, id))
                .extracting(ReviewItem::getState, ReviewItem::getReason)
                .containsExactly(
                        authorErased
                                ? tuple(ReviewItemState.WITHHELD, ReviewWithholdings.ROLE_UNAVAILABLE)
                                : tuple(ReviewItemState.LISTED, null),
                        tuple(ReviewItemState.LISTED, null));
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace);
        var selected = new ReviewJobInput(late.itemId(), assignmentQuery.executable(workspace, id, late.itemId()));
        assertThat(memberAi.suppressedAssignment(
                        job.getWorkspaceId(), job.getReviewId(), jobAssignments.load(workspace, id, selected)))
                .isEqualTo(authorErased ? ReviewJobCancellationReason.PERSON_DATA_ERASED : null);
    }

    private void practiceAbout(Prepared prepared, String slug, AboutRole role) {
        long workspace = prepared.item().workspaceId();
        var original = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Name who holds the role", "Explain the role.", null);
        versions.create(new PracticeVersionService.NewPractice(
                workspace,
                slug,
                ScmItemEvents.PULL_REQUEST,
                new PracticeDefinition(
                        original.name(),
                        new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_OPENED), Map.of()),
                        original.appliesWhen(),
                        role,
                        original.reads(),
                        original.reviewedBy(),
                        original.criteria(),
                        original.script(),
                        original.scan(),
                        original.lineNotes(),
                        original.guidance()),
                null,
                0,
                memberAccount(workspace)));
    }

    private void roleHolderBecomes(Prepared prepared, User.Type type) {
        var identity = source.pin(prepared.item(), prepared.version())
                .roles()
                .getFirst()
                .identity();
        var holder = users.findByNativeIdAndProviderId(Long.parseLong(identity.subject()), identity.providerId())
                .orElseThrow();
        holder.setType(type);
        users.saveAndFlush(holder);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepALateOldCaptureAsHistoryWithoutMakingItCurrent(IdentityProviderType type) {
        var prepared = prepare(type, false);
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var scenario = new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        var pending = admissions.pending(
                scenario,
                Instant.now().minusSeconds(30),
                scenario.account().getId(),
                prepared.version().value());
        running(pending);
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                item.workspaceId(),
                null,
                DataSource.WEBHOOK,
                "edited",
                UUID.randomUUID().toString(),
                type,
                author.getId());
        transactions.executeWithoutResult(ignored -> {
            var changed = pulls.findById(pull.getId()).orElseThrow();
            changed.setBody("The work changed after this capture.");
            pulls.saveAndFlush(changed);
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(changed), Set.of("body"), context));
        });
        var canonical = source.pin(item, null).version();
        assertThat(canonical).isNotEqualTo(prepared.version());
        var incumbent = resultData.result(
                scenario, ResultOutcome.MET, Instant.now().minusSeconds(60), Instant.now(), canonical.value());

        var receipt = resultStore.admit(
                item.workspaceId(),
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(admissions.candidate(pending, ResultOutcome.MET)));

        assertThat(receipt.resultIds()).hasSize(1);
        var historical = resultRows.findById(receipt.resultIds().getFirst()).orElseThrow();
        assertThat(historical.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(historical.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(resultRows.findById(incumbent.getId()).orElseThrow().getEndedAt())
                .isNull();
        assertThat(resultRows.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .doesNotContain(historical.getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCommitNormalClaimOrderingWhenTheCurrentSourceIsNotReady(IdentityProviderType type) {
        var prepared = prepare(type, false);
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var scenario = new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        var older = admissions.pending(
                scenario,
                Instant.now().minusSeconds(60),
                scenario.account().getId(),
                prepared.version().value());
        var newer = admissions.pending(
                scenario,
                Instant.now(),
                scenario.account().getId(),
                prepared.version().value());
        running(newer);
        var incumbent = resultStore
                .admit(
                        item.workspaceId(),
                        newer.review().getId(),
                        newer.jobId(),
                        1,
                        List.of(admissions.candidate(newer, ResultOutcome.MET)))
                .resultIds()
                .getFirst();
        jdbc.update("UPDATE issue SET base_ref_oid=NULL WHERE id=?", pull.getId());
        assertThatThrownBy(() -> source.pin(item, null)).isInstanceOf(ItemCaptureException.class);
        running(older);

        var historical = resultStore
                .admit(
                        item.workspaceId(),
                        older.review().getId(),
                        older.jobId(),
                        1,
                        List.of(admissions.candidate(older, ResultOutcome.MET)))
                .resultIds()
                .getFirst();

        assertThat(resultRows.findById(historical).orElseThrow().getEndReason()).isEqualTo(ResultEndReason.OUTRANKED);
        assertThat(resultRows.findById(incumbent).orElseThrow().getEndedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseAPreparedOldCapturePieceAndFenceTheNewerOneAfterATitleOnlyEdit(IdentityProviderType type) {
        SilentModeRows.turnOff(jdbc);
        var prepared = prepare(type, false);
        var item = prepared.item();
        confirmSource(item);
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var practice = practices
                .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                .orElseThrow();
        // A workspace with no stored default posts no work copy, and the practice override cannot widen that.
        PracticeSettingsFixtures.automaticWithWorkCopy(item.workspaceId());
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(practice);
        var scenario = new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        long developer = Objects.requireNonNull(scenario.account().getId());
        var old = admissions.pending(
                scenario,
                Instant.now().minusSeconds(120),
                developer,
                prepared.version().value());
        // Captured at the old title too, but admitted only after the newer review.
        var late = admissions.pending(
                scenario,
                Instant.now().minusSeconds(90),
                developer,
                prepared.version().value());
        running(old);
        var oldResult = admit(old);
        assertThat(resultRows.findById(oldResult).orElseThrow().getEndedAt()).isNull();
        var oldPiece = onWork(
                old,
                oldResult,
                publication.issue(
                        item.workspaceId(), item.itemId(), old.review().getId(), List.of(developer)));
        var oldFeedback = feedbackRows.findById(oldPiece).orElseThrow();
        assertThat(oldFeedback.getState())
                .as("Prepared public piece: %s", oldFeedback.getStopReason())
                .isEqualTo(FeedbackState.READY);
        assertThat(sendQueue.current(item.workspaceId(), oldPiece).orElseThrow().getState())
                .isEqualTo(FeedbackSendState.PENDING);

        transactions.executeWithoutResult(ignored -> {
            var changed = pulls.findById(pull.getId()).orElseThrow();
            changed.setTitle("A retitled change");
            pulls.saveAndFlush(changed);
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(changed),
                    Set.of("title"),
                    new EventContext(
                            UUID.randomUUID(),
                            Instant.now(),
                            item.workspaceId(),
                            null,
                            DataSource.WEBHOOK,
                            "edited",
                            UUID.randomUUID().toString(),
                            type,
                            author.getId())));
        });
        var canonical = source.pin(item, null).version();
        assertThat(canonical.value()).isNotEqualTo(prepared.version().value());
        assertThat(canonical.baseVersion()).isEqualTo(prepared.version().baseVersion());
        assertThat(ScmVersion.reviewedHead(canonical)).isEqualTo(ScmVersion.reviewedHead(prepared.version()));
        var newer = admissions.pending(scenario, Instant.now().minusSeconds(60), developer, canonical.value());
        running(newer);
        var newerResult = admit(newer);
        assertThat(resultRows.findById(oldResult).orElseThrow().getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        running(late);
        var lateRow = resultRows.findById(admit(late)).orElseThrow();
        assertThat(lateRow.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(lateRow.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(resultRows.findById(newerResult).orElseThrow().getEndedAt()).isNull();

        // A post queues on its work's lane, not on the feedback's own.
        var oldOwner = ActionTestSupport.claimLane(jdbc, mapper, sendLane(item.workspaceId(), oldPiece), context)
                .orElseThrow();
        assertThat(delivery.claim(item.workspaceId(), oldPiece, oldOwner)).isNotNull();
        assertThat(delivery.fence(
                        item.workspaceId(),
                        oldPiece,
                        oldOwner,
                        List.of(FeedbackIds.copy(oldPiece, FeedbackCopyKind.SUMMARY, 0)),
                        List.of()))
                .isFalse();
        var refused = feedbackRows.findById(oldPiece).orElseThrow();
        assertThat(refused.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(refused.getStopReason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
        assertThat(copyRows.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(item.workspaceId(), oldPiece))
                .isNotEmpty()
                .allSatisfy(copy -> {
                    assertThat(copy.getState()).isNotEqualTo(FeedbackCopyState.WRITE_STARTED);
                    assertThat(copy.getWriteStartedAt()).isNull();
                });
        // The refused send ends, which frees the work's lane for the newer piece.
        ActionTestSupport.record(context, oldOwner, delivery.finish(item.workspaceId(), oldPiece, oldOwner));

        // The newer composer reads history only after the old piece was refused.
        var newerPiece = onWork(
                newer,
                newerResult,
                publication.issue(
                        item.workspaceId(), item.itemId(), newer.review().getId(), List.of(developer)));
        assertThat(feedbackRows.findById(newerPiece).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        var newerOwner = ActionTestSupport.claimLane(jdbc, mapper, sendLane(item.workspaceId(), newerPiece), context)
                .orElseThrow();
        assertThat(newerOwner.idempotencyKey()).startsWith("feedback:" + newerPiece + ":");
        var summary = FeedbackIds.copy(newerPiece, FeedbackCopyKind.SUMMARY, 0);
        assertThat(delivery.claim(item.workspaceId(), newerPiece, newerOwner)).isNotNull();
        assertThat(delivery.fence(item.workspaceId(), newerPiece, newerOwner, List.of(summary), List.of()))
                .isTrue();
        assertThat(copyRows.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(item.workspaceId(), newerPiece))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getId()).isEqualTo(summary);
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
                });
    }

    private String sendLane(long workspaceId, UUID piece) {
        return ActionTestSupport.laneOf(jdbc, workspaceId, "feedback:" + piece + ":")
                .orElseThrow();
    }

    private UUID admit(ReviewAdmissionData.Pending pending) {
        return resultStore
                .admit(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        pending.jobId(),
                        1,
                        List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)))
                .resultIds()
                .getFirst();
    }

    /** One public summary prepared through the real store, retaining the publication context its composer read. */
    private UUID onWork(ReviewAdmissionData.Pending pending, UUID resultId, String context) {
        long workspaceId = pending.review().getWorkspaceId();
        UUID reviewId = pending.review().getId();
        long developer = Objects.requireNonNull(pending.developerId());
        UUID id = FeedbackIds.onWork(workspaceId, reviewId, developer);
        UUID copy = FeedbackIds.copy(id, FeedbackCopyKind.SUMMARY, 0);
        feedbackStore.write(
                workspaceId,
                reviewId,
                List.of(new FeedbackDraft(
                        id,
                        workspaceId,
                        reviewId,
                        pending.review().getItemId(),
                        developer,
                        FeedbackDestination.ON_WORK,
                        FeedbackState.READY,
                        null,
                        "Check the changed branch.",
                        List.of(new FeedbackBasisInput(resultId, null, 0)),
                        List.of(new FeedbackCopyInput(
                                copy, FeedbackCopyKind.SUMMARY, 0, null, null, null, null, null, copy.toString())),
                        Map.of(),
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null,
                                context),
                        null)));
        return id;
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITHUB,true", "GITLAB,false", "GITLAB,true"})
    void shouldSerializeAdmissionAndNativeSourceChangeOnTheExistingItemLock(
            IdentityProviderType type, boolean admissionFirst) throws Exception {
        var prepared = prepare(type, false);
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var scenario = new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        var pending = admissions.pending(
                scenario,
                Instant.now().minusSeconds(30),
                scenario.account().getId(),
                prepared.version().value());
        running(pending);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var changed = new CountDownLatch(1);
        var admissionStarted = new CountDownLatch(1);
        var executor =
                Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory());
        try {
            if (admissionFirst) {
                doAnswer(call -> {
                            Object canonical = call.callRealMethod();
                            held.countDown();
                            awaitLatch(release);
                            return canonical;
                        })
                        .when(productItems)
                        .read(eq(item), any(), any(), isNull());
            }
            Future<?> sourceWrite;
            Future<AdmissionReceipt> admitted;
            if (admissionFirst) {
                admitted = executor.submit(() -> resultStore.admit(
                        item.workspaceId(),
                        pending.review().getId(),
                        pending.jobId(),
                        1,
                        List.of(admissions.candidate(pending, ResultOutcome.MET))));
                awaitLatch(held);
                sourceWrite = executor.submit(() -> changeNativeBody(prepared, type, false, held, release, changed));
                awaitLatch(changed);
            } else {
                sourceWrite = executor.submit(() -> changeNativeBody(prepared, type, true, held, release, changed));
                awaitLatch(held);
                admitted = executor.submit(() -> {
                    admissionStarted.countDown();
                    return resultStore.admit(
                            item.workspaceId(),
                            pending.review().getId(),
                            pending.jobId(),
                            1,
                            List.of(admissions.candidate(pending, ResultOutcome.MET)));
                });
                awaitLatch(admissionStarted);
            }
            release.countDown();
            var receipt = admitted.get(20, TimeUnit.SECONDS);
            sourceWrite.get(20, TimeUnit.SECONDS);

            assertThat(source.pin(item, null).version()).isNotEqualTo(prepared.version());
            var historical = resultRows.findById(receipt.resultIds().getFirst()).orElseThrow();
            assertThat(historical.getItemVersion()).isEqualTo(prepared.version().value());
            assertThat(historical.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
            assertThat(resultRows.forDevelopersSince(
                            item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                    .extracting(row -> row.id())
                    .doesNotContain(historical.getId());
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }

    // GitLab captures no check runs yet: a trigger job reports success when it starts its child pipeline.
    @Test
    void shouldRecordChecksCompletedOncePerSettledRunSetOnlyWhenTheWholeListOfRunsEnded() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        long repositoryId = Objects.requireNonNull(pull.getRepository()).getId();
        var context = Objects.requireNonNull(transactions.execute(status -> ProcessingContext.forWebhook(
                item.workspaceId(),
                repositories.findById(repositoryId).orElseThrow(),
                "completed",
                IdentityProviderType.GITHUB)));
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        Instant readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var running = new HeadCheckRuns(
                head,
                List.of(checkRun("build", "in_progress", null), checkRun("test", "success", readAt)),
                true,
                readAt,
                null);
        // Every listed run ended, but the provider still waited for one it had not listed yet.
        var partial = new HeadCheckRuns(
                head, List.of(checkRun("build", "success", readAt)), false, readAt.plusSeconds(30), null);
        var red = List.of(checkRun("build", "failure", readAt.plusSeconds(50)), checkRun("test", "success", readAt));
        var green = List.of(checkRun("build", "success", readAt.plusSeconds(170)), checkRun("test", "success", readAt));
        var redAgain =
                List.of(checkRun("build", "failure", readAt.plusSeconds(290)), checkRun("test", "success", readAt));

        checkRuns.observe(repositoryId, running, context, EventSteps.untracked());
        checkRuns.observe(repositoryId, partial, context, EventSteps.untracked());
        assertThat(checksCompleted(item)).isEmpty();

        checkRuns.observe(repositoryId, settled(head, red, readAt.plusSeconds(60)), context, EventSteps.untracked());
        checkRuns.observe(repositoryId, settled(head, red, readAt.plusSeconds(120)), context, EventSteps.untracked());
        assertThat(checksCompleted(item)).containsExactly(prepared.version().value());

        // A re-run that settles with other results is a new occasion at the same version. A later read of the same
        // runs,
        // a lagging read that still shows the earlier runs, and a read that lists them in another order are not.
        checkRuns.observe(repositoryId, settled(head, green, readAt.plusSeconds(180)), context, EventSteps.untracked());
        checkRuns.observe(repositoryId, settled(head, red, readAt.plusSeconds(200)), context, EventSteps.untracked());
        checkRuns.observe(
                repositoryId,
                settled(head, green.reversed(), readAt.plusSeconds(240)),
                context,
                EventSteps.untracked());
        assertThat(checksCompleted(item))
                .containsExactly(prepared.version().value(), prepared.version().value());

        // A third run that settles as the first did is a new occasion too: red, green, red.
        checkRuns.observe(
                repositoryId, settled(head, redAgain, readAt.plusSeconds(300)), context, EventSteps.untracked());
        assertThat(checksCompleted(item))
                .containsExactly(
                        prepared.version().value(),
                        prepared.version().value(),
                        prepared.version().value());
        assertThat(pulls.findById(pull.getId()).orElseThrow().getHeadCheckRuns())
                .isEqualTo(settled(head, redAgain, readAt.plusSeconds(300)));
    }

    private List<@Nullable String> checksCompleted(ItemRef item) {
        return jdbc.queryForList(
                "SELECT item_version FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                String.class,
                item.workspaceId(),
                item.itemId(),
                ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED.value());
    }

    private static HeadCheckRuns.Run checkRun(String name, String state, @Nullable Instant finishedAt) {
        return new HeadCheckRuns.Run(name, "ci", state, finishedAt != null, null, null, finishedAt);
    }

    private static HeadCheckRuns settled(String head, List<HeadCheckRuns.Run> runs, Instant readAt) {
        return new HeadCheckRuns(head, runs, true, readAt, null);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldEndTheSubmittedReviewWhenItsReadableParentContextChanges(IdentityProviderType type) {
        var prepared = prepare(type, true);
        var item = prepared.item();
        var scenario = reviewScenario(prepared);
        var nativeReview = providerReviews
                .findById(Objects.requireNonNull(item.sourceId()))
                .orElseThrow();
        long pullId = Objects.requireNonNull(nativeReview.getPullRequest()).getId();
        var submittedCommit = nativeReview.getCommitId();
        var pending = admissions.pending(
                scenario,
                Instant.now().minusSeconds(30),
                scenario.account().getId(),
                prepared.version().value());
        running(pending);
        recordSources(
                item,
                pending.review().getId(),
                scenario.practice().getId(),
                Set.of(new SourceKind("scm.pull-request.core")));
        transactions.executeWithoutResult(ignored -> {
            var changed = pulls.findById(pullId).orElseThrow();
            changed.setHeadRefOid("c".repeat(40));
            pulls.saveAndFlush(changed);
            var context = new EventContext(
                    UUID.randomUUID(),
                    Instant.now(),
                    item.workspaceId(),
                    null,
                    DataSource.WEBHOOK,
                    "synchronize",
                    UUID.randomUUID().toString(),
                    type,
                    Objects.requireNonNull(changed.getAuthor()).getId());
            publisher.publishEvent(
                    new ScmDomainEvent.PullRequestSynchronized(ScmEventPayload.PullRequestData.from(changed), context));
        });
        assertThat(source.pin(item, null).version()).isNotEqualTo(prepared.version());
        var unchanged = providerReviews.findById(nativeReview.getId()).orElseThrow();
        assertThat(unchanged.getCommitId()).isEqualTo(submittedCommit);
        assertThat(unchanged.getBody()).isEqualTo(nativeReview.getBody());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        item.workspaceId(),
                        item.itemId()))
                .isZero();

        var receipt = resultStore.admit(
                item.workspaceId(),
                pending.review().getId(),
                pending.jobId(),
                1,
                List.of(admissions.candidate(pending, ResultOutcome.MET)));

        var result = resultRows.findById(receipt.resultIds().getFirst()).orElseThrow();
        assertThat(result.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(result.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(resultRows.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .doesNotContain(result.getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRetireThePriorClaimWhenTheSubmittedReviewItselfChanges(IdentityProviderType type) {
        var prepared = prepare(type, true);
        var item = prepared.item();
        var scenario = reviewScenario(prepared);
        var at = Instant.now().minusSeconds(30);
        var current = resultData.result(
                scenario, ResultOutcome.MET, at, at, prepared.version().value());
        recordSources(
                item,
                current.getReviewId(),
                current.getPracticeId(),
                Set.of(new SourceKind("scm.pull-request.core"), ReviewThreadContentSource.KIND));
        transactions.executeWithoutResult(ignored -> {
            var changed = providerReviews
                    .findById(Objects.requireNonNull(item.sourceId()))
                    .orElseThrow();
            changed.setBody("A revised submitted review.");
            providerReviews.saveAndFlush(changed);
            var context = new EventContext(
                    UUID.randomUUID(),
                    Instant.now(),
                    item.workspaceId(),
                    null,
                    DataSource.WEBHOOK,
                    "submitted",
                    UUID.randomUUID().toString(),
                    type,
                    Objects.requireNonNull(changed.getAuthor()).getId());
            publisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(
                    ScmEventPayload.ReviewData.from(changed).orElseThrow(), context));
        });
        assertThat(source.pin(item, null).version()).isNotEqualTo(prepared.version());
        assertThat(resultRows.findById(current.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        item.workspaceId(),
                        item.itemId()))
                .isEqualTo(1L);
    }

    private void recordSources(ItemRef item, UUID reviewId, long practiceId, Set<SourceKind> kinds) {
        var captured = productItems.read(item, kinds, null, null).fingerprints();
        assertThat(captured.keySet()).containsAll(kinds);
        var facts = new JsonMapper().createObjectNode();
        var fingerprints = facts.putObject("sourceFingerprints");
        captured.forEach((kind, value) -> fingerprints.put(kind.value(), value));
        assertThat(jdbc.update(
                        "UPDATE review_practice SET capture_decision=?::jsonb WHERE workspace_id=? AND review_id=? AND practice_id=?",
                        facts.toString(),
                        item.workspaceId(),
                        reviewId,
                        practiceId))
                .isEqualTo(1);
    }

    private ReviewIntegrationData.Scenario reviewScenario(Prepared prepared) {
        var item = prepared.item();
        var review = providerReviews
                .findById(Objects.requireNonNull(item.sourceId()))
                .orElseThrow();
        var reviewer = users.findById(Objects.requireNonNull(review.getAuthor()).getId())
                .orElseThrow();
        return new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(reviewer)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
    }

    private void changeNativeBody(
            Prepared prepared,
            IdentityProviderType type,
            boolean holdSource,
            CountDownLatch held,
            CountDownLatch release,
            CountDownLatch changed) {
        transactions.executeWithoutResult(ignored -> {
            var item = prepared.item();
            if (holdSource) writer.lock(item.workspaceId(), item.itemId());
            var work = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            work.setBody("A concurrent native material edit.");
            pulls.saveAndFlush(work);
            var context = new EventContext(
                    UUID.randomUUID(),
                    Instant.now(),
                    item.workspaceId(),
                    null,
                    DataSource.WEBHOOK,
                    "edited",
                    UUID.randomUUID().toString(),
                    type,
                    Objects.requireNonNull(work.getAuthor()).getId());
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(work), Set.of("body"), context));
            changed.countDown();
            if (holdSource) {
                held.countDown();
                awaitLatch(release);
            }
        });
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent fixture timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent fixture interrupted", interrupted);
        }
    }

    private void running(ReviewAdmissionData.Pending pending) {
        admissions.running(pending, 1);
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(runtime.activeJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Set.of(pending.jobId()));
        when(runtime.unsettledJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Set.of());
        when(runtime.runtime(pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        1,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        "late-capture")))));
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITHUB,true", "GITLAB,false", "GITLAB,true"})
    void shouldRestoreTheCanonicalVersionThroughTheRecordedEventListener(IdentityProviderType type, boolean review) {
        var prepared = prepare(type, review);
        publish(prepared);
        var event = event(prepared);
        assertThat(event.getState()).isEqualTo(ItemEventState.STARTED);
        var admitted = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), event.getId())
                .orElseThrow();
        assertThat(admitted.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
        assertThat(admitted.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(admitted.getBaseVersion()).isEqualTo(prepared.version().baseVersion());
        assertThat(admitted.getStatus()).isEqualTo(ReviewStatus.QUEUED);
        publish(prepared);
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        prepared.item().workspaceId(), prepared.item().itemId()))
                .extracting(row -> row.getId())
                .containsExactly(admitted.getId());
        assertThat(source.pin(prepared.item(), prepared.version()).version()).isEqualTo(prepared.version());
        assertThatThrownBy(() -> source.pin(
                        prepared.item(), new ItemVersion(prepared.version().value(), "c".repeat(40))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        long pullId = review
                ? Objects.requireNonNull(providerReviews
                                .findById(Objects.requireNonNull(prepared.item().sourceId()))
                                .orElseThrow()
                                .getPullRequest())
                        .getId()
                : Objects.requireNonNull(prepared.item().sourceId());
        var changed = pulls.findById(pullId).orElseThrow();
        changed.setBody("A changed description");
        pulls.saveAndFlush(changed);
        assertThatThrownBy(() -> source.pin(
                        prepared.item(), new ItemVersion(prepared.version().value(), null)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITHUB,true", "GITLAB,false", "GITLAB,true"})
    void shouldSelectANotDraftPracticeOnlyForReadyWork(IdentityProviderType type, boolean draft) {
        var prepared = prepare(type, false, Map.of("draftStatus", Set.of("NOT_DRAFT")), draft);
        publish(prepared);
        var event = event(prepared);
        var admitted = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), event.getId());
        if (draft) {
            assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(event.getReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
            assertThat(admitted).isEmpty();
        } else {
            assertThat(event.getState()).isEqualTo(ItemEventState.STARTED);
            assertThat(admitted).isPresent();
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldAdmitTheOriginalOpenedOccasionWhenReadyWorkMovesBeforeAdmission(IdentityProviderType type) {
        var prepared = prepare(type, false, Map.of("draftStatus", Set.of("NOT_DRAFT")), false);
        long workspaceId = prepared.item().workspaceId();
        long author = Objects.requireNonNull(
                jdbc.queryForObject("SELECT account_id FROM membership WHERE workspace_id=?", Long.class, workspaceId));
        // The budget is out when the ready work is reported, so its occasion waits to be admitted.
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getName()).isEqualTo(ScmItemEvents.PULL_REQUEST_OPENED.value());
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.BUDGET_EXHAUSTED);
        assertThat(reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId()))
                .isEmpty();

        // Before admission, the author retitles, rewrites and pushes the work and turns it back into a draft.
        transactions.executeWithoutResult(ignored -> {
            var moved = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            moved.setTitle("A retitled change");
            moved.setBody("A rewritten description");
            moved.setDraft(true);
            moved.setHeadRefOid("c".repeat(40));
            moved.setBaseRefOid("d".repeat(40));
            var data = ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(moved));
            publisher.publishEvent(
                    new ScmDomainEvent.PullRequestUpdated(data, Set.of("title", "body", "draft"), context(prepared)));
            publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(data, context(prepared)));
        });
        // An ordinary pin still reads only the current work.
        assertThatThrownBy(() -> source.pin(prepared.item(), prepared.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));

        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        var request = ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null))
                .origin(ReviewOrigin.EVENT)
                .eventId(occasion.getId())
                .practiceIds(List.of())
                .build();

        assertThatCode(() -> service.request(request))
                .as("the occasion is admitted at the version, state and roles it was recorded with")
                .doesNotThrowAnyException();
        var admitted = reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId())
                .orElseThrow();
        assertThat(admitted.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
        assertThat(admitted.getStatus()).isEqualTo(ReviewStatus.QUEUED);
        assertThat(admitted.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(admitted.getBaseVersion()).isEqualTo("a".repeat(40));
        assertThat(admitted.getOrderedAt()).isEqualTo(occasion.getOccurredAt());
        var member = PostgreSQLTestContainer.ownerJdbc()
                .queryForMap(
                        "SELECT state, p.account_id::text AS developer FROM review_item m JOIN review_person p USING(workspace_id,review_id)"
                                + " WHERE workspace_id=? AND review_id=?",
                        workspaceId,
                        admitted.getId());
        assertThat(member.get("state")).isEqualTo("LISTED");
        assertThat(member.get("developer")).isEqualTo(Long.toString(author));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCaptureTheRetainedOccasionWhenTheWorkMovesAfterAdmission(IdentityProviderType type) throws Exception {
        var prepared = prepare(type, false);
        publish(prepared);
        var occasion = event(prepared);
        var admitted = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), occasion.getId())
                .orElseThrow();
        moveWork(prepared);

        var pinned = source.pinOccasion(
                prepared.item(),
                new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null),
                occasion.getId());
        assertThat(pinned.version()).isEqualTo(prepared.version());
        var core = PullRequestContentSource.CORE;
        var captured = source.capture(
                pinned,
                new CaptureRequest(
                        admitted.getId(),
                        UUID.randomUUID(),
                        1,
                        Set.of(core),
                        "3.4.0",
                        3,
                        null,
                        Set.of(core),
                        occasion.getId()));

        var record = new JsonMapper()
                .readTree(Objects.requireNonNull(captured.files().get("context/metadata.json")));
        assertThat(record.path("title").asString()).isEqualTo("A bounded change");
        assertThat(record.path("body").asString()).isEqualTo("Describe this change");
        assertThat(record.path("commit_sha").asString()).isEqualTo("b".repeat(40));
        assertThat(record.path("is_draft").asBoolean()).isFalse();
        assertThat(record.path("basis").path("other_fields").asString()).isEqualTo("OCCASION");
        assertThat(record.path("basis").has("observed_at")).isTrue();
        assertThat(record.path("basis").has("captured_at")).isFalse();
        assertThat(new String(
                        Objects.requireNonNull(captured.files().get(PullRequestContentSource.DESCRIPTION_FILE)),
                        StandardCharsets.UTF_8))
                .isEqualTo("Describe this change");
        assertThat(source.record(pinned, captured.files()).path("commit_sha").asString())
                .isEqualTo("b".repeat(40));
        // The same request without its occasion still captures only the current work, which no longer matches.
        assertThatThrownBy(() -> source.capture(
                        pinned,
                        new CaptureRequest(
                                admitted.getId(), UUID.randomUUID(), 1, Set.of(core), "3.4.0", 3, null, Set.of(core))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        // Another occasion ID names no occasion of this item, so nothing is pinned, neither old nor current work.
        assertOccasionUnavailable(prepared, prepared.version(), UUID.randomUUID());
    }

    /**
     * An automatic review reads its occasion. At each practice start, the server reads the same sources again under that
     * occasion. A repository workflow that assigns the author right after the pull request opens changes its roles but
     * not its version, so every source that the occasion retained must keep its fingerprint, or no practice can start.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepTheOccasionRecordFingerprintsAfterTheAuthorIsAssigned(IdentityProviderType type) {
        var prepared = prepare(type, false);
        publish(prepared);
        var occasion = event(prepared);
        Set<SourceKind> kinds =
                Set.of(PullRequestContentSource.CORE, PullRequestChecksRecord.KIND, ReviewThreadContentSource.KIND);
        var captured = productItems
                .read(prepared.item(), kinds, occasion.getId(), null)
                .fingerprints();
        assertThat(captured).containsOnlyKeys(kinds);

        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.getAssignees().add(Objects.requireNonNull(pull.getAuthor()));
            pulls.saveAndFlush(pull);
        });
        assertThat(source.pin(prepared.item(), null).version()).isEqualTo(prepared.version());

        assertThat(productItems
                        .read(prepared.item(), kinds, occasion.getId(), null)
                        .fingerprints())
                .isEqualTo(captured);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCaptureTheOriginalSubmittedDecisionWhenTheReviewIsEditedAfterItsOccasion(IdentityProviderType type)
            throws Exception {
        var prepared = prepare(type, true);
        publish(prepared);
        var occasion = event(prepared);
        long workspaceId = prepared.item().workspaceId();
        var admitted = reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId())
                .orElseThrow();
        long reviewId = Objects.requireNonNull(prepared.item().sourceId());
        var reviewer = users.findById(Objects.requireNonNull(
                                providerReviews.findById(reviewId).orElseThrow().getAuthor())
                        .getId())
                .orElseThrow();
        // After the occasion, the reviewer edits the submitted review's words and changes its decision.
        transactions.executeWithoutResult(ignored -> {
            var edited = providerReviews.findById(reviewId).orElseThrow();
            edited.setBody("An edited later decision.");
            edited.setState(PullRequestReview.State.APPROVED);
            providerReviews.saveAndFlush(edited);
        });
        assertThat(source.pin(prepared.item(), null).state()).containsEntry("reviewState", "APPROVED");

        var pinned = source.pinOccasion(prepared.item(), prepared.version(), occasion.getId());
        assertThat(pinned.state()).containsEntry("reviewState", "COMMENTED");
        var threads = ReviewThreadContentSource.KIND;
        var request = new CaptureRequest(
                admitted.getId(),
                UUID.randomUUID(),
                1,
                Set.of(threads),
                "3.4.0",
                3,
                null,
                Set.of(threads),
                occasion.getId());
        var captured = source.capture(pinned, request);

        var staged = new JsonMapper()
                .readTree(Objects.requireNonNull(captured.files().get("context/review_threads.json")));
        assertThat(staged.path("reviewRecipient").path("author").asString()).isEqualTo(reviewer.getLogin());
        assertThat(staged.path("reviewRecipient").path("authorId").asLong()).isEqualTo(reviewer.getNativeId());
        var decisions = staged.path("reviewDecisions");
        assertThat(decisions.size()).isEqualTo(1);
        var decision = decisions.get(0);
        assertThat(decision.path("state").asString()).isEqualTo("COMMENTED");
        assertThat(decision.path("body").asString()).isEqualTo("Review this change");
        assertThat(decision.path("authorId").asLong()).isEqualTo(reviewer.getNativeId());
        // Dated when Hephaestus stored the occasion; the mirror's own dates stay as they were then.
        assertThat(decision.has("observedAt")).isTrue();
        assertThat(staged.toString()).doesNotContain("An edited later decision.");
        // The same request without its occasion reads the edited review, which no longer has the pinned version.
        var current = new CaptureRequest(
                admitted.getId(), UUID.randomUUID(), 1, Set.of(threads), "3.4.0", 3, null, Set.of(threads));
        assertThatThrownBy(() -> source.capture(pinned, current))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        // The original words still need current access to the work: once it is gone, nothing is captured.
        jdbc.update(
                "UPDATE issue SET deleted_at = now() WHERE id = ?",
                Objects.requireNonNull(
                                providerReviews.findById(reviewId).orElseThrow().getPullRequest())
                        .getId());
        assertThatThrownBy(() -> source.capture(pinned, request))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReviewTheMergerOfADelayedMergeAndNeverDateALaterApprovalBeforeIt(IdentityProviderType type)
            throws Exception {
        var merged = mergedWork(type);
        var prepared = merged.prepared();
        long workspaceId = prepared.item().workspaceId();
        long pullId = Objects.requireNonNull(prepared.item().sourceId());
        long authorAccount = account(merged.author());
        long mergerAccount = account(merged.merger());
        assertThat(mergerAccount).isNotEqualTo(authorAccount);

        // The budget is out when the merge is reported, so its occasion waits to be admitted.
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getName()).isEqualTo(ScmItemEvents.PULL_REQUEST_MERGED.value());
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.BUDGET_EXHAUSTED);
        assertThat(occasion.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId()))
                .isEmpty();

        var retainedRecord =
                Objects.requireNonNull(occasion.getEvidence()).path("record").deepCopy();
        assertThat(retainedRecord.isObject()).isTrue();

        // Before admission the merged work is retitled and rewritten, and a later observation that a third person
        // reports stores another head and base. Neither the author nor this person merged it.
        var pusher = users.saveAndFlush(
                TestUserFactory.createUser(nativeId(), merged.author().getLogin() + "-pusher", merged.provider()));
        var later = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                workspaceId,
                null,
                DataSource.WEBHOOK,
                "synchronize",
                UUID.randomUUID().toString(),
                type,
                pusher.getId());
        transactions.executeWithoutResult(ignored -> {
            var moved = pulls.findById(pullId).orElseThrow();
            moved.setTitle("A retitled change");
            moved.setBody("A rewritten description");
            moved.setHeadRefOid("c".repeat(40));
            moved.setBaseRefOid("d".repeat(40));
            var data = ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(moved));
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(data, Set.of("title", "body"), later));
            publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(data, later));
        });
        assertThat(source.pin(prepared.item(), null).version()).isNotEqualTo(prepared.version());
        assertThatThrownBy(() -> source.pin(prepared.item(), prepared.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));

        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        var request = ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null))
                .origin(ReviewOrigin.EVENT)
                .eventId(occasion.getId())
                .practiceIds(List.of())
                .build();
        assertThatCode(() -> service.request(request))
                .as("the merge is admitted at the version, state and roles it was recorded with")
                .doesNotThrowAnyException();
        var admitted = reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId())
                .orElseThrow();
        assertThat(admitted.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
        assertThat(admitted.getStatus()).isEqualTo(ReviewStatus.QUEUED);
        assertThat(admitted.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(admitted.getBaseVersion()).isEqualTo("a".repeat(40));
        assertThat(admitted.getOrderedAt()).isEqualTo(occasion.getOccurredAt());
        var member = PostgreSQLTestContainer.ownerJdbc()
                .queryForMap(
                        "SELECT state, p.account_id::text AS developer FROM review_item m JOIN review_person p USING(workspace_id,review_id)"
                                + " WHERE workspace_id=? AND review_id=?",
                        workspaceId,
                        admitted.getId());
        assertThat(member.get("state")).isEqualTo("LISTED");
        assertThat(member.get("developer"))
                .as("the feedback is about the person who merged, not the author or a later pusher")
                .isEqualTo(Long.toString(mergerAccount));

        var pinned = source.pinOccasion(
                prepared.item(),
                new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null),
                occasion.getId());
        assertThat(pinned.version()).isEqualTo(prepared.version());
        assertThat(pinned.state()).containsEntry("state", "MERGED");
        assertThat(pinned.roles())
                .filteredOn(role -> role.role() == AboutRole.MERGER)
                .extracting(role -> role.identity().subject())
                .containsExactly(Long.toString(merged.merger().getNativeId()));
        assertThat(pinned.roles())
                .filteredOn(role -> role.role() == AboutRole.AUTHOR)
                .extracting(role -> role.identity().subject())
                .containsExactly(Long.toString(merged.author().getNativeId()));

        var core = PullRequestContentSource.CORE;
        var threads = ReviewThreadContentSource.KIND;
        assertOriginalMergedRecord(merged, retainedRecord, captured(pinned, admitted, occasion, core));
        var approvedBeforeMerge = captured(pinned, admitted, occasion, threads);
        var mirror = new JsonMapper();
        var staged = mirror.readTree(Objects.requireNonNull(approvedBeforeMerge.get("context/review_threads.json")));
        assertThat(staged.path("decisionHistoryComplete").isBoolean()).isTrue();
        assertThat(staged.path("decisionHistoryComplete").asBoolean()).isFalse();
        var approval = decision(staged, merged.approval().getNativeId());
        assertThat(approval.path("state").asString()).isEqualTo("APPROVED");
        assertThat(approval.has("dismissed")).isFalse();
        assertThat(approval.path("authorId").asLong())
                .isEqualTo(merged.approver().getNativeId());
        assertThat(approval.path("commitId").asString()).isEqualTo("b".repeat(40));
        assertThat(Instant.parse(approval.path("submittedAt").asString()))
                .isEqualTo(merged.approvedAt())
                .isBefore(merged.mergedAt());
        // Read at capture from the mirror; a merge occasion retains no decision of its own.
        assertThat(approval.has("observedAt")).isFalse();

        // After the merge the approval is withdrawn as each provider stores it, and the same person approves again.
        transactions.executeWithoutResult(ignored -> {
            var withdrawn = providerReviews
                    .findById(Objects.requireNonNull(merged.approval().getId()))
                    .orElseThrow();
            // GitLab's unapproval replaces the state; a GitHub dismissal keeps the original APPROVED state.
            if (type == IdentityProviderType.GITLAB) withdrawn.setState(PullRequestReview.State.DISMISSED);
            withdrawn.setDismissed(true);
            providerReviews.saveAndFlush(withdrawn);
        });
        Instant reapprovedAt = merged.mergedAt().plusSeconds(600);
        var reapproval = approve(pullId, merged.approver(), reapprovedAt, "c".repeat(40));

        assertOriginalMergedRecord(merged, retainedRecord, captured(pinned, admitted, occasion, core));
        var restaged = mirror.readTree(Objects.requireNonNull(
                captured(pinned, admitted, occasion, threads).get("context/review_threads.json")));
        assertThat(restaged.path("decisionHistoryComplete").asBoolean())
                .as("the decisions read now are no history of what stood at the merge")
                .isFalse();
        var earlier = decision(restaged, merged.approval().getNativeId());
        assertThat(earlier.path("dismissed").asBoolean()).isTrue();
        assertThat(earlier.path("state").asString()).isEqualTo("APPROVED");
        assertThat(Instant.parse(earlier.path("submittedAt").asString())).isEqualTo(merged.approvedAt());
        var reapproved = decision(restaged, reapproval.getNativeId());
        assertThat(reapproved.path("state").asString()).isEqualTo("APPROVED");
        assertThat(reapproved.has("dismissed")).isFalse();
        assertThat(reapproved.path("commitId").asString()).isEqualTo("c".repeat(40));
        assertThat(Instant.parse(reapproved.path("submittedAt").asString()))
                .isEqualTo(reapprovedAt)
                .isAfter(merged.mergedAt());
        // No standing approval is dated before the merge: the withdrawn one is not restored, the later one not moved.
        var decisions = restaged.path("reviewDecisions");
        for (int i = 0; i < decisions.size(); i++) {
            var decision = decisions.get(i);
            if (decision.path("state").asString().equals("APPROVED")
                    && !decision.path("dismissed").asBoolean()) {
                assertThat(Instant.parse(decision.path("submittedAt").asString()))
                        .isAfter(merged.mergedAt());
            }
        }
        // Another occasion ID names no occasion of this item, so neither the merged nor the current work is pinned.
        assertOccasionUnavailable(prepared, prepared.version(), UUID.randomUUID());
    }

    /** The merged work as its merge occasion retained it, whatever the work says now. */
    private static void assertOriginalMergedRecord(
            MergedWork merged, JsonNode retainedRecord, Map<String, byte[]> files) throws Exception {
        var record = new JsonMapper().readTree(Objects.requireNonNull(files.get("context/metadata.json")));
        assertThat(record).isEqualTo(PullRequestChecksRecord.core((ObjectNode) retainedRecord));
        assertThat(record.path("title").asString()).isEqualTo("A bounded change");
        assertThat(record.path("body").asString()).isEqualTo("Describe this change");
        assertThat(record.path("commit_sha").asString()).isEqualTo("b".repeat(40));
        assertThat(record.path("state").asString()).isEqualTo("MERGED");
        assertThat(record.path("is_merged").asBoolean()).isTrue();
        assertThat(Instant.parse(record.path("merged_at").asString())).isEqualTo(merged.mergedAt());
        assertThat(record.path("merged_by").asString())
                .isEqualTo(merged.merger().getLogin());
        assertThat(record.path("author").asString()).isEqualTo(merged.author().getLogin());
        assertThat(record.path("basis").path("other_fields").asString()).isEqualTo("OCCASION");
        assertThat(record.path("basis").has("observed_at")).isTrue();
        assertThat(record.path("basis").has("captured_at")).isFalse();
        assertThat(record.toString()).doesNotContain("A retitled change", "A rewritten description");
        assertThat(new String(
                        Objects.requireNonNull(files.get(PullRequestContentSource.DESCRIPTION_FILE)),
                        StandardCharsets.UTF_8))
                .isEqualTo("Describe this change");
    }

    /** The files one source of the admitted event review captures for its occasion. */
    private Map<String, byte[]> captured(
            ItemSnapshot pinned, Review admitted, OccasionHistory occasion, SourceKind kind) {
        return source.capture(
                        pinned,
                        new CaptureRequest(
                                admitted.getId(),
                                UUID.randomUUID(),
                                1,
                                Set.of(kind),
                                "3.4.0",
                                3,
                                null,
                                Set.of(kind),
                                occasion.getId()))
                .files();
    }

    private static JsonNode decision(JsonNode staged, long nativeId) {
        var decisions = staged.path("reviewDecisions");
        for (int i = 0; i < decisions.size(); i++) {
            if (decisions.get(i).path("nativeId").asLong() == nativeId) return decisions.get(i);
        }
        throw new AssertionError("No captured decision " + nativeId + " in " + staged);
    }

    private void assertOccasionUnavailable(Prepared prepared, ItemVersion version, UUID occasion) {
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), version, occasion))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE));
    }

    private String unretained(UUID occasion) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT evidence->>'unretained' FROM item_event WHERE id=?", String.class, occasion));
    }

    @Test
    void shouldKeepTheFirstRecordedStateAndRolesWhenTheOccasionIsRedeliveredAfterTheyChange() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var original = source.pin(prepared.item(), null);
        publish(prepared);
        var occasion = event(prepared);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow();
        var assignee =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "assignee-" + UUID.randomUUID(), provider));
        // Neither change is part of the version, so the redelivered occasion has the same one.
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.setDraft(true);
            pull.getAssignees().add(users.findById(assignee.getId()).orElseThrow());
            pulls.saveAndFlush(pull);
        });
        var current = source.pin(prepared.item(), null);
        assertThat(current.version()).isEqualTo(prepared.version());
        assertThat(current.state()).isNotEqualTo(original.state());
        assertThat(current.roles()).extracting(role -> role.role()).contains(AboutRole.ASSIGNEE);
        publish(prepared);

        assertThat(event(prepared).getId()).isEqualTo(occasion.getId());
        var retained = source.pinOccasion(prepared.item(), prepared.version(), occasion.getId());
        assertThat(retained.state()).isEqualTo(original.state());
        assertThat(retained.roles()).isEqualTo(original.roles());

        // Past its expiry the record is gone, and the current work at the very same version never takes its place.
        jdbc.update(
                "UPDATE item_event SET evidence_expires_at = now() - interval '1 minute' WHERE id = ?",
                occasion.getId());
        assertOccasionUnavailable(prepared, prepared.version(), occasion.getId());
        assertThat(source.pin(prepared.item(), prepared.version()).state()).isEqualTo(current.state());
    }

    @Test
    void shouldStartNoSecondReviewWhenAReadyDeliveryIsReplayedAfterASynchronize() {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_READY, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        var ready = pullRequestPayload(prepared, "b".repeat(40), Instant.now().plusSeconds(60));
        var synchronize =
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(120));
        deliver(prepared, "ready_for_review", ready);
        deliver(prepared, "synchronize", synchronize);
        closeWindows(prepared);
        var occasions = itemEvents(prepared);
        var admitted = itemReviews(prepared).stream().map(Review::getId).toList();
        // A push also records the edit of its head. The first occasion's review was still queued, so the push's
        // window replaced it at once and started the review of the new head.
        assertThat(occasions)
                .extracting(OccasionHistory::getName)
                .containsOnlyOnce(
                        ScmItemEvents.PULL_REQUEST_READY.value(), ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value());
        assertThat(itemReviews(prepared))
                .extracting(Review::getStatus)
                .containsExactlyInAnyOrder(ReviewStatus.CANCELLED, ReviewStatus.QUEUED);
        assertThat(occasions)
                .extracting(OccasionHistory::getReason)
                .doesNotContain(ReviewRequestReason.REVIEW_IN_PROGRESS);
        long jobsBefore = jobs(prepared);

        // The provider delivers both again after the push: the ready payload still names the first head.
        deliver(prepared, "ready_for_review", ready);
        deliver(prepared, "synchronize", synchronize);

        assertThat(itemEvents(prepared))
                .extracting(OccasionHistory::getId)
                .containsExactlyInAnyOrderElementsOf(
                        occasions.stream().map(OccasionHistory::getId).toList());
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactlyInAnyOrderElementsOf(admitted);
        assertThat(jobs(prepared)).isEqualTo(jobsBefore);
        assertThat(occasions)
                .filteredOn(occasion -> occasion.getName().equals(ScmItemEvents.PULL_REQUEST_READY.value()))
                .singleElement()
                .extracting(OccasionHistory::getItemVersion)
                .isEqualTo(prepared.version().value());
    }

    @Test
    void shouldStartALaterOccasionOnceTheEarlierReviewSavedThePractice() {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_READY, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        deliver(
                prepared,
                "ready_for_review",
                pullRequestPayload(prepared, "b".repeat(40), Instant.now().plusSeconds(60)));
        var admitted = itemReviews(prepared).stream().map(Review::getId).toList();
        assertThat(admitted).hasSize(1);
        // The earlier review saved its result of the practice and still runs.
        jdbc.update("UPDATE review_item SET state='JUDGED' WHERE review_id=?", admitted.getFirst());
        jdbc.update(
                "UPDATE review SET checks = checks || jsonb_build_object('startedAt', now()) WHERE id=?",
                admitted.getFirst());

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(120)));

        assertThat(itemReviews(prepared))
                .extracting(Review::getItemVersion)
                .hasSize(2)
                .anySatisfy(version -> assertThat(version).contains("c".repeat(40)));
        assertThat(reviews.findById(admitted.getFirst()).orElseThrow().getStatus())
                .isEqualTo(ReviewStatus.QUEUED);
    }

    @Test
    void shouldReadAnEventReviewsSourcesWithNoTransactionWhileTheWorkspaceIsUnlocked() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var fetches = observeFetches(prepared.item());

        publish(prepared);

        assertThat(reviews.findByWorkspaceIdAndEventId(
                        prepared.item().workspaceId(), event(prepared).getId()))
                .isPresent();
        assertThat(fetches).isNotEmpty().containsOnly(Fetch.FREE);
    }

    @Test
    void shouldEndAStaleResultAfterReadingItsSourcesWithNoTransaction() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var at = Instant.now().minusSeconds(30);
        var current = resultData.result(
                authorScenario(prepared),
                ResultOutcome.MET,
                at,
                at,
                prepared.version().value());
        recordSources(
                item, current.getReviewId(), current.getPracticeId(), Set.of(new SourceKind("scm.pull-request.core")));
        var fetches = observeFetches(item);

        transactions.executeWithoutResult(ignored -> {
            var changed =
                    pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            changed.setBody("The work changed after this capture.");
            pulls.saveAndFlush(changed);
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(changed), Set.of("body"), context(prepared)));
        });

        assertThat(resultRows.findById(current.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(fetches).isNotEmpty().containsOnly(Fetch.FREE);
    }

    @Test
    void shouldWithholdAnOccasionWhenReviewsFromWorkActivityAreTurnedOffWhileItsReviewReadsItsSources()
            throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspaceId = prepared.item().workspaceId();
        var read = blockFirstFingerprintRead(prepared.item());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var published = executor.submit(() -> publish(prepared));
            awaitLatch(read.reading());
            var workspace = workspaces.findById(workspaceId).orElseThrow();
            workspace.getFeatures().setPracticeReviewEventEnabled(false);
            workspaces.saveAndFlush(workspace);
            read.release().countDown();
            published.get(30, TimeUnit.SECONDS);

            assertThat(read.seen()).hasValue(Fetch.FREE);
            var occasion = event(prepared);
            assertThat(occasion.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD);
            assertThat(reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId()))
                    .isEmpty();
        } finally {
            read.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldStartOneReviewWhenAnOccasionIsOfferedAgainWhileItsReviewReadsItsSources() throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var read = blockFirstFingerprintRead(item);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var published = executor.submit(() -> publish(prepared));
            awaitLatch(read.reading());
            var occasion = event(prepared);
            transactions.executeWithoutResult(ignored ->
                    publisher.publishEvent(new ItemEventOffered(item.workspaceId(), occasion.getId(), item.itemId())));
            var started = reviews.findByWorkspaceIdAndEventId(item.workspaceId(), occasion.getId())
                    .orElseThrow();
            read.release().countDown();
            published.get(30, TimeUnit.SECONDS);

            assertThat(read.seen()).hasValue(Fetch.FREE);
            assertThat(events.findById(occasion.getId())
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(ItemEventState.STARTED);
            assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(started.getId());
            // The overtaken offer finds the occasion decided and completes, so it is not sent again.
            assertThat(jdbc.queryForList(
                            "SELECT status FROM event_publication WHERE event_type=?"
                                    + " AND serialized_event::jsonb->>'eventId'=? AND completion_date IS NULL",
                            String.class,
                            ItemEventRecorded.class.getName(),
                            occasion.getId().toString()))
                    .isEmpty();
        } finally {
            read.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldOfferTheReviewRequestToTheAuthorOnlyWhileTheRequestItselfIsAccepted() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        long author = Objects.requireNonNull(authorScenario(prepared).account().getId());

        assertThat(actions.forReader(item.workspaceId(), author, item.itemId()))
                .containsExactly(new ItemActions.ItemAction("REQUEST_REVIEW", true, null));
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(actions.forReader(item.workspaceId(), author + 1_000_000, item.itemId()))
                .singleElement()
                .satisfies(action -> assertThat(action.allowed()).isFalse());

        assertThat(requests.request(item.workspaceId(), item.itemId(), author).status())
                .isEqualTo(ReviewRequestStatus.SUBMITTED);

        var refused = requests.request(item.workspaceId(), item.itemId(), author);
        assertThat(refused.status()).isEqualTo(ReviewRequestStatus.REFUSED);
        assertThat(actions.forReader(item.workspaceId(), author, item.itemId()))
                .containsExactly(new ItemActions.ItemAction(
                        "REQUEST_REVIEW",
                        false,
                        Objects.requireNonNull(refused.reasonLabel()).text()));
    }

    @Test
    void shouldRefuseAMembersRequestThatAnotherRequestOvertookWhileItReadItsSources() throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        long account = Objects.requireNonNull(authorScenario(prepared).account().getId());
        var read = blockFirstFingerprintRead(item);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> requests.request(item.workspaceId(), item.itemId(), account));
            awaitLatch(read.reading());
            var second = requests.request(item.workspaceId(), item.itemId(), account);
            // Keep the winning request queued past the wait so the duplicate check decides the race.
            outsideRequestCooldown(item.workspaceId(), Objects.requireNonNull(second.reviewId()));
            read.release().countDown();
            var overtaken = first.get(30, TimeUnit.SECONDS);

            assertThat(read.seen()).hasValue(Fetch.FREE);
            assertThat(second.status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
            assertThat(overtaken.status()).isEqualTo(ReviewRequestStatus.REFUSED);
            assertThat(overtaken.reason()).isEqualTo(ReviewRequestReason.CONCURRENT_DUPLICATE);
            assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(second.reviewId());
        } finally {
            read.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldQueueAPracticeWhoseCurrentResultEndsWhileTheEventReviewReadsItsSources() throws Exception {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED),
                ReadNeed.OPTIONAL);
        var item = prepared.item();
        corePractice(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED);
        var pushed = Objects.requireNonNull(transactions.execute(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            pull.setHeadRefOid("c".repeat(40));
            return ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(pull));
        }));
        var version = source.pin(item, null).version();
        // The practice that also reads the checks has a current result at the pushed version.
        var at = Instant.now().minusSeconds(30);
        var current = resultData.result(authorScenario(prepared), ResultOutcome.MET, at, at, version.value());
        recordSources(
                item, current.getReviewId(), current.getPracticeId(), Set.of(new SourceKind("scm.pull-request.core")));
        var read = blockFingerprintRead(item, kinds -> kinds.contains(PullRequestChecksRecord.KIND));
        var executor = Executors.newSingleThreadExecutor();
        try {
            var published = executor.submit(() -> transactions.executeWithoutResult(ignored ->
                    publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(pushed, context(prepared)))));
            awaitLatch(read.reading());
            jdbc.update(
                    "UPDATE result SET ended_at = now(), end_reason = 'WORK_CHANGED' WHERE id = ?", current.getId());
            read.release().countDown();
            published.get(30, TimeUnit.SECONDS);

            var occasion = events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                            item.workspaceId(),
                            item.itemId(),
                            ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value(),
                            version.value())
                    .map(OccasionHistory::of)
                    .orElseThrow();
            assertThat(occasion.getState()).isEqualTo(ItemEventState.STARTED);
            var review = reviews.findByWorkspaceIdAndEventId(item.workspaceId(), occasion.getId())
                    .orElseThrow();
            assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                            item.workspaceId(), review.getId()))
                    .filteredOn(member -> member.getPracticeId() == current.getPracticeId())
                    .singleElement()
                    .extracting(ReviewItem::getState)
                    .isEqualTo(ReviewItemState.LISTED);
        } finally {
            read.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldStartACommentRequestedReviewWhenTheChecksSettleWhileItReadsItsSources() throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(), ReadNeed.REQUIRED);
        var item = prepared.item();
        corePractice(prepared, ScmItemEvents.PULL_REQUEST_OPENED);
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        long repositoryId = Objects.requireNonNull(pull.getRepository()).getId();
        var context = Objects.requireNonNull(transactions.execute(status -> ProcessingContext.forWebhook(
                item.workspaceId(),
                repositories.findById(repositoryId).orElseThrow(),
                "completed",
                IdentityProviderType.GITHUB)));
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        Instant readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        checkRuns.observe(
                repositoryId,
                new HeadCheckRuns(head, List.of(checkRun("build", "in_progress", null)), true, readAt, null),
                context,
                EventSteps.untracked());
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var commenter = new PersonIdentity(providerId(author), Long.toString(author.getNativeId()), null);
        var read = blockFirstFingerprintRead(item);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var command = new ReviewRequest.CommentAnswer(IntegrationKind.GITHUB, nativeId(), null);
            var requested = executor.submit(() -> requests.requestByComment(
                    item.workspaceId(), item.itemId(), commenter, UUID.randomUUID(), command));
            awaitLatch(read.reading());
            checkRuns.observe(
                    repositoryId,
                    settled(
                            head,
                            List.of(checkRun("build", "success", readAt.plusSeconds(60))),
                            readAt.plusSeconds(60)),
                    context,
                    EventSteps.untracked());
            read.release().countDown();
            var outcome = requested.get(30, TimeUnit.SECONDS);

            assertThat(outcome.status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
            assertThat(reviews.findByIdAndWorkspaceId(Objects.requireNonNull(outcome.reviewId()), item.workspaceId())
                            .orElseThrow()
                            .command())
                    .contains(command);
            long readsChecks = practices
                    .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                    .orElseThrow()
                    .getId();
            assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                            item.workspaceId(), Objects.requireNonNull(outcome.reviewId())))
                    .filteredOn(member -> member.getPracticeId() == readsChecks)
                    .singleElement()
                    .extracting(ReviewItem::getState)
                    .isEqualTo(ReviewItemState.LISTED);
        } finally {
            read.release().countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void shouldStartAnOccasionInItsReviewsTransactionAndOnceWhenItIsOfferedAgain() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        // The review's own transaction starts its occasion, so no other offer or expiry can come between them.
        var recorded = service.request(ReviewRequest.builder()
                .workspaceId(item.workspaceId())
                .itemId(item.itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null))
                .origin(ReviewOrigin.EVENT)
                .eventId(occasion.getId())
                .practiceIds(List.of())
                .occasions(Set.of(prepared.name()))
                .build());
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        // The reaper expires only an open occasion, so a started one outlives its deadline.
        reaper.advance(clock.instant().plus(ledger.pendingLapseAfter()).plusSeconds(1));
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);

        transactions.executeWithoutResult(ignored ->
                publisher.publishEvent(new ItemEventOffered(item.workspaceId(), occasion.getId(), item.itemId())));

        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(recorded);
    }

    @Test
    void shouldWithholdAnOccasionWhoseAuthorizationWasReplacedAndCompleteItsPublication() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // A valid record whose authorization another connection replaced: the original cannot be read any more.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(evidence, '{integration,connectionId}', '987654321')"
                        + " WHERE id = ?",
                occasion.getId());
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), prepared.version(), occasion.getId()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));

        offerAgain(prepared, occasion);

        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        // The work itself did not change, so the stop names the unavailable original, never a changed version.
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(itemReviews(prepared)).isEmpty();
        // The stop is recorded and the publication completes, so neither the publication nor the occasion is sent
        // again.
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{sourceId}", "{work,sourceId}"})
    void shouldWithholdAnOccasionWhoseRetainedRecordNamesOtherWork(String path) {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // The record still reads, but it names other work, at its top or in its work: a corrupt record that only a
        // repair
        // helps.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(evidence, CAST(? AS text[]), '0') WHERE id = ?",
                path,
                occasion.getId());
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), prepared.version(), occasion.getId()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));

        offerAgain(prepared, occasion);

        // No retry repairs the record: the occasion is withheld with no usable record, and the publication completes.
        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldWithholdAnOccasionWhoseRetainedRecordPinsAnotherVersionThanItsOccasion() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // One hex digit of the retained digest changes. The occasion's own version, the base and the head stay.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(evidence, '{itemVersion}', to_jsonb("
                        + "left(evidence->>'itemVersion', -1) || CASE WHEN right(evidence->>'itemVersion', 1) = '0'"
                        + " THEN '1' ELSE '0' END)) WHERE id = ?",
                occasion.getId());
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), prepared.version(), occasion.getId()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));

        offerAgain(prepared, occasion);

        // No retry repairs the record: the occasion is withheld with no usable record, and the publication completes.
        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldWithholdAPinnedOccasionWhoseRetainedRecordPinsNoVersion() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // The record reads as an unpinned one, while the ledger pinned the occasion: a corrupt record that only a
        // repair
        // helps. A manual request still captures the current work.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(jsonb_set(jsonb_set(evidence, '{itemVersion}', 'null'),"
                        + " '{baseVersion}', 'null'), '{work,base}', 'null') WHERE id = ?",
                occasion.getId());
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), prepared.version(), occasion.getId()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));

        offerAgain(prepared, occasion);

        // No retry repairs the record: the occasion is withheld with no usable record, and the publication completes.
        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldRecordNoReviewWhenAnOlderOccasionOfItsWindowWasDecidedMeanwhile() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // The window named an older occasion that the reaper or another offer has decided since: it no longer selects.
        var decidedMeanwhile = UUID.randomUUID();

        assertThatThrownBy(() -> service.request(eventRequest(prepared, occasion, Set.of(decidedMeanwhile))))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.PRACTICES_CHANGED));
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.WAITING);
    }

    @Test
    void shouldStartAReplayedReviewsOwnOccasionThatItsSettlementLeftOpen() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        var recorded = service.request(eventRequest(prepared, occasion, Set.of()));
        // An earlier release recorded the review and stopped before its settlement committed.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET state = 'WAITING', reason = 'BUDGET_EXHAUSTED', decided_at = now() WHERE id = ?",
                        occasion.getId());

        assertThat(service.request(eventRequest(prepared, occasion, Set.of()))).isEqualTo(recorded);

        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(recorded);
    }

    /** The reaper's bulk update writes exactly the table's {@code EXPIRED} cell for each state. */
    @ParameterizedTest
    @EnumSource(ItemEventState.class)
    void shouldExpireAnOccasionPastItsDeadlineExactlyAsTheTableSays(ItemEventState state) {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        var initialReason = state == ItemEventState.RECORDED || state == ItemEventState.STARTED
                ? null
                : ReviewRequestReason.BUDGET_EXHAUSTED;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET state = ?, reason = ? WHERE id = ?",
                        state.name(),
                        initialReason == null ? null : initialReason.name(),
                        occasion.getId());

        var now = occasion.getOccurredAt().plus(ledger.pendingLapseAfter()).plusSeconds(1);
        reaper.advance(now);
        var expected = (OccasionSettlement.Next.Decide)
                OccasionSettlement.next(state, OccasionSettlement.Role.NEWEST, OccasionSettlement.Outcome.EXPIRED, null)
                        .orElse(new OccasionSettlement.Next.Decide(state, initialReason));
        var settled = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(settled.getState()).isEqualTo(expected.state());
        assertThat(settled.getReason()).isEqualTo(expected.reason());
    }

    private static ReviewRequest eventRequest(Prepared prepared, OccasionHistory occasion, Set<UUID> coalesced) {
        return ReviewRequest.builder()
                .workspaceId(prepared.item().workspaceId())
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null))
                .origin(ReviewOrigin.EVENT)
                .eventId(occasion.getId())
                .practiceIds(List.of())
                .occasions(Set.of(prepared.name()))
                .coalesced(coalesced)
                .build();
    }

    @Test
    void shouldRecordNoReviewForAnOccasionThatAConcurrentOfferDecidedFirst() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var occasion = waitingOccasion(prepared);
        // The other offer withheld the occasion after this one was admitted and pinned, before it took the lock.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET state = 'WITHHELD', reason = 'ITEM_NOT_VISIBLE' WHERE id = ?",
                        occasion.getId());

        assertThatThrownBy(() -> service.request(ReviewRequest.builder()
                        .workspaceId(item.workspaceId())
                        .itemId(item.itemId())
                        .kind(ReviewKind.ITEM)
                        .version(new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null))
                        .origin(ReviewOrigin.EVENT)
                        .eventId(occasion.getId())
                        .practiceIds(List.of())
                        .occasions(Set.of(prepared.name()))
                        .build()))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.REQUEST_CONFLICT));
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.WITHHELD);
    }

    @Test
    void shouldWithholdAPullRequestThatLeftTheIndexAsNotVisibleNeverAsGone() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // Withdrawal removes the pull request itself from the workspace index; it can still exist at the provider.
        jdbc.queryForList(
                "SELECT item_end(workspace_id, id, now()) FROM item WHERE id = ? AND workspace_id = ?",
                prepared.item().itemId(),
                prepared.item().workspaceId());

        offerAgain(prepared, occasion);

        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.ITEM_NOT_VISIBLE);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldLeaveAnOccasionOpenWhenAReviewDependencyIsMissingAndTheItemRemainsVisible() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        when(budget.canRequest(eq(prepared.item().workspaceId()), eq(ReviewKind.ITEM), isNull()))
                .thenThrow(new EntityNotFoundException("Review dependency"));

        offerAgain(prepared, occasion);

        var waiting = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(waiting.getReason()).isEqualTo(ReviewRequestReason.BUDGET_EXHAUSTED);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
        var wake = occasions.due(clock.instant().plusSeconds(301), Integer.MAX_VALUE).stream()
                .filter(pending -> occasion.getId().equals(pending.eventId()))
                .findFirst()
                .orElseThrow();

        // The source is available again. Recover from the row alone, then deliver the same wake after completion.
        doReturn(true).when(budget).canRequest(eq(prepared.item().workspaceId()), eq(ReviewKind.ITEM), isNull());
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(wake));
        assertThat(itemReviews(prepared))
                .singleElement()
                .satisfies(review -> assertThat(review.getEventId()).isEqualTo(occasion.getId()));
        assertThat(occasions.due(clock.instant().plusSeconds(301), Integer.MAX_VALUE))
                .doesNotContain(wake);
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(wake));
        assertThat(itemReviews(prepared)).hasSize(1);
    }

    @Test
    void shouldKeepAnOccasionWaitingWhenItsSelectedModelBecomesUnavailable() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspaceId = prepared.item().workspaceId();
        var occasion = waitingOccasion(prepared);
        var connection = LlmCatalogTestFixtures.connection("unavailable-" + UUID.randomUUID());
        connection.setEnabled(false);
        connection = context.getBean(LlmConnectionRepository.class).saveAndFlush(connection);
        var model = context.getBean(LlmModelRepository.class)
                .saveAndFlush(
                        LlmCatalogTestFixtures.model(connection, "unavailable-" + UUID.randomUUID(), "test-model"));
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspaceId);
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setInstanceModel(model);
        var route = RunModelPortFixtures.route(
                workspaceId,
                context.getBean(WorkspaceModelAssignmentRepository.class).saveAndFlush(binding),
                context.getBean(LlmModelResolver.class));
        var routing = mock(RunModelRoutes.class);
        when(routing.routeForPeople(eq(workspaceId), eq(RunModelUse.PRACTICE_REVIEW), anyList()))
                .thenReturn(Optional.of(route));
        var bindings = new ReviewModelBindingsAdapter(routing, reviewMethods, mock(MemberAiPreferences.class));
        when(models.models(eq(workspaceId), anyList()))
                .thenAnswer(call -> bindings.models(workspaceId, call.getArgument(1)));

        offerAgain(prepared, occasion);

        var waiting = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(waiting.getReason()).isEqualTo(ReviewRequestReason.MODEL_UNAVAILABLE);
        assertThat(waiting.getRetryAt()).isAfter(clock.instant());
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    /** The ledger offers a waiting occasion again, so the review starts by itself when the reason has gone. */
    @ParameterizedTest
    @EnumSource(
            value = ReviewRequestReason.class,
            names = {"COMMIT_AUTHOR_UNKNOWN", "COMMITS_UNREADABLE"})
    void shouldKeepAnOccasionWaitingUntilThePeopleOfItsCommitsAreKnown(ReviewRequestReason reason) {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        doReturn(Optional.of(reason)).when(reviewHold).hold(any(), any());
        publish(prepared);

        var waiting = event(prepared);
        assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(waiting.getReason()).isEqualTo(reason);
        assertThat(waiting.getRetryAt()).isAfter(clock.instant());
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(waiting)).isEmpty();

        doReturn(Optional.empty()).when(reviewHold).hold(any(), any());
        offerAgain(prepared, waiting);

        assertThat(events.findById(waiting.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(itemReviews(prepared)).hasSize(1);
    }

    @Test
    void shouldTellThePersonWhoAsksWhyTheirReviewCannotStart() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        doReturn(Optional.of(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN))
                .when(reviewHold)
                .hold(any(), any());

        var refusal = catchThrowableOfType(
                ReviewRequestRejected.class,
                () -> service.request(request(prepared)
                        .origin(ReviewOrigin.REQUEST)
                        .requestedById(memberAccount(prepared.item().workspaceId()))
                        .build()));

        assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
        assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);
        assertThat(refusal.getBody().getProperties())
                .containsEntry("label", ReviewRefusal.COMMIT_AUTHOR_UNKNOWN.label());
        assertThat(refusal.getBody().getDetail())
                .contains("Ask again after the next sync.")
                .doesNotContain("@");
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldStartNoJobForAnOccasionWhoseAuthorsAiChoiceKeepsEveryReadyModelFromTheWork() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspaceId = prepared.item().workspaceId();
        var occasion = waitingOccasion(prepared);
        when(models.models(eq(workspaceId), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        when(models.choiceExcludesReadyModel(eq(workspaceId), anyList())).thenReturn(true);

        offerAgain(prepared, occasion);

        // The event gives no reason, so nobody can tell the choice from it.
        var started = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(started.getState()).isEqualTo(ItemEventState.STARTED);
        assertThat(started.getReason()).isNull();
        var review = itemReviews(prepared).getFirst();
        assertThat(review.getStopReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(membersOf(workspaceId, Objects.requireNonNull(review.getId()))
                        .values())
                .extracting(ReviewItem::getState, ReviewItem::getReason)
                .containsExactly(tuple(ReviewItemState.WITHHELD, ReviewWithholdings.ROLE_UNAVAILABLE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id=?", Long.class, review.getId()))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReconcileACommittedReviewAfterWithdrawalUnlessExpiryWon(boolean expireFirst) {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var occasion = waitingOccasion(prepared);
        var recorded = service.request(eventRequest(prepared, occasion, Set.of()));
        // An earlier release recorded the review and stopped before settling its occasion.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET state='WAITING', reason='BUDGET_EXHAUSTED' WHERE workspace_id=? AND id=?",
                        item.workspaceId(),
                        occasion.getId());
        long repositoryId = Objects.requireNonNull(
                itemRows.findByIdAndWorkspaceId(Objects.requireNonNull(item.parentId()), item.workspaceId())
                        .orElseThrow()
                        .getSourceId());
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(
                new RepositoryWithdrawnFromWorkspaceEvent(item.workspaceId(), List.of(repositoryId))));
        assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow()
                        .getRemovedAt())
                .isNotNull();

        var afterDeadline =
                occasion.getOccurredAt().plus(ledger.pendingLapseAfter()).plusSeconds(1);
        if (expireFirst) reaper.advance(afterDeadline);
        offerAgain(prepared, occasion);
        var settled = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(settled.getState()).isEqualTo(expireFirst ? ItemEventState.EXPIRED : ItemEventState.STARTED);
        assertThat(settled.getReason()).isEqualTo(expireFirst ? ReviewRequestReason.PENDING_DEADLINE_EXCEEDED : null);
        assertThat(settled.getRetryAt()).isNull();

        reaper.advance(afterDeadline);
        offerAgain(prepared, occasion);
        var repeated =
                events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(repeated.getState()).isEqualTo(settled.getState());
        assertThat(repeated.getDecidedAt()).isEqualTo(settled.getDecidedAt());
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(recorded);
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldWithholdAPullRequestWhoseRepositoryIsNoLongerIndexedAsNotVisibleNeverAsGone() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        // The workspace stopped monitoring the repository; the pull request is still indexed and still exists.
        jdbc.queryForList(
                "SELECT item_end(workspace_id, id, now()) FROM item WHERE id = ? AND workspace_id = ?",
                Objects.requireNonNull(prepared.item().parentId()),
                prepared.item().workspaceId());

        offerAgain(prepared, occasion);

        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.ITEM_NOT_VISIBLE);
        assertThat(incompletePublications(occasion)).isEmpty();
    }

    @Test
    void shouldWithholdAnOccasionWhoseEvidenceIsTooLargeOnTheFirstAttemptWithoutARetry() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        when(budget.canRequest(eq(prepared.item().workspaceId()), eq(ReviewKind.ITEM), isNull()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.SOURCE_TOO_LARGE, "Repository tree is too large"));

        offerAgain(prepared, occasion);

        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.EVIDENCE_TOO_LARGE);
        assertThat(decided.getRetryAt()).isNull();
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();

        // A second attempt would find the budget open and start a review. The decided occasion makes none.
        when(budget.canRequest(eq(prepared.item().workspaceId()), eq(ReviewKind.ITEM), isNull()))
                .thenReturn(true);
        offerAgain(prepared, occasion);
        var repeated =
                events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(repeated.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(repeated.getDecidedAt()).isEqualTo(decided.getDecidedAt());
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldRetryAnOccasionWhoseCheckoutCouldNotBeVerified() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var occasion = waitingOccasion(prepared);
        when(budget.canRequest(eq(prepared.item().workspaceId()), eq(ReviewKind.ITEM), isNull()))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CHECKOUT_UNVERIFIED, "Checkout is not available"));

        offerAgain(prepared, occasion);

        var open = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(open.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(occasion)).isEmpty();
        assertThat(occasions.due(clock.instant().plusSeconds(301), Integer.MAX_VALUE))
                .anyMatch(wake -> occasion.getId().equals(wake.eventId()));
    }

    /** An occasion of the prepared work that waits with its version pinned, as one whose budget ran out does. */
    private OccasionHistory waitingOccasion(Prepared prepared) {
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        return occasion;
    }

    private void offerAgain(Prepared prepared, OccasionHistory occasion) {
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(new ItemEventOffered(
                prepared.item().workspaceId(), occasion.getId(), prepared.item().itemId())));
    }

    private List<@Nullable String> incompletePublications(OccasionHistory occasion) {
        return jdbc.queryForList(
                "SELECT status FROM event_publication WHERE event_type=?"
                        + " AND serialized_event::jsonb->>'eventId'=? AND completion_date IS NULL",
                String.class,
                ItemEventRecorded.class.getName(),
                occasion.getId().toString());
    }

    /** A second practice of the prepared work: about nobody, selected on {@code on}, reading only the core record. */
    private void corePractice(Prepared prepared, ItemEventName on) {
        var original =
                DefinitionTestFixtures.definition(ScmItemEvents.PULL_REQUEST, "Name the change", "Name it.", null);
        var definition = new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of(on), Map.of()),
                original.appliesWhen(),
                null,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance());
        versions.create(new PracticeVersionService.NewPractice(
                prepared.item().workspaceId(), "core-only", ScmItemEvents.PULL_REQUEST, definition, null, 1, null));
    }

    /** Whether a provider read ran in a transaction, and whether the workspace row was locked at it. */
    private record Fetch(boolean transaction, boolean workspaceLocked) {
        static final Fetch FREE = new Fetch(false, false);
    }

    /** Records each source read and the first occasion pin of the item, which can fetch from the provider. */
    private List<Fetch> observeFetches(ItemRef item) {
        var fetches = new CopyOnWriteArrayList<Fetch>();
        var pinned = new AtomicBoolean();
        doAnswer(call -> {
                    fetches.add(fetch(item.workspaceId()));
                    return call.callRealMethod();
                })
                .when(productItems)
                .read(argThat(ref -> ref != null && ref.itemId() == item.itemId()), any(), any(), isNull());
        doAnswer(call -> {
                    // The write pins the item once more under the workspace row. That pin reads only stored rows.
                    if (pinned.compareAndSet(false, true)) fetches.add(fetch(item.workspaceId()));
                    return call.callRealMethod();
                })
                .when(productItems)
                .pinOccasion(argThat(ref -> ref != null && ref.itemId() == item.itemId()), any(), any());
        return fetches;
    }

    private record BlockedRead(CountDownLatch reading, CountDownLatch release, AtomicReference<Fetch> seen) {}

    /** The first source read of the item records its fetch and waits for {@code release}; later reads run at once. */
    private BlockedRead blockFirstFingerprintRead(ItemRef item) {
        return blockFingerprintRead(item, kinds -> true);
    }

    /** The first source read of the item for matching sources records its fetch and waits for {@code release}. */
    private BlockedRead blockFingerprintRead(ItemRef item, Predicate<Set<SourceKind>> sources) {
        var read = new BlockedRead(new CountDownLatch(1), new CountDownLatch(1), new AtomicReference<>());
        var calls = new AtomicInteger();
        doAnswer(call -> {
                    Set<SourceKind> kinds = call.getArgument(1);
                    if (sources.test(kinds) && calls.getAndIncrement() == 0) {
                        read.seen().set(fetch(item.workspaceId()));
                        read.reading().countDown();
                        awaitLatch(read.release());
                    }
                    return call.callRealMethod();
                })
                .when(productItems)
                .read(argThat(ref -> ref != null && ref.itemId() == item.itemId()), any(), any(), isNull());
        return read;
    }

    private Fetch fetch(long workspaceId) {
        var other = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        boolean locked;
        try {
            other.executeWithoutResult(ignored -> jdbc.queryForObject(
                    "SELECT id FROM workspace WHERE id = ? FOR UPDATE NOWAIT", Long.class, workspaceId));
            locked = false;
        } catch (PessimisticLockingFailureException held) {
            locked = true;
        }
        return new Fetch(TransactionSynchronizationManager.isActualTransactionActive(), locked);
    }

    /** What an admin who did not write the work can do with it. */
    private List<ItemActions.ItemAction> actionsForAnAdmin(Prepared prepared) {
        long workspace = prepared.item().workspaceId();
        var holder = source.pin(prepared.item(), prepared.version())
                .roles()
                .getFirst()
                .identity();
        var admin = users.saveAndFlush(TestUserFactory.createUser(
                nativeId(),
                "admin-" + UUID.randomUUID(),
                providers.findById(holder.providerId()).orElseThrow()));
        TestUserFactory.ensureAccountForUser(accounts, identities, admin);
        long account = account(admin);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,role_source,joined_at) VALUES (?,?,'ADMIN','PERSON',now())",
                workspace,
                account);
        WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(
                workspaces.findById(workspace).orElseThrow(), Set.of(Membership.WorkspaceRole.ADMIN), null));
        try {
            return actions.forReader(workspace, account, prepared.item().itemId());
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    /** The author of the prepared pull request, whose practice the fixture reviews. */
    private ReviewIntegrationData.Scenario authorScenario(Prepared prepared) {
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        return new ReviewIntegrationData.Scenario(
                workspaces.findById(item.workspaceId()).orElseThrow(),
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
    }

    @Test
    void shouldCarryWhatAReplacedQueuedReviewSelectedIntoTheReviewOfTheNewerHead() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long everyPush = practices
                .findByWorkspaceIdAndSlug(prepared.item().workspaceId(), "event-test")
                .orElseThrow()
                .getId();
        long onlyWhenOpened = practiceOnlyWhenOpened(prepared);
        long workspace = prepared.item().workspaceId();
        publish(prepared);
        var stale = itemReviews(prepared).getFirst();
        assertThat(membersOf(workspace, stale.getId())).containsOnlyKeys(everyPush, onlyWhenOpened);

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        var pushed = occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED);
        // The push's window replaced the queued review at once, so the push did not wait for its claim.
        assertThat(pushed.getReason()).isNotEqualTo(ReviewRequestReason.REVIEW_IN_PROGRESS);
        assertThat(replaced(workspace, stale.getId())).isFalse();
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||cancellation_reason FROM review_job WHERE review_id=?",
                        String.class,
                        stale.getId()))
                .allSatisfy(job -> assertThat(job).isEqualTo("CANCELLED/REPLACED"));

        var replaced = reviews.findById(stale.getId()).orElseThrow();
        assertThat(replaced.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(replaced.getStopReason()).isEqualTo(ReviewStopReason.REPLACED);
        assertThat(replaced.getCompletedAt()).isNotNull();
        assertThat(membersOf(workspace, stale.getId()).values()).allSatisfy(member -> {
            assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
            assertThat(member.getReason()).isEqualTo("REPLACED");
        });
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT status||'/'||reason FROM review_practice WHERE review_id=?",
                        String.class,
                        stale.getId()))
                .containsExactly("WITHHELD/REPLACED");

        closeWindows(prepared);

        // The push alone selects one practice. The review of its head also runs what the replaced one still owed.
        var next =
                reviews
                        .findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                                workspace, prepared.item().itemId())
                        .stream()
                        .filter(review -> !review.getId().equals(stale.getId()))
                        .findFirst()
                        .orElseThrow();
        assertThat(next.getStatus()).isEqualTo(ReviewStatus.QUEUED);
        assertThat(next.getItemVersion()).isEqualTo(pushed.getItemVersion()).isNotEqualTo(stale.getItemVersion());
        assertThat(membersOf(workspace, next.getId())).containsOnlyKeys(everyPush, onlyWhenOpened);
        assertThat(membersOf(workspace, next.getId()).values())
                .allSatisfy(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED));

        // Only a replaced review carries its practices: the next review's own memberships now decide.
        jdbc.update(
                "UPDATE review SET status='CANCELLED', stop_reason='CANCELLED', completed_at=now() WHERE id=?",
                next.getId());
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(120)));
        closeWindows(prepared);
        var after = reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        workspace, prepared.item().itemId())
                .getFirst();
        assertThat(after.getId()).isNotIn(stale.getId(), next.getId());
        assertThat(membersOf(workspace, after.getId())).containsOnlyKeys(everyPush);
    }

    @Test
    void shouldMeasureAPracticeInFeedbackModeOffAtAMilestoneButNotOnAPushUntilItsFeedbackReachesSomeone() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long delivering = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        long off = practiceOn(
                prepared,
                "off-on-every-push",
                List.of(ScmItemEvents.PULL_REQUEST_OPENED, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED),
                FeedbackMode.OFF);

        // Opened is a milestone: it measures the practice in Off too.
        publish(prepared);
        var opened = newestReview(prepared);
        assertThat(membersOf(workspace, opened.getId())).containsOnlyKeys(delivering, off);
        cancel(opened.getId());

        // A push measures only the practice whose feedback reaches someone.
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        var pushed = newestReview(prepared);
        assertThat(pushed.getId()).isNotEqualTo(opened.getId());
        assertThat(membersOf(workspace, pushed.getId())).containsOnlyKeys(delivering);
        cancel(pushed.getId());

        // Its feedback reaches someone again: the next push measures it.
        setFeedbackMode(off, FeedbackMode.AUTOMATIC);
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(120)));
        closeWindows(prepared);
        var afterChange = newestReview(prepared);
        assertThat(afterChange.getId()).isNotIn(opened.getId(), pushed.getId());
        assertThat(membersOf(workspace, afterChange.getId())).containsOnlyKeys(delivering, off);
        cancel(afterChange.getId());

        // On request feedback reaches the person who asks, so a push measures it for the newest head.
        setFeedbackMode(off, FeedbackMode.ON_REQUEST);
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "e".repeat(40), Instant.now().plusSeconds(180)));
        closeWindows(prepared);
        var onRequest = newestReview(prepared);
        assertThat(onRequest.getId()).isNotIn(opened.getId(), pushed.getId(), afterChange.getId());
        assertThat(membersOf(workspace, onRequest.getId())).containsOnlyKeys(delivering, off);
    }

    @Test
    void shouldWithholdAPushWhoseEverySelectedPracticeIsOffAndKeepAnOffPracticeThatReviewsOnNoMilestone() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long opensAndPushes = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        setFeedbackMode(opensAndPushes, FeedbackMode.OFF);
        publish(prepared);
        var opened = newestReview(prepared);
        assertThat(membersOf(workspace, opened.getId())).containsOnlyKeys(opensAndPushes);
        cancel(opened.getId());

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        // The push also records the edit of its head; the newest occasion of the window decides for both.
        assertThat(itemEvents(prepared))
                .filteredOn(event -> !event.getName().equals(ScmItemEvents.PULL_REQUEST_OPENED.value()))
                .allSatisfy(event -> assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD))
                .extracting(OccasionHistory::getReason)
                .contains(ReviewRequestReason.FEEDBACK_MODE_OFF);
        assertThat(newestReview(prepared).getId()).isEqualTo(opened.getId());

        // A practice that reviews only on pushes has no milestone to wait for: a push still measures it in Off.
        long onlyPushes = practiceOn(
                prepared, "off-only-on-push", List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED), FeedbackMode.OFF);
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(120)));
        closeWindows(prepared);
        var next = newestReview(prepared);
        assertThat(next.getId()).isNotEqualTo(opened.getId());
        assertThat(membersOf(workspace, next.getId())).containsOnlyKeys(onlyPushes);
    }

    /**
     * A push that replaces a queued milestone review replaces only what the review of the push measures. A practice in
     * feedback mode Off waits for the next milestone, so its own sources moved, and it is never called replaced.
     */
    @Test
    void shouldReplaceOnlyThePracticesThatTheReviewOfANewerPushMeasures() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long delivering = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        long off = practiceOn(
                prepared,
                "off-on-every-push",
                List.of(ScmItemEvents.PULL_REQUEST_OPENED, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED),
                FeedbackMode.OFF);
        publish(prepared);
        var stale = newestReview(prepared);
        assertThat(membersOf(workspace, stale.getId())).containsOnlyKeys(delivering, off);

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        // The newer occasion's window replaced the queued review at once: nothing is left for its claim to replace.
        assertThat(replaced(workspace, stale.getId())).isFalse();

        var members = membersOf(workspace, stale.getId());
        assertThat(reasonOf(members, delivering)).isEqualTo("REPLACED");
        assertThat(reasonOf(members, off)).isEqualTo("SOURCES_MOVED");
        assertThat(jdbc.queryForList(
                        "SELECT practice_id||':'||status||'/'||reason FROM review_practice WHERE review_id=?",
                        String.class,
                        stale.getId()))
                .containsExactlyInAnyOrder(delivering + ":WITHHELD/REPLACED", off + ":WITHHELD/SOURCES_MOVED");
        assertThat(reviews.findById(stale.getId()).orElseThrow().getStopReason())
                .isEqualTo(ReviewStopReason.REPLACED);

        // The review of the push measures the replaced practice, and the one in Off stays owed.
        closeWindows(prepared);
        var pushed = newestReview(prepared);
        assertThat(pushed.getId()).isNotEqualTo(stale.getId());
        assertThat(membersOf(workspace, pushed.getId())).containsOnlyKeys(delivering);
        assertThat(jdbc.queryForList(
                        "SELECT practice_id FROM review_practice WHERE review_id=?", Long.class, pushed.getId()))
                .containsExactly(delivering);

        // Another push carries it no further. The next milestone measures it.
        cancel(pushed.getId());
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(120)));
        closeWindows(prepared);
        var again = newestReview(prepared);
        assertThat(membersOf(workspace, again.getId())).containsOnlyKeys(delivering);
        cancel(again.getId());
        deliver(
                prepared,
                "ready_for_review",
                pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(180)));
        closeWindows(prepared);
        var ready = newestReview(prepared);
        assertThat(ready.getId()).isNotIn(stale.getId(), pushed.getId(), again.getId());
        assertThat(membersOf(workspace, ready.getId())).containsKey(off);
    }

    @Test
    void shouldEndAReviewWhoseEveryPracticeWaitsForAMilestoneWithSourcesMovedWhenAPushReplacesIt() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long off = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        setFeedbackMode(off, FeedbackMode.OFF);
        publish(prepared);
        var stale = newestReview(prepared);

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        // The newer occasion's window replaced the queued review at once: nothing is left for its claim to replace.
        assertThat(replaced(workspace, stale.getId())).isFalse();

        var ended = reviews.findById(stale.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(ended.getStopReason()).isEqualTo(ReviewStopReason.SOURCES_MOVED);
        assertThat(reasonOf(membersOf(workspace, stale.getId()), off)).isEqualTo("SOURCES_MOVED");

        // The push replaced the review at once. It measures nothing and starts no review.
        closeWindows(prepared);
        assertThat(itemEvents(prepared))
                .filteredOn(event -> !event.getName().equals(ScmItemEvents.PULL_REQUEST_OPENED.value()))
                .allSatisfy(event -> assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD))
                .extracting(OccasionHistory::getReason)
                .contains(ReviewRequestReason.FEEDBACK_MODE_OFF);
        assertThat(newestReview(prepared).getId()).isEqualTo(stale.getId());
    }

    @Test
    void shouldReplaceEveryPracticeOfAQueuedReviewWhenANewerMilestoneWaits() {
        var prepared =
                prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_READY));
        long workspace = prepared.item().workspaceId();
        long delivering = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        long off = practiceOn(
                prepared,
                "off-when-ready",
                List.of(ScmItemEvents.PULL_REQUEST_OPENED, ScmItemEvents.PULL_REQUEST_READY),
                FeedbackMode.OFF);
        publish(prepared);
        var stale = newestReview(prepared);

        deliver(
                prepared,
                "ready_for_review",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        // The newer occasion's window replaced the queued review at once: nothing is left for its claim to replace.
        assertThat(replaced(workspace, stale.getId())).isFalse();

        assertThat(reviews.findById(stale.getId()).orElseThrow().getStopReason())
                .isEqualTo(ReviewStopReason.REPLACED);
        var members = membersOf(workspace, stale.getId());
        assertThat(reasonOf(members, delivering)).isEqualTo("REPLACED");
        assertThat(reasonOf(members, off)).isEqualTo("REPLACED");
    }

    /**
     * A title edit at the same head replaces a queued review, whose practices it takes over. The replaced review asks for
     * no follow-up, as the edit moved the work to a new version. The edit's review is the last at its version to end:
     * it alone asks for the follow-up of what it left unmeasured, once.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskForAFollowUpOnlyAfterTheLastEventAtTheEditedVersionHasADecision(boolean listenerPending) {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_EDITED));
        var item = prepared.item();
        long workspace = item.workspaceId();
        long delivering = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        publish(prepared);
        var stale = newestReview(prepared);
        assertThat(membersOf(workspace, stale.getId())).containsOnlyKeys(delivering);

        // The author retitles the pull request. The head commit stays.
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            pull.setTitle("A retitled change");
            pulls.saveAndFlush(pull);
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(pull),
                    Set.of("title"),
                    new EventContext(
                            UUID.randomUUID(),
                            Instant.now(),
                            workspace,
                            null,
                            DataSource.WEBHOOK,
                            "edited",
                            UUID.randomUUID().toString(),
                            IdentityProviderType.GITHUB,
                            Objects.requireNonNull(pull.getAuthor()).getId())));
        });
        closeWindows(prepared);
        // The newer occasion's window replaced the queued review at once: nothing is left for its claim to replace.
        assertThat(replaced(workspace, stale.getId())).isFalse();
        assertThat(reasonOf(membersOf(workspace, stale.getId()), delivering)).isEqualTo("REPLACED");
        assertThat(followUps(prepared)).as("the replaced review asks for none").isEmpty();

        closeWindows(prepared);
        var edited = newestReview(prepared);
        assertThat(edited.getId()).isNotEqualTo(stale.getId());
        assertThat(edited.getItemVersion()).isNotEqualTo(stale.getItemVersion());
        assertThat(ScmVersion.reviewedHead(new ItemVersion(
                        Objects.requireNonNull(edited.getItemVersion()),
                        prepared.version().baseVersion())))
                .isEqualTo(ScmVersion.reviewedHead(prepared.version()));
        assertThat(membersOf(workspace, edited.getId())).containsOnlyKeys(delivering);

        // The event has committed, but its listener has not opened the review occasion yet.
        if (listenerPending) {
            jdbc.update("""
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES (gen_random_uuid(),?,?,'scm.pull_request.ready',?,now(),'WEBHOOK')
                """, workspace, item.itemId(), edited.getItemVersion());
        }
        // The edit's review ends before it measures the practice.
        transactions.executeWithoutResult(ignored -> closure.close(
                reviews.findById(edited.getId()).orElseThrow(),
                ReviewStatus.PARTIAL,
                ReviewStopReason.EXECUTION_INCOMPLETE,
                Instant.now()));

        assertThat(reasonOf(membersOf(workspace, edited.getId()), delivering)).isEqualTo("NOT_RUN");
        if (listenerPending) {
            assertThat(followUps(prepared)).isEmpty();
            return;
        }
        assertThat(followUps(prepared))
                .singleElement()
                .extracting(OccasionHistory::getItemVersion)
                .isEqualTo(edited.getItemVersion());
    }

    /** The follow-up occasions of the prepared item: what a review that ended owing practices asked for. */
    private List<OccasionHistory> followUps(Prepared prepared) {
        return itemEvents(prepared).stream()
                .filter(event -> event.getName()
                        .equals(ItemEventName.carried(prepared.item().kind()).value()))
                .toList();
    }

    @Test
    void shouldFinishAnOffPracticeThatItsVersionOwesOnTheChecksEvent() {
        var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(), ReadNeed.REQUIRED);
        long workspace = prepared.item().workspaceId();
        long off = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        setFeedbackMode(off, FeedbackMode.OFF);
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.observeHeadChecks(Objects.requireNonNull(pull.getHeadRefOid()), CheckState.PENDING, true);
            pulls.saveAndFlush(pull);
        });
        publish(prepared);
        var opened = newestReview(prepared);
        assertThat(reasonOf(membersOf(workspace, opened.getId()), off)).isEqualTo("CHECKS_PENDING");

        // The checks event continues, but this version still owes the practice: it finishes the milestone's
        // measurement.
        settleChecks(prepared);
        var checks = occasion(prepared, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED);
        assertThat(checks.getState()).isEqualTo(ItemEventState.STARTED);
        var measured =
                reviews.findByWorkspaceIdAndEventId(workspace, checks.getId()).orElseThrow();
        assertThat(membersOf(workspace, measured.getId())).containsOnlyKeys(off);
    }

    /**
     * A queued milestone review that lists only practices in feedback mode Off shares no practice with a push that
     * selects only delivering practices. The push still waits for it, so its claim replaces it and no sandbox starts on
     * the old head.
     */
    @Test
    void shouldReplaceAQueuedReviewOfOnlyOffPracticesWhenAPushSelectsOthers() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long off = practices
                .findByWorkspaceIdAndSlug(workspace, "event-test")
                .orElseThrow()
                .getId();
        setFeedbackMode(off, FeedbackMode.OFF);
        long onPush = practiceOn(
                prepared, "delivers-on-push", List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED), FeedbackMode.AUTOMATIC);
        publish(prepared);
        var stale = newestReview(prepared);
        assertThat(membersOf(workspace, stale.getId())).containsOnlyKeys(off);

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        // The push's window replaced the queued review at once instead of waiting for its claim.
        assertThat(replaced(workspace, stale.getId())).isFalse();
        var ended = reviews.findById(stale.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(ended.getStopReason()).isEqualTo(ReviewStopReason.SOURCES_MOVED);

        closeWindows(prepared);
        var pushed = newestReview(prepared);
        assertThat(pushed.getId()).isNotEqualTo(stale.getId());
        assertThat(membersOf(workspace, pushed.getId())).containsOnlyKeys(onPush);
    }

    @Test
    void shouldDecideACloseAtOnceWhileAnEventReviewOfTheItemWaitsToStart() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspace = prepared.item().workspaceId();
        long onClose = practiceOn(
                prepared, "delivers-on-close", List.of(ScmItemEvents.PULL_REQUEST_CLOSED), FeedbackMode.AUTOMATIC);
        publish(prepared);
        var queued = newestReview(prepared);
        assertThat(queued.getStatus()).isEqualTo(ReviewStatus.QUEUED);

        // A close never joins a window, so it cannot replace the queued review and does not wait for it.
        deliver(
                prepared,
                "closed",
                pullRequestPayload(prepared, "b".repeat(40), Instant.now().plusSeconds(60), null, "closed"));
        var closed = occasion(prepared, ScmItemEvents.PULL_REQUEST_CLOSED);
        assertThat(closed.getState()).as("reason %s", closed.getReason()).isEqualTo(ItemEventState.STARTED);
        var review =
                reviews.findByWorkspaceIdAndEventId(workspace, closed.getId()).orElseThrow();
        assertThat(membersOf(workspace, review.getId())).containsOnlyKeys(onClose);
    }

    @Test
    void shouldNotHoldAPushForAReviewThatAlreadyStartedAndWaitsAgain() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspace = prepared.item().workspaceId();
        long onPush = practiceOn(
                prepared, "delivers-on-push", List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED), FeedbackMode.AUTOMATIC);
        publish(prepared);
        var requeued = newestReview(prepared);
        // It started once and waits again, as after a lost lease: its claim no longer replaces it.
        jdbc.update(
                "UPDATE review SET checks = checks || jsonb_build_object('startedAt', now()) WHERE id=?",
                requeued.getId());
        assertThat(reviews.findById(requeued.getId()).orElseThrow().getStatus()).isEqualTo(ReviewStatus.QUEUED);

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        var pushed = newestReview(prepared);
        assertThat(pushed.getId()).isNotEqualTo(requeued.getId());
        assertThat(membersOf(workspace, pushed.getId())).containsOnlyKeys(onPush);
    }

    @Test
    void shouldMeasureAPracticeRefusedAtStartOnTheNextEdgeThatDoesNotSelectIt() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long everyPush = practices
                .findByWorkspaceIdAndSlug(prepared.item().workspaceId(), "event-test")
                .orElseThrow()
                .getId();
        long onlyWhenOpened = practiceOnlyWhenOpened(prepared);
        long workspace = prepared.item().workspaceId();
        publish(prepared);
        var refused = itemReviews(prepared).getFirst();
        assertThat(membersOf(workspace, refused.getId())).containsOnlyKeys(everyPush, onlyWhenOpened);
        // Practice start could not verify the sources, as when the mirror sync failed, and the review ended.
        jdbc.update(
                "UPDATE review_item SET state='WITHHELD', reason='READINESS_REFUSED', attempted_at=now()"
                        + " WHERE review_id=? AND practice_id=?",
                refused.getId(),
                onlyWhenOpened);
        jdbc.update(
                "UPDATE review_item SET state='WITHHELD', reason='EXECUTION_INCOMPLETE', attempted_at=now()"
                        + " WHERE review_id=? AND practice_id=?",
                refused.getId(),
                everyPush);
        jdbc.update(
                "UPDATE review SET status='PARTIAL', stop_reason='READINESS_REFUSED', completed_at=now() WHERE id=?",
                refused.getId());

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);

        // The push alone selects one practice; the review of its head also measures the one refused at start.
        var next = reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        workspace, prepared.item().itemId())
                .getFirst();
        assertThat(next.getId()).isNotEqualTo(refused.getId());
        assertThat(membersOf(workspace, next.getId())).containsOnlyKeys(everyPush, onlyWhenOpened);
    }

    @Test
    void shouldLeaveAQueuedReviewWhenNoNewerOccasionMovedTheWork() {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED));
        long workspace = prepared.item().workspaceId();
        publish(prepared);
        var queued = itemReviews(prepared).getFirst();

        assertThat(replaced(workspace, queued.getId())).isFalse();

        // An occasion at the same version leaves the review's input as it was.
        settleChecks(prepared);
        assertThat(decisions.open(workspace, prepared.item().itemId()))
                .singleElement()
                .satisfies(open -> assertThat(open.itemVersion()).isEqualTo(queued.getItemVersion()));
        assertThat(replaced(workspace, queued.getId())).isFalse();
        assertThat(reviews.findById(queued.getId()).orElseThrow().getStatus()).isEqualTo(ReviewStatus.QUEUED);
    }

    @Test
    void shouldLeaveAPersonsRequestedReviewWhenTheWorkMoves() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        var requested = service.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(prepared.version())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(memberAccount(workspace))
                .practiceIds(List.of())
                .build());
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        assertThat(occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED).getReason())
                .isEqualTo(ReviewRequestReason.REVIEW_IN_PROGRESS);

        assertThat(replaced(workspace, requested)).isFalse();
        assertThat(reviews.findById(requested).orElseThrow().getStatus()).isEqualTo(ReviewStatus.QUEUED);
    }

    private boolean replaced(long workspace, UUID review) {
        return transactions.execute(ignored -> starts.replaceByNewerOccasion(workspace, review)) != null;
    }

    private long memberAccount(long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT account_id FROM membership WHERE workspace_id=? LIMIT 1", Long.class, workspace));
    }

    private Map<Long, ReviewItem> membersOf(long workspace, UUID review) {
        return memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, review).stream()
                .collect(Collectors.toMap(ReviewItem::getPracticeId, member -> member));
    }

    /** A practice that an opened pull request selects and a push does not. */
    private long practiceOnlyWhenOpened(Prepared prepared) {
        long workspace = prepared.item().workspaceId();
        var original = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Describe the work", "Explain the work.", null);
        var definition = new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_OPENED), Map.of()),
                original.appliesWhen(),
                AboutRole.AUTHOR,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance());
        versions.create(new PracticeVersionService.NewPractice(
                workspaces.findById(workspace).orElseThrow().getId(),
                "only-when-opened",
                ScmItemEvents.PULL_REQUEST,
                definition,
                null,
                0,
                memberAccount(workspace)));
        return practices
                .findByWorkspaceIdAndSlug(workspace, "only-when-opened")
                .orElseThrow()
                .getId();
    }

    /** A practice of the pull request that reviews on {@code events}, with its own feedback mode. */
    private long practiceOn(Prepared prepared, String slug, List<ItemEventName> events, FeedbackMode mode) {
        long workspace = prepared.item().workspaceId();
        var original = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Describe the work", "Explain the work.", null);
        var definition = new PracticeDefinition(
                original.name(),
                new ReviewOn(events, Map.of()),
                original.appliesWhen(),
                AboutRole.AUTHOR,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance());
        versions.create(new PracticeVersionService.NewPractice(
                workspace, slug, ScmItemEvents.PULL_REQUEST, definition, null, 0, memberAccount(workspace)));
        var practice = practices.findByWorkspaceIdAndSlug(workspace, slug).orElseThrow();
        practice.setFeedbackMode(mode);
        return practices.saveAndFlush(practice).getId();
    }

    private static @Nullable String reasonOf(Map<Long, ReviewItem> members, long practice) {
        return Objects.requireNonNull(members.get(practice)).getReason();
    }

    private void setFeedbackMode(long practiceId, FeedbackMode mode) {
        var practice = practices.findById(practiceId).orElseThrow();
        practice.setFeedbackMode(mode);
        practices.saveAndFlush(practice);
    }

    private void cancel(UUID review) {
        jdbc.update(
                "UPDATE review SET status='CANCELLED', stop_reason='CANCELLED', completed_at=now() WHERE id=?", review);
    }

    private Review newestReview(Prepared prepared) {
        return itemReviews(prepared).getFirst();
    }

    @Test
    void shouldReviewALateFirstReadyDeliveryOnceWhenAPushWasStoredBeforeIt() {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_READY, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        var ready = pullRequestPayload(prepared, "b".repeat(40), Instant.now().plusSeconds(60));
        var synchronize =
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(120));

        // The ready delivery failed in a broker stall; the push after it was stored first.
        deliver(prepared, "synchronize", synchronize);
        deliver(prepared, "ready_for_review", ready);
        var occasions = itemEvents(prepared);
        var admitted = itemReviews(prepared).stream().map(Review::getId).toList();
        // A push also records the edit of its head. The first occasion's review is still queued and measures the
        // practice, so the later occasion waits for it instead of starting a second review.
        assertThat(occasions)
                .extracting(OccasionHistory::getName)
                .containsOnlyOnce(
                        ScmItemEvents.PULL_REQUEST_READY.value(), ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value());
        assertThat(admitted).hasSize(1);
        assertThat(occasions)
                .filteredOn(occasion -> occasion.getState() == ItemEventState.WAITING)
                .extracting(OccasionHistory::getReason)
                .containsOnly(ReviewRequestReason.REVIEW_IN_PROGRESS);
        long jobsBefore = jobs(prepared);

        deliver(prepared, "ready_for_review", ready);

        assertThat(itemEvents(prepared))
                .extracting(OccasionHistory::getId)
                .containsExactlyInAnyOrderElementsOf(
                        occasions.stream().map(OccasionHistory::getId).toList());
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactlyInAnyOrderElementsOf(admitted);
        assertThat(jobs(prepared)).isEqualTo(jobsBefore);
        // The late ready names the work as it is now, the push's head.
        assertThat(occasions)
                .filteredOn(occasion -> occasion.getName().equals(ScmItemEvents.PULL_REQUEST_READY.value()))
                .singleElement()
                .extracting(OccasionHistory::getItemVersion)
                .isEqualTo(occasions.stream()
                        .filter(occasion -> occasion.getName().equals(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value()))
                        .findFirst()
                        .orElseThrow()
                        .getItemVersion());
    }

    @Test
    void shouldRecordAPushBackToAnEarlierHeadButNotItsReplay() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        String first = "b".repeat(40);
        String second = "c".repeat(40);
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, first, Instant.now().plusSeconds(60)),
                null);
        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, second, Instant.now().plusSeconds(120)),
                first);

        // The developer restores the first head after an edit; the work differs from the first push.
        var restored = pullRequestPayload(prepared, first, Instant.now().plusSeconds(180), "Restored title");
        deliver(prepared, "synchronize", restored, second);
        var pushes = synchronizedOccasions(prepared);
        deliver(prepared, "synchronize", restored, second);

        assertThat(pushes).hasSize(3);
        assertThat(pushes).extracting(OccasionHistory::getItemVersion).doesNotHaveDuplicates();
        assertThat(synchronizedOccasions(prepared))
                .extracting(OccasionHistory::getId)
                .containsExactlyInAnyOrderElementsOf(
                        pushes.stream().map(OccasionHistory::getId).toList());
    }

    @Test
    void shouldApplyTwoPushesOfOneSecondInOrder() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        String start = storedHead(prepared);
        Instant second = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS);

        deliver(prepared, "synchronize", pullRequestPayload(prepared, "b".repeat(40), second), start);
        deliver(prepared, "synchronize", pullRequestPayload(prepared, "c".repeat(40), second), "b".repeat(40));

        assertThat(storedHead(prepared)).isEqualTo("c".repeat(40));
        assertThat(synchronizedOccasions(prepared)).hasSize(2);
    }

    @Test
    void shouldKeepTheLaterHeadWhenTheEarlierPushOfOneSecondArrivesLast() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        String start = storedHead(prepared);
        Instant second = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS);

        deliver(prepared, "synchronize", pullRequestPayload(prepared, "c".repeat(40), second), "b".repeat(40));
        deliver(prepared, "synchronize", pullRequestPayload(prepared, "b".repeat(40), second), start);

        assertThat(storedHead(prepared)).isEqualTo("c".repeat(40));
        assertThat(synchronizedOccasions(prepared)).hasSize(1);
    }

    private String storedHead(Prepared prepared) {
        var pull = Objects.requireNonNull(transactions.execute(
                ignored -> pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                        .orElseThrow()));
        return Objects.requireNonNull(pull.getHeadRefOid());
    }

    private List<OccasionHistory> synchronizedOccasions(Prepared prepared) {
        return itemEvents(prepared).stream()
                .filter(occasion -> occasion.getName().equals(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value()))
                .toList();
    }

    private long jobs(Prepared prepared) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM review_job j JOIN review r ON r.id = j.review_id"
                        + " WHERE r.workspace_id = ? AND r.item_id = ?",
                Long.class,
                prepared.item().workspaceId(),
                prepared.item().itemId()));
    }

    private GitHubPullRequestDTO pullRequestPayload(Prepared prepared, String head, Instant updatedAt) {
        return pullRequestPayload(prepared, head, updatedAt, null);
    }

    private GitHubPullRequestDTO pullRequestPayload(
            Prepared prepared, String head, Instant updatedAt, @Nullable String title) {
        return pullRequestPayload(prepared, head, updatedAt, title, "open");
    }

    private GitHubPullRequestDTO pullRequestPayload(
            Prepared prepared, String head, Instant updatedAt, @Nullable String title, String state) {
        var pull = Objects.requireNonNull(transactions.execute(
                ignored -> pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                        .orElseThrow()));
        var author = Objects.requireNonNull(transactions.execute(ignored ->
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow()));
        return new JsonMapper()
                .readValue(
                        """
                        {"id": %d, "node_id": "PR_node", "number": %d, "title": "%s", "body": "%s",
                         "state": "%s", "html_url": "%s", "created_at": "%s", "updated_at": "%s",
                         "draft": false, "merged": false, "locked": false, "commits": 1, "additions": 0,
                         "deletions": 0, "changed_files": 0, "comments": 0, "review_comments": 0,
                         "maintainerCanModify": false,
                         "user": {"id": %d, "login": "%s", "type": "User"},
                         "head": {"ref": "topic", "sha": "%s"}, "base": {"ref": "main", "sha": "%s"}}
                        """.formatted(
                                        pull.getNativeId(),
                                        pull.getNumber(),
                                        title != null ? title : pull.getTitle(),
                                        pull.getBody(),
                                        state,
                                        pull.getHtmlUrl(),
                                        pull.getCreatedAt(),
                                        updatedAt,
                                        author.getNativeId(),
                                        author.getLogin(),
                                        head,
                                        pull.getBaseRefOid()),
                        GitHubPullRequestDTO.class);
    }

    /**
     * An item row is locked with {@code FOR NO KEY UPDATE}. Admission inserts review rows whose foreign keys take
     * {@code FOR KEY SHARE} on the item, so a stronger lock on the item would block admission.
     */
    @Test
    void shouldLockTheItemRowWithoutBlockingAForeignKeyToIt() throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder =
                Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
        try {
            Future<?> locked = holder.submit(() -> transactions.executeWithoutResult(ignored -> {
                writer.lock(prepared.item().workspaceId(), prepared.item().itemId());
                held.countDown();
                awaitLatch(release);
            }));
            awaitLatch(held);

            Long shared = transactions.execute(ignored -> {
                jdbc.execute("SET LOCAL lock_timeout = '2s'");
                return jdbc.queryForObject(
                        "SELECT id FROM item WHERE id = ? FOR KEY SHARE",
                        Long.class,
                        prepared.item().itemId());
            });

            assertThat(shared).isEqualTo(prepared.item().itemId());
            release.countDown();
            locked.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            holder.shutdownNow();
        }
    }

    /**
     * A delivery whose author's login another write holds loses that lock at once. The provider event inbox retries it
     * without spending an attempt, and the retried delivery decides its occasion with one review.
     */
    @Test
    void shouldDecideADeliveryThatFoundItsAuthorsLoginLockedOnceTheLockIsReleased() throws Exception {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        var payload = pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60));
        long provider = Objects.requireNonNull(transactions.execute(
                ignored -> pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                        .orElseThrow()
                        .getProviderId()));
        String login = Objects.requireNonNull(payload.author()).login();
        var held = new CountDownLatch(1);
        try (var holder =
                Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory())) {
            Future<?> locked = holder.submit(() -> transactions.executeWithoutResult(ignored -> {
                assertThat(users.tryAcquireLoginLock(login, provider)).isTrue();
                held.countDown();
                awaitLatch(lockContention);
            }));
            awaitLatch(held);

            deliver(prepared, "synchronize", payload);
            locked.get(20, TimeUnit.SECONDS);
        }

        assertThat(lockContention.getCount())
                .as("the delivery met the held login")
                .isZero();
        assertThat(synchronizations(prepared))
                .singleElement()
                .matches(occasion -> occasion.getState() != ItemEventState.RECORDED);
        assertThat(measuringReviews(prepared)).hasSize(1);
    }

    /**
     * Pushes for several pull requests compete for admission in one workspace. Every occasion is decided, and each
     * pull request gets one measuring review. Its further occasions wait for that review.
     */
    @Test
    void shouldDecideEveryOccasionOfABurstOnSeveralItemsWithOneReviewEach() throws Exception {
        var first = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        var items = new ArrayList<>(List.of(first));
        for (int number = 4; number < 7; number++) items.add(anotherPullRequest(first, number));

        burst(items, 3);

        for (var item : items) {
            assertThat(synchronizations(item))
                    .hasSize(3)
                    .noneMatch(occasion -> occasion.getState() == ItemEventState.RECORDED);
            assertThat(measuringReviews(item)).hasSize(1);
        }
    }

    /**
     * A person asks for a review of the pull request while its pushes are decided. Admission serializes both on the
     * workspace row: every occasion is decided, and the pull request has one review that measures the practice.
     */
    @Test
    void shouldKeepOneMeasuringReviewWhenAPersonRequestsOneDuringABurst() throws Exception {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        long requester = memberAccount(workspace);
        try (var executor =
                Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory())) {
            Future<?> manual = executor.submit(() -> {
                try {
                    service.request(ReviewRequest.builder()
                            .workspaceId(workspace)
                            .itemId(prepared.item().itemId())
                            .kind(ReviewKind.ITEM)
                            .version(prepared.version())
                            .origin(ReviewOrigin.REQUEST)
                            .requestedById(requester)
                            .practiceIds(List.of())
                            .build());
                } catch (ReviewRequestRejected refused) {
                    // A push admitted its review first, or moved the work past the requested version.
                }
                return null;
            });

            burst(List.of(prepared), 3);
            manual.get(20, TimeUnit.SECONDS);

            assertThat(synchronizations(prepared))
                    .hasSize(3)
                    .noneMatch(occasion -> occasion.getState() == ItemEventState.RECORDED);
            assertThat(measuringReviews(prepared)).hasSize(1);
        }
    }

    /**
     * A request pins the work with no lock. A push that lands before the request takes the workspace lock starts its own
     * review of the newer version. A member's request then meets its policy (a review of the item already measures); a
     * batch request finds its version replaced. Either records nothing.
     */
    @Test
    void shouldRefuseAMembersRequestWhoseItemAPushStartedReviewingWhileItReadTheWork() throws Exception {
        var prepared = preparedForReplacedVersion();
        long requester = memberAccount(prepared.item().workspaceId());

        assertThat(requestWhileAPushLands(
                        prepared, request(prepared).origin(ReviewOrigin.REQUEST).requestedById(requester)))
                .isInstanceOfSatisfying(
                        ReviewRequestRefused.class,
                        refusal -> assertThat(refusal.reason()).isEqualTo(ReviewRequestReason.CONCURRENT_DUPLICATE));
        assertThat(measuringReviews(prepared))
                .singleElement()
                .satisfies(review -> assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT));
    }

    @Test
    void shouldRefuseABatchRequestWhoseVersionAPushReplacedWhileItReadTheWork() throws Exception {
        var prepared = preparedForReplacedVersion();

        assertThat(requestWhileAPushLands(
                        prepared,
                        request(prepared).origin(ReviewOrigin.BACKFILL).batchId(UUID.randomUUID())))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.VERSION_CHANGED));
        assertThat(measuringReviews(prepared))
                .singleElement()
                .satisfies(review -> assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT));
    }

    /** A delivery stores a newer head without the workspace lock that the request holds, here after its version check. */
    @Test
    void shouldRefuseARequestAsChangedWhenTheWorkMovesAfterItsVersionCheckUnderTheLock() throws Exception {
        var prepared = preparedForReplacedVersion();
        var pins = new AtomicInteger();
        doAnswer(call -> {
                    if (pins.incrementAndGet() == 2)
                        CompletableFuture.runAsync(() -> jdbc.update(
                                        "UPDATE issue SET head_ref_oid=? WHERE id=?",
                                        "d".repeat(40),
                                        prepared.item().sourceId()))
                                .get(20, TimeUnit.SECONDS);
                    return call.callRealMethod();
                })
                .when(productItems)
                .pin(eq(prepared.item()), eq(prepared.version()));

        assertThatThrownBy(() -> service.request(request(prepared)
                        .origin(ReviewOrigin.BACKFILL)
                        .batchId(UUID.randomUUID())
                        .build()))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.VERSION_CHANGED));
        assertThat(pins).hasValue(2);
        assertThat(measuringReviews(prepared)).isEmpty();
    }

    private Prepared preparedForReplacedVersion() {
        return prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
    }

    private static ReviewRequest.ReviewRequestBuilder request(Prepared prepared) {
        return ReviewRequest.builder()
                .workspaceId(prepared.item().workspaceId())
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(prepared.version())
                .practiceIds(List.of());
    }

    /** Holds the request right after its pin, lands a push and its event review, then lets the request continue. */
    private Throwable requestWhileAPushLands(Prepared prepared, ReviewRequest.ReviewRequestBuilder request)
            throws Exception {
        var pinned = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
                    Object snapshot = call.callRealMethod();
                    pinned.countDown();
                    awaitLatch(release);
                    return snapshot;
                })
                .when(productItems)
                .pin(eq(prepared.item()), eq(prepared.version()));
        var executor =
                Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
        try {
            Future<UUID> requested = executor.submit(() -> service.request(request.build()));
            awaitLatch(pinned);
            deliver(
                    prepared,
                    "synchronize",
                    pullRequestPayload(prepared, "d".repeat(40), Instant.now().plusSeconds(60)));
            release.countDown();
            var failure = catchThrowable(() -> requested.get(20, TimeUnit.SECONDS));
            assertThat(failure).isInstanceOf(ExecutionException.class);
            return Objects.requireNonNull(failure.getCause());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private List<OccasionHistory> synchronizations(Prepared prepared) {
        return itemEvents(prepared).stream()
                .filter(occasion -> occasion.getName().equals(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value()))
                .toList();
    }

    private List<Review> measuringReviews(Prepared prepared) {
        return itemReviews(prepared).stream()
                .filter(review ->
                        review.getStatus() == ReviewStatus.QUEUED || review.getStatus() == ReviewStatus.RUNNING)
                .toList();
    }

    /**
     * Delivers each item's versions in order, as the serial consumer does, while different items and a manual request
     * can compete for admission.
     */
    private void burst(List<Prepared> items, int rounds) throws Exception {
        // Closing the pool waits for every delivery, also after one failed: a delivery still running would hold its
        // transaction into the next test's cleanup. Two deliveries run at once. Tests run a listener on the delivering
        // thread while the delivery still holds its connection, and the listener's steps each open one more (the stale
        // review's replacement among them), so a delivery can hold three or four of the test pool's 10. Waiting for the
        // workspace lock with all 10 held, four deliveries left the lock's holder without the connection it needed.
        try (var pool =
                Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory())) {
            var deliveries = new ArrayList<Future<?>>();
            var go = new CountDownLatch(1);
            for (int index = 0; index < items.size(); index++) {
                var item = items.get(index);
                int itemIndex = index;
                deliveries.add(pool.submit(() -> {
                    awaitLatch(go);
                    for (int round = 0; round < rounds; round++) {
                        var payload = pullRequestPayload(
                                item,
                                String.format("%040x", 0xabc000L + round * 100L + itemIndex),
                                Instant.now().plusSeconds(60L + round * 100L + itemIndex));
                        deliver(item, "synchronize", payload);
                    }
                    return null;
                }));
            }
            go.countDown();
            for (var delivery : deliveries) delivery.get(60, TimeUnit.SECONDS);
        }
    }

    /** A second pull request in the workspace of {@code first}, on its repository. */
    private Prepared anotherPullRequest(Prepared first, int number) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            var original = pulls.findById(Objects.requireNonNull(first.item().sourceId()))
                    .orElseThrow();
            var repository = Objects.requireNonNull(original.getRepository());
            var pull = new PullRequest();
            pull.setNativeId(nativeId());
            pull.setProviderId(original.getProviderId());
            pull.setRepository(repository);
            pull.setNumber(number);
            pull.setTitle("A bounded change");
            pull.setBody("Describe this change");
            pull.setState(Issue.State.OPEN);
            pull.setDraft(false);
            pull.setAuthor(original.getAuthor());
            pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
            pull.setCreatedAt(Instant.now());
            pull.setUpdatedAt(Instant.now());
            pull.setBaseRefName("main");
            pull.setHeadRefName("topic-" + number);
            pull.setBaseRefOid("a".repeat(40));
            pull.setHeadRefOid("b".repeat(40));
            pull.setCommits(1);
            pull = pulls.saveAndFlush(pull);
            var ref = writer.upsert(new ItemRegistration(
                    first.item().workspaceId(),
                    ScmItemEvents.PULL_REQUEST,
                    pull.getId(),
                    first.item().parentId(),
                    null));
            return new Prepared(ref, first.version(), first.name(), first.event());
        }));
    }

    @Autowired
    SqlStatementCounter statementCounter;

    /** Admission reads the review scope, the members and the item's people once, not once per selected practice. */
    @Test
    void shouldReadScopeAndRolesOnceWhenAdmittingAReviewOfManyPractices() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long one = admissionStatements(prepared, 1);
        for (int number = 2; number <= 6; number++) addPractice(prepared, number);
        long six = admissionStatements(prepared, 6);

        // Each further practice adds only its own rows: the scope, the members and the item's people are read once.
        assertThat(six - one).isLessThanOrEqualTo(5L * 2);
    }

    /** The statements of one manual review request of the item, cancelled so that the item can be requested again. */
    private long admissionStatements(Prepared prepared, int practices) {
        long workspace = prepared.item().workspaceId();
        long requester = memberAccount(workspace);
        var measured = statementCounter.measure(() -> service.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(prepared.version())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(requester)
                .practiceIds(List.of())
                .build()));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_practice WHERE review_id = ?", Integer.class, measured.value()))
                .isEqualTo(practices);
        assertThat(service.cancel(workspace, measured.value())).isTrue();
        outsideRequestCooldown(workspace, measured.value());
        return measured.statements();
    }

    private void outsideRequestCooldown(long workspaceId, UUID reviewId) {
        assertThat(jdbc.update(
                        "UPDATE review SET created_at = created_at - interval '16 minutes' WHERE workspace_id = ? AND id = ?",
                        workspaceId,
                        reviewId))
                .isOne();
    }

    private void addPractice(Prepared prepared, int number) {
        var workspace = workspaces.findById(prepared.item().workspaceId()).orElseThrow();
        var definition = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Describe the work " + number, "Explain the work.", null);
        versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "event-test-" + number, ScmItemEvents.PULL_REQUEST, definition, null, number, null));
    }

    private void deliver(Prepared prepared, String action, GitHubPullRequestDTO payload) {
        deliver(prepared, action, payload, null);
    }

    private void deliver(Prepared prepared, String action, GitHubPullRequestDTO payload, @Nullable String before) {
        deliver(prepared, action, payload, before, null);
    }

    private void deliver(
            Prepared prepared,
            String action,
            GitHubPullRequestDTO payload,
            @Nullable String before,
            @Nullable Instant observedAt) {
        contentionRetries.invoke(() -> transactions.executeWithoutResult(ignored -> {
            var repository = repositories
                    .findById(Objects.requireNonNull(pulls.findById(Objects.requireNonNull(
                                            prepared.item().sourceId()))
                                    .orElseThrow()
                                    .getRepository())
                            .getId())
                    .orElseThrow();
            var context = gitHubContext(prepared.item().workspaceId(), repository.getId(), action);
            if (observedAt != null) context = context.withObservedAt(observedAt);
            if (action.equals("ready_for_review")) pullRequestProcessor.processReadyForReview(payload, context);
            else if (action.equals("closed")) pullRequestProcessor.processClosed(payload, context);
            else pullRequestProcessor.processSynchronize(payload, before, context);
        }));
    }

    private RetryTemplate contentionRetries() {
        var retries = new RetryTemplate(RetryPolicy.builder()
                .includes(PessimisticLockingFailureException.class)
                .maxRetries(20)
                .delay(Duration.ofMillis(50))
                .jitter(Duration.ofMillis(25))
                .multiplier(1.5)
                .maxDelay(Duration.ofMillis(500))
                .build());
        retries.setRetryListener(new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> retryable) {
                lockContention.countDown();
            }
        });
        return retries;
    }

    private List<OccasionHistory> itemEvents(Prepared prepared) {
        return jdbc
                .queryForList(
                        "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                        UUID.class,
                        prepared.item().workspaceId(),
                        prepared.item().itemId())
                .stream()
                .map(id -> events.findById(Objects.requireNonNull(id))
                        .map(OccasionHistory::of)
                        .orElseThrow())
                .toList();
    }

    @Test
    void shouldStateThatAReferencedOccasionsEvidenceExpiredAndNeverPinTheCurrentWorkInItsPlace() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), occasion.getId()))
                .isPresent();
        assertThat(occasion.getEvidence()).isNotNull();
        assertThat(occasion.getEvidenceExpiresAt()).isAfter(Instant.now());
        moveWork(prepared);
        assertThat(source.pinOccasion(prepared.item(), prepared.version(), occasion.getId())
                        .version())
                .isEqualTo(prepared.version());

        jdbc.update(
                "UPDATE item_event SET evidence_expires_at = now() - interval '1 minute' WHERE id = ?",
                occasion.getId());
        var deadline = events.findById(occasion.getId())
                .map(OccasionHistory::of)
                .orElseThrow()
                .getEvidenceExpiresAt();
        // Past its expiry the evidence is no longer used, also before the reaper replaces it.
        assertOccasionUnavailable(prepared, prepared.version(), occasion.getId());
        ScheduledLocks.free(jdbc, ItemEventMaintenance.class, "sweep");
        maintenance.sweep();

        var swept = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(unretained(occasion.getId())).isEqualTo("EXPIRED");
        assertThat(Objects.requireNonNull(swept.getEvidence()).has("record")).isFalse();
        // The fixed expiry names no person and stays, so a later admission copies nothing for a new day.
        assertThat(swept.getEvidenceExpiresAt()).isNotNull().isEqualTo(deadline);
        assertThat(swept.getItemVersion()).isEqualTo(prepared.version().value());
        var admitted = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), occasion.getId())
                .orElseThrow();
        assertThat(snapshots
                        .find(prepared.item().workspaceId(), admitted.getId())
                        .orElseThrow()
                        .evidenceExpiresAt())
                .isEqualTo(deadline);
        assertOccasionUnavailable(prepared, prepared.version(), occasion.getId());
        // A second sweep no longer selects the statement: it stays as it is, with the same expiry.
        var lastRun = "SELECT locked_at FROM shedlock WHERE name = 'pending-item-event-reaper'";
        var firstRun = jdbc.queryForObject(lastRun, Timestamp.class);
        ScheduledLocks.free(jdbc, ItemEventMaintenance.class, "sweep");
        maintenance.sweep();
        assertThat(jdbc.queryForObject(lastRun, Timestamp.class))
                .as("the second sweep ran")
                .isAfter(firstRun);
        assertThat(unretained(occasion.getId())).isEqualTo("EXPIRED");
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getEvidenceExpiresAt())
                .isEqualTo(deadline);
    }

    @Test
    void shouldExpireRetainedEvidenceWithoutOfferingAnyOccasionAgainWhenTheAgentIsOff() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        // Both are due: the record's expiry and the occasion's next offer.
        jdbc.update(
                "UPDATE item_event SET evidence_expires_at = now() - interval '1 minute' WHERE id = ?",
                occasion.getId());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET retry_at = now() - interval '1 minute' WHERE id = ?",
                        occasion.getId());
        var due = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        long offered = offers(occasion.getId());
        ScheduledLocks.free(jdbc, ItemEventMaintenance.class, "sweep");
        maintenance.sweep();
        reaper.run(
                clock.instant(),
                false,
                false,
                ledger.sweepBatchSize(),
                System.nanoTime() + Duration.ofSeconds(30).toNanos());

        var swept = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(unretained(occasion.getId())).isEqualTo("EXPIRED");
        assertThat(swept.getEvidenceExpiresAt()).isEqualTo(due.getEvidenceExpiresAt());
        assertThat(swept.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(swept.getLastAttemptedAt()).isEqualTo(due.getLastAttemptedAt());
        assertThat(swept.getRetryAt()).isEqualTo(due.getRetryAt());
        assertThat(offers(occasion.getId())).isEqualTo(offered);

        // Where the agent runs, the same sweep offers the due occasion again.
        closeDueWindows();
        assertThat(offers(occasion.getId())).isEqualTo(offered + 1);
    }

    @Test
    void shouldReadAnOccasionsEvidenceOnlyInItsOwnWorkspaceItemAndEvent() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var other = prepare(IdentityProviderType.GITHUB, false);
        publish(prepared);
        publish(other);
        var occasion = event(prepared);
        var item = prepared.item();
        assertThat(item.workspaceId()).isNotEqualTo(other.item().workspaceId());

        assertThat(itemEvents
                        .evidence(item.workspaceId(), item.itemId(), occasion.getId())
                        .record())
                .isNotNull();
        assertThat(itemEvents
                        .evidence(other.item().workspaceId(), item.itemId(), occasion.getId())
                        .unretained())
                .isEqualTo(ItemEventService.RetainedEvidence.UNKNOWN);
        assertThat(itemEvents
                        .evidence(item.workspaceId(), other.item().itemId(), occasion.getId())
                        .unretained())
                .isEqualTo(ItemEventService.RetainedEvidence.UNKNOWN);
        assertThat(itemEvents
                        .evidence(
                                item.workspaceId(), item.itemId(), event(other).getId())
                        .unretained())
                .isEqualTo(ItemEventService.RetainedEvidence.UNKNOWN);
        // The other workspace's own occasion of the same version is not this one.
        assertOccasionUnavailable(prepared, prepared.version(), event(other).getId());
    }

    @Test
    void shouldKeepTheFixedExpiryWhenTheItemLeavesTheSource() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        publish(prepared);
        var occasion = event(prepared);
        var deadline = Objects.requireNonNull(occasion.getEvidenceExpiresAt());

        transactions.executeWithoutResult(ignored -> itemEvents.forgetEvidence(
                prepared.item().workspaceId(), prepared.item().itemId()));

        assertThat(unretained(occasion.getId())).isEqualTo("REMOVED");
        assertThat(events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getEvidenceExpiresAt())
                .isEqualTo(deadline);
        assertOccasionUnavailable(prepared, prepared.version(), occasion.getId());
    }

    private long offers(UUID occasion) {
        return Stream.concat(
                        applicationEvents.stream(ItemEventRecorded.class, ItemEventRecorded::eventId, occasion),
                        applicationEvents.stream(ItemEventOffered.class, ItemEventOffered::eventId, occasion))
                .count();
    }

    @Test
    void shouldRefuseAnOccasionRecordedBeforeEvidenceWasRetainedInsteadOfPinningTheCurrentWork() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        publish(prepared);
        var occasion = event(prepared);
        jdbc.update("UPDATE item_event SET evidence = NULL, evidence_expires_at = NULL WHERE id = ?", occasion.getId());
        // The current work still has exactly the occasion's version; a legacy occasion still reviews none of it.
        assertThat(source.pin(prepared.item(), prepared.version()).version()).isEqualTo(prepared.version());
        assertOccasionUnavailable(prepared, prepared.version(), occasion.getId());
    }

    @Test
    void shouldWithholdAWaitingOccasionWhoseEvidenceExpiredWhenItIsOfferedAgain() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspaceId = prepared.item().workspaceId();
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        jdbc.update(
                "UPDATE item_event SET evidence_expires_at = now() - interval '1 minute' WHERE id = ?",
                occasion.getId());

        transactions.executeWithoutResult(ignored -> publisher.publishEvent(new ItemEventOffered(
                workspaceId, occasion.getId(), prepared.item().itemId())));

        var settled = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(settled.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(settled.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId()))
                .isEmpty();
        // A manual request of the same work is not an occasion and still reviews the current work.
        long account = Objects.requireNonNull(
                jdbc.queryForObject("SELECT account_id FROM membership WHERE workspace_id=?", Long.class, workspaceId));
        var manual = service.request(ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(prepared.item().itemId())
                .kind(ReviewKind.ITEM)
                .version(prepared.version())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(account)
                .requestKey(UUID.randomUUID())
                .requestDigest("c".repeat(64))
                .practiceIds(List.of())
                .build());
        assertThat(reviews.findById(manual).orElseThrow().getItemVersion())
                .isEqualTo(prepared.version().value());
    }

    /**
     * A record of the current schema that does not read is corrupt: one without its fields, or one whose work names no
     * repository, which {@code ScmCapturedWork} refuses. A newer schema would be a newer server's record instead.
     */
    @ParameterizedTest
    @ValueSource(strings = {"'{\"schema\":1}'", "jsonb_set(evidence, '{work,repositoryId}', '0')"})
    void shouldWithholdAWaitingOccasionWhenItsRetainedRecordIsCorrupt(String corruption) {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        long workspaceId = prepared.item().workspaceId();
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(false);
        publish(prepared);
        var occasion = event(prepared);
        when(budget.canRequest(anyLong(), eq(ReviewKind.ITEM), isNull())).thenReturn(true);
        jdbc.update("UPDATE item_event SET evidence = " + corruption + " WHERE id = ?", occasion.getId());

        // A corrupt record is no missing original, and no retry repairs it: the occasion is withheld with no usable
        // record, an operator reads an error, and the publication completes.
        assertThatThrownBy(() -> source.pinOccasion(prepared.item(), prepared.version(), occasion.getId()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(new ItemEventOffered(
                workspaceId, occasion.getId(), prepared.item().itemId())));
        assertThat(incompletePublications(occasion)).isEmpty();
        var decided = events.findById(occasion.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(reviews.findByWorkspaceIdAndEventId(workspaceId, occasion.getId()))
                .isEmpty();
    }

    @Test
    void shouldEraseAFormerAssigneesOccasionByTheNativeIdentityItKeeps() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow();
        var assignee =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "erased-" + UUID.randomUUID(), provider));
        long pullId = Objects.requireNonNull(prepared.item().sourceId());
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            pull.getAssignees().add(users.findById(assignee.getId()).orElseThrow());
            pulls.saveAndFlush(pull);
        });
        var withAssignee = source.pin(prepared.item(), null);
        var occasion = recordOccasion(prepared, withAssignee.version());
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            pull.getAssignees().removeIf(user -> Objects.equals(user.getId(), assignee.getId()));
            pulls.saveAndFlush(pull);
        });
        var store = itemEventCatalog.contributors().stream()
                .filter(contributor -> contributor.store().equals("item_event_evidence"))
                .findFirst()
                .orElseThrow();
        // Only the native identity: the mirror no longer links this person to the work.
        var scope = new PersonScope(
                null,
                List.of(new PersonIdentity(providerId(assignee), Long.toString(assignee.getNativeId()), null)),
                List.of());

        var deadline =
                events.findById(occasion).map(OccasionHistory::of).orElseThrow().getEvidenceExpiresAt();
        var selection = store.select(scope);
        assertThat(selection.rows()).extracting(row -> row.columns().get("id")).contains(occasion.toString());
        store.erase(selection, scope);

        assertThat(unretained(occasion)).isEqualTo("ERASED");
        // The fixed expiry names no person, so erasure keeps it to bound the copies made before.
        assertThat(events.findById(occasion)
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getEvidenceExpiresAt())
                .isNotNull()
                .isEqualTo(deadline);
        assertThat(store.select(scope).rows())
                .extracting(row -> row.columns().get("id"))
                .doesNotContain(occasion.toString());
        assertOccasionUnavailable(prepared, withAssignee.version(), occasion);
    }

    @Test
    void shouldStateTheSizeLimitInsteadOfTruncatingAnOversizedOccasion() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        // Each "é" is two UTF-8 bytes, so the description alone exceeds the 1 MiB limit.
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.setBody("é".repeat(600_000));
            pulls.saveAndFlush(pull);
        });
        var oversized = source.pin(prepared.item(), null);
        var occasion = recordOccasion(prepared, oversized.version());

        assertThat(unretained(occasion)).isEqualTo("SIZE_LIMIT");
        var settled = events.findById(occasion).map(OccasionHistory::of).orElseThrow();
        assertThat(settled.getEvidenceExpiresAt()).isNull();
        assertThat(settled.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(settled.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertOccasionUnavailable(prepared, oversized.version(), occasion);
    }

    @Test
    void shouldStateThatNothingWasRetainedForAnOccasionWhosePersonIsSuppressedWhenItIsRecorded() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var author = Objects.requireNonNull(transactions.execute(ignored -> users.findById(
                        Objects.requireNonNull(pulls.findById(Objects.requireNonNull(
                                                prepared.item().sourceId()))
                                        .orElseThrow()
                                        .getAuthor())
                                .getId())
                .orElseThrow()));
        UUID restriction = databaseTestUtils.erase(providerId(author), Long.toString(author.getNativeId()), "");
        OccasionHistory occasion;
        try {
            publish(prepared);
            occasion = onlyEvent(prepared);
        } finally {
            jdbc.update("DELETE FROM identity_restriction WHERE id=?", restriction);
        }
        assertThat(unretained(occasion.getId())).isEqualTo("SUPPRESSED");
        assertThat(occasion.getEvidenceExpiresAt()).isNull();
        // Lifting the restriction later does not bring back words that were never kept.
        assertOccasionUnavailable(
                prepared, new ItemVersion(Objects.requireNonNull(occasion.getItemVersion()), null), occasion.getId());
    }

    @Test
    void shouldRefuseToCaptureAnOccasionWhoseFormerAssigneeWithdrewAfterLeavingTheWork() throws Exception {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow();
        var assignee =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "former-" + UUID.randomUUID(), provider));
        long pullId = Objects.requireNonNull(prepared.item().sourceId());
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            pull.getAssignees().add(users.findById(assignee.getId()).orElseThrow());
            pulls.saveAndFlush(pull);
        });
        var withAssignee = source.pin(prepared.item(), null);
        var occasion = recordOccasion(prepared, withAssignee.version());
        assertThat(jdbc.queryForObject(
                        "SELECT evidence->'participants' @> CAST(? AS jsonb) FROM item_event WHERE id=?",
                        Boolean.class,
                        "[{\"userId\":" + assignee.getId() + "}]",
                        occasion))
                .isTrue();
        // The assignee leaves the work; only the occasion still names them.
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            pull.getAssignees().removeIf(user -> Objects.equals(user.getId(), assignee.getId()));
            pulls.saveAndFlush(pull);
        });
        var pinned = source.pinOccasion(prepared.item(), withAssignee.version(), occasion);
        var core = PullRequestContentSource.CORE;
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(core), "3.4.0", 3, null, Set.of(core), occasion);
        UUID restriction = databaseTestUtils.erase(providerId(assignee), Long.toString(assignee.getNativeId()), "");
        try {
            assertThatThrownBy(() -> source.capture(pinned, request))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        } finally {
            jdbc.update("DELETE FROM identity_restriction WHERE id=?", restriction);
        }
        assertThat(source.capture(pinned, request).files()).containsKey("context/metadata.json");
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldPinTheOriginalOccasionWhenItsSourceBecomesReady(IdentityProviderType type) {
        var prepared = prepare(type, false);
        var fence = source.pendingFence(prepared.item()).orElseThrow();
        var sourceReady = new AtomicBoolean();
        doAnswer(call -> {
                    if (!sourceReady.get())
                        throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Source unavailable");
                    return call.callRealMethod();
                })
                .when(scmItems)
                .pin(prepared.item(), null);

        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(pending.getItemVersion()).isNull();
        assertThat(pending.getPendingFence()).isEqualTo(fence);

        publish(prepared);
        var stillPending = onlyEvent(prepared);
        assertThat(stillPending.getId()).isEqualTo(pending.getId());
        assertThat(stillPending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(stillPending.getItemVersion()).isNull();

        sourceReady.set(true);
        publish(prepared);
        var pinned = onlyEvent(prepared);
        assertThat(pinned.getId()).isEqualTo(pending.getId());
        assertThat(pinned.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(source.pinOccasion(prepared.item(), prepared.version(), pinned.getId())
                        .version())
                .isEqualTo(prepared.version());
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB, VERSION_UNAVAILABLE",
        "GITHUB, SOURCE_NOT_READY",
        "GITLAB, VERSION_UNAVAILABLE",
        "GITLAB, SOURCE_NOT_READY"
    })
    void shouldWithholdTheOccasionWhenItsVersionAndFenceAreUnavailable(
            IdentityProviderType type, ItemCaptureCode failure) {
        var prepared = prepare(type, false);
        jdbc.update(
                "UPDATE issue SET head_ref_oid = NULL WHERE id = ?",
                prepared.item().sourceId());
        if (failure == ItemCaptureCode.SOURCE_NOT_READY)
            doThrow(new ItemCaptureException(failure, "Source unavailable"))
                    .when(scmItems)
                    .pin(prepared.item(), null);

        var opened = (ScmDomainEvent.PullRequestCreated) prepared.event();
        var delivery = new ScmDomainEvent.PullRequestCreated(
                opened.pullRequest(), opened.context().withSourceKey("test-opened"));
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(delivery));
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(delivery));

        var withheld = onlyEvent(prepared);
        assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        assertThat(withheld.getDecidedAt()).isNotNull();
        assertThat(withheld.getItemVersion()).isNull();
        assertThat(withheld.getPendingFence()).isNull();
        assertThat(withheld.getFact().getStopReason()).isEqualTo(Stop.NO_RECORD);
        assertThat(withheld.getRetryAt()).isNull();
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE item_event SET stop_reason = NULL WHERE workspace_id = ? AND id = ?",
                        withheld.getWorkspaceId(),
                        withheld.getId()))
                .hasMessageContaining("ck_item_event_version_or_fence");
    }

    @Test
    void shouldCompleteAPendingGitLabOccasionsEvidenceOnlyWithTheDiffBaseItsUnchangedFenceProves() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getItemVersion()).isNull();
        var retained = Objects.requireNonNull(pending.getEvidence());
        assertThat(retained.path("itemVersion").isString()).isFalse();
        assertThat(retained.path("work").path("base").isString()).isFalse();
        // State and people are outside the fence: they change before the base arrives, and the occasion keeps its own.
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.test")
                .orElseThrow();
        var assignee =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "later-" + UUID.randomUUID(), provider));
        transactions.executeWithoutResult(ignored -> {
            var moved = pulls.findById(pull.getId()).orElseThrow();
            moved.setDraft(true);
            moved.getAssignees().add(users.findById(assignee.getId()).orElseThrow());
            pulls.saveAndFlush(moved);
        });

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        var pinned = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(pinned.getItemVersion()).isEqualTo(prepared.version().value());
        var completed = Objects.requireNonNull(pinned.getEvidence());
        assertThat(completed.path("itemVersion").asString())
                .isEqualTo(prepared.version().value());
        assertThat(completed.path("work").path("base").asString()).isEqualTo("a".repeat(40));
        assertThat(completed.path("record")).isEqualTo(retained.path("record"));
        assertThat(completed.path("state")).isEqualTo(retained.path("state"));
        assertThat(completed.path("roles")).isEqualTo(retained.path("roles"));
        assertThat(completed.path("participants")).isEqualTo(retained.path("participants"));
        assertThat(pinned.getEvidenceExpiresAt()).isEqualTo(pending.getEvidenceExpiresAt());
        moveWork(prepared);
        var occasion = source.pinOccasion(prepared.item(), prepared.version(), pending.getId());
        assertThat(occasion.version()).isEqualTo(prepared.version());
        assertThat(occasion.roles()).extracting(role -> role.role()).doesNotContain(AboutRole.ASSIGNEE);
    }

    @Test
    void shouldStopAPendingVersionWhenTheSourceConfirmsRemoval() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Gone"))
                .when(scmItems)
                .pin(prepared.item(), null);
        readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40)));
        var stopped = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(stopped.getFact().getStopReason()).isEqualTo(Stop.REMOVED);
        assertThat(stopped.getReason()).isEqualTo(ReviewRequestReason.ITEM_GONE);
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldWithholdAPendingGitLabOccasionUnchangedWhenItsFenceChangesBeforeTheBaseArrives() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        var retained = Objects.requireNonNull(pending.getEvidence());
        // The title is part of the fence, so the base GitLab pairs next belongs to different work.
        jdbc.update("UPDATE issue SET title = ? WHERE id = ?", "A retitled change", pull.getId());

        readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40)));

        var withheld = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.VERSION_SUPERSEDED);
        assertThat(withheld.getFact().getStopReason()).isEqualTo(Stop.VERSION_MOVED);
        assertThat(withheld.getItemVersion()).isNull();
        assertThat(withheld.getEvidence()).isEqualTo(retained);
        assertThat(withheld.getEvidenceExpiresAt()).isEqualTo(pending.getEvidenceExpiresAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ERASED", "EXPIRED", "REMOVED"})
    void shouldKeepAnEvidenceRemovalStatementWhenAStaleCompletionArrives(String reason) {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        var unresolved = itemEvents
                .unresolved(prepared.item().workspaceId(), prepared.item().itemId())
                .getFirst();
        var staleCompletion = occasionEvidence.complete(
                itemEvents.pendingEvidence(prepared.item().workspaceId(), pending.getId()), prepared.version());
        assertThat(staleCompletion).contains("Describe this change");
        // Completion already read the words when erasure, expiry or removal commits its durable statement.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_build_object('unretained', CAST(? AS text)) WHERE id=?",
                reason,
                pending.getId());

        assertThat(itemEvents.pin(
                        prepared.item().workspaceId(),
                        prepared.item().itemId(),
                        unresolved,
                        prepared.version().value(),
                        staleCompletion))
                .isTrue();

        var pinned = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(jdbc.queryForObject(
                        "SELECT evidence->>'unretained' FROM item_event WHERE id=?", String.class, pending.getId()))
                .isEqualTo(reason);
        assertThat(Objects.requireNonNull(pinned.getEvidence()).size()).isEqualTo(1);
        assertThat(pinned.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(pinned.getEvidenceExpiresAt()).isEqualTo(pending.getEvidenceExpiresAt());
        assertOccasionUnavailable(prepared, prepared.version(), pending.getId());
    }

    @Test
    void shouldKeepALegacyNullRecordWhenAStaleCompletionArrives() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        var unresolved = itemEvents
                .unresolved(prepared.item().workspaceId(), prepared.item().itemId())
                .getFirst();
        var staleCompletion = occasionEvidence.complete(
                itemEvents.pendingEvidence(prepared.item().workspaceId(), pending.getId()), prepared.version());
        jdbc.update("UPDATE item_event SET evidence=NULL, evidence_expires_at=NULL WHERE id=?", pending.getId());

        assertThat(itemEvents.pin(
                        prepared.item().workspaceId(),
                        prepared.item().itemId(),
                        unresolved,
                        prepared.version().value(),
                        staleCompletion))
                .isTrue();

        var pinned = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(pinned.getEvidence()).isNull();
        assertThat(pinned.getEvidenceExpiresAt()).isNull();
        assertThat(pinned.getItemVersion()).isEqualTo(prepared.version().value());
        assertOccasionUnavailable(prepared, prepared.version(), pending.getId());
    }

    @Test
    void shouldKeepCorruptPendingEvidenceUnresolvedWithoutRollingBackTheMirrorOrOtherOccasions() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        var repository = repositories
                .findById(Objects.requireNonNull(pull.getRepository()).getId())
                .orElseThrow();
        var other = fixture(IdentityProviderType.GITLAB);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                other.workspace(), repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var holder = writer.importRoot(
                new ItemRegistration(
                        other.workspace().getId(), ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                monitor.getConnectionId());
        var otherItem = writer.upsert(new ItemRegistration(
                other.workspace().getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        publish(prepared);
        var pending = onlyEvent(prepared);
        var otherPending = itemEvents
                .unresolved(otherItem.workspaceId(), otherItem.itemId())
                .getFirst();
        // Corrupt only this workspace's retained record, not the shared mirror or the proved source fence.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(evidence, '{work,body}', to_jsonb(CAST(? AS text))) "
                        + "WHERE workspace_id=? AND id=?",
                "Inconsistent retained words",
                prepared.item().workspaceId(),
                pending.getId());

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        assertThat(pulls.findById(pull.getId()).orElseThrow().getBaseRefOid()).isEqualTo("a".repeat(40));
        var unresolved =
                events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(OccasionSettlement.next(
                        pending.getState(), OccasionSettlement.Role.NEWEST, OccasionSettlement.Outcome.FAULT, null))
                .isEmpty();
        assertThat(unresolved.getState()).isEqualTo(pending.getState());
        assertThat(unresolved.getReason()).isEqualTo(pending.getReason());
        assertThat(unresolved.getDecidedAt()).isEqualTo(pending.getDecidedAt());
        assertThat(unresolved.getItemVersion()).isNull();
        var evidence = Objects.requireNonNull(unresolved.getEvidence());
        assertThat(evidence.path("work").path("body").asString()).isEqualTo("Inconsistent retained words");
        assertThat(evidence.has("unretained")).isFalse();
        assertThat(unresolved.getEvidenceExpiresAt()).isEqualTo(pending.getEvidenceExpiresAt());
        assertThat(reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), pending.getId()))
                .isEmpty();
        var completed =
                events.findById(otherPending.id()).map(OccasionHistory::of).orElseThrow();
        assertThat(completed.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(Objects.requireNonNull(completed.getEvidence())
                        .path("work")
                        .path("base")
                        .asString())
                .isEqualTo("a".repeat(40));
        assertThat(completed.getEvidenceExpiresAt()).isNotNull();
    }

    @Test
    void shouldKeepAPendingRecordOfANewerSchemaOpenWithoutRollingBackTheMirror() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        // A newer server wrote this record during a rolling deploy, so this server cannot read it yet.
        jdbc.update(
                "UPDATE item_event SET evidence = jsonb_set(evidence, '{schema}', to_jsonb(CAST(? AS integer))) "
                        + "WHERE workspace_id=? AND id=?",
                ScmOccasionEvidence.SCHEMA + 1,
                prepared.item().workspaceId(),
                pending.getId());

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        assertThat(pulls.findById(pull.getId()).orElseThrow().getBaseRefOid()).isEqualTo("a".repeat(40));
        var unresolved =
                events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(unresolved.getState()).isEqualTo(pending.getState());
        assertThat(unresolved.getReason()).isEqualTo(pending.getReason());
        assertThat(unresolved.getItemVersion()).isNull();
        assertThat(Objects.requireNonNull(unresolved.getEvidence())
                        .path("schema")
                        .asInt())
                .isEqualTo(ScmOccasionEvidence.SCHEMA + 1);
        assertThat(reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), pending.getId()))
                .isEmpty();
    }

    /** Records the occasion of {@code prepared} at {@code version}, as the provider event would. */
    private UUID recordOccasion(Prepared prepared, ItemVersion version) {
        publish(prepared);
        return events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                        prepared.item().workspaceId(),
                        prepared.item().itemId(),
                        prepared.name().value(),
                        version.value())
                .map(OccasionHistory::of)
                .orElseThrow()
                .getId();
    }

    /** The author retitles, rewrites and pushes the work, and its diff base moves with the push. */
    private void moveWork(Prepared prepared) {
        transactions.executeWithoutResult(ignored -> {
            var moved = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            moved.setTitle("A retitled change");
            moved.setBody("A rewritten description");
            moved.setDraft(true);
            moved.setHeadRefOid("c".repeat(40));
            moved.setBaseRefOid("d".repeat(40));
            var data = ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(moved));
            publisher.publishEvent(
                    new ScmDomainEvent.PullRequestUpdated(data, Set.of("title", "body", "draft"), context(prepared)));
            publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(data, context(prepared)));
        });
    }

    @Test
    void shouldWithholdAutomaticEventsBeforePinningWhenActivityReviewsAreOff() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var workspace = workspaces.findById(prepared.item().workspaceId()).orElseThrow();
        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        workspaces.saveAndFlush(workspace);
        publish(prepared);
        var event = event(prepared);
        assertThat(event.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(event.getReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD);
        assertThat(event.getRetryAt()).isNull();
        assertThat(reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), event.getId()))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewOrigin.class,
            names = {"REQUEST", "BACKFILL", "SCHEDULE"})
    void shouldStopRequestedScansBeforeCaptureWhenRequestsAreOff(ReviewOrigin origin) {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var workspace = workspaces.findById(prepared.item().workspaceId()).orElseThrow();
        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        workspaces.saveAndFlush(workspace);
        long account = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT account_id FROM membership WHERE workspace_id=?", Long.class, workspace.getId()));
        var request = ReviewRequest.builder()
                .workspaceId(workspace.getId())
                .itemId(Objects.requireNonNull(prepared.item().parentId()))
                .kind(ReviewKind.SCAN)
                .origin(origin)
                .requestedById(origin == ReviewOrigin.REQUEST ? account : null)
                .batchId(origin == ReviewOrigin.REQUEST ? null : UUID.randomUUID())
                .requestKey(UUID.randomUUID())
                .requestDigest("c".repeat(64))
                .practiceIds(List.of())
                .build();
        assertThatThrownBy(() -> service.request(request))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal -> assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD));
    }

    @Test
    void shouldRetryAnUnpinnedGitLabOccasionAndStartItsReviewWithoutAnotherWebhook() {
        var prepared = prepareForGitLabReadiness();
        var pull = withoutBase(prepared);
        scriptReadiness(pull, null);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getFoundBy()).isEqualTo(FoundBy.WEBHOOK);
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(pending.getItemVersion()).isNull();
        assertThat(pending.getLastAttemptedAt()).isNull();

        Instant firstRetry = clock.instant().plus(ledger.pendingRetryAfter()).truncatedTo(ChronoUnit.MICROS);
        reaper.advance(firstRetry);
        var attempted = events.findById(pending.getId()).orElseThrow();
        assertThat(attempted.getPinDueAt()).isEqualTo(firstRetry.plus(ledger.pendingRetryAfter()));
        assertThat(OccasionHistory.of(attempted).getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(attempted.getItemVersion()).isNull();
        assertThat(itemReviews(prepared)).isEmpty();

        scriptReadiness(pull, "a".repeat(40));
        reaper.advance(firstRetry.plus(ledger.pendingRetryAfter()).minusSeconds(1));
        assertThat(events.findById(pending.getId()).orElseThrow().getPinDueAt())
                .isEqualTo(firstRetry.plus(ledger.pendingRetryAfter()));
        reaper.advance(firstRetry.plus(ledger.pendingRetryAfter()));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var resolved =
                    events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
            assertThat(resolved.getItemVersion()).isEqualTo(prepared.version().value());
            assertThat(resolved.getState()).isEqualTo(ItemEventState.STARTED);
            var review = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), pending.getId())
                    .orElseThrow();
            assertThat(review.getBaseVersion()).isEqualTo("a".repeat(40));
        });
    }

    @Test
    void shouldPinTheDiffBaseWhenGitLabReportsTheWebhookVersionToTheSecond() {
        var prepared = prepareForGitLabReadiness();
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getItemVersion()).isNull();
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);

        scriptReadiness(pull, "a".repeat(40));
        var repository = repositories
                .findById(Objects.requireNonNull(pull.getRepository()).getId())
                .orElseThrow();
        long workspaceId = prepared.item().workspaceId();
        var facts = Objects.requireNonNull(
                readinessReader.read(workspaceId, repository.getNameWithOwner(), pull.getNumber()));
        assertThat(facts.updatedAt()).isBefore(pull.getUpdatedAt());
        assertThat(facts.diffRefs()).isNotNull();
        mergeRequestReadiness.applyReadiness(
                repository,
                pull.getNumber(),
                facts,
                Instant.now(),
                ProcessingContext.forSync(workspaceId, repository, IdentityProviderType.GITLAB));

        var resolved = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(resolved.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(resolved.getState()).isEqualTo(ItemEventState.STARTED);
        var mirror = pulls.findById(pull.getId()).orElseThrow();
        assertThat(mirror.getUpdatedAt()).isEqualTo(pull.getUpdatedAt());
        assertThat(mirror.getReviewersObservedAt()).isEqualTo(pull.getReviewersObservedAt());
    }

    private Prepared prepareForGitLabReadiness() {
        var fixture = fixture(IdentityProviderType.GITLAB, ScriptedGitLabNotes.SERVER);
        ConnectionFixtures.storeToken(
                tokenReplacement,
                connections,
                fixture.workspace().getId(),
                IntegrationKind.GITLAB,
                "test-gitlab-readiness");
        var prepared = prepare(fixture, false, Map.of(), false, List.of(), null);
        Instant nativeVersion = clock.instant().truncatedTo(ChronoUnit.SECONDS).plusMillis(450);
        jdbc.update(
                "UPDATE issue SET updated_at = ? WHERE id = ?",
                Timestamp.from(nativeVersion),
                prepared.item().sourceId());
        return prepared;
    }

    private void scriptReadiness(PullRequest pull, @Nullable String base) {
        var repository = repositories
                .findById(Objects.requireNonNull(pull.getRepository()).getId())
                .orElseThrow();
        scriptedGitLab.readiness(
                repository.getNameWithOwner(),
                pull.getNumber(),
                repository.getNativeId(),
                pull.getNativeId(),
                Objects.requireNonNull(pull.getUpdatedAt()).truncatedTo(ChronoUnit.SECONDS),
                Objects.requireNonNull(pull.getHeadRefOid()),
                Objects.requireNonNull(pull.getBaseRefName()),
                base);
    }

    @Test
    void shouldExpireAnOccasionThatStillHasNoVersionAtItsDeadline() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(pending.getItemVersion()).isNull();

        reaper.advance(pending.getOccurredAt().plus(ledger.pendingLapseAfter()).plusSeconds(1));

        var withheld = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ItemEventState.EXPIRED);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.PENDING_DEADLINE_EXCEEDED);
        assertThat(withheld.getItemVersion()).isNull();
        assertThat(withheld.getRetryAt()).isNull();
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldKeepAGitLabOccasionUntilReadinessRecordsTheDiffBaseItWasMissing() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getItemVersion()).isNotEqualTo(prepared.version().value());
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(itemReviews(prepared)).isEmpty();

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        var resolved = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(resolved.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(resolved.getState()).isEqualTo(ItemEventState.STARTED);
        var admitted = reviews.findByWorkspaceIdAndEventId(prepared.item().workspaceId(), pending.getId())
                .orElseThrow();
        assertThat(admitted.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(admitted.getBaseVersion()).isEqualTo("a".repeat(40));
    }

    @ParameterizedTest
    @CsvSource({"false,EXPIRED,PENDING_DEADLINE_EXCEEDED", "true,WITHHELD,ITEM_NOT_VISIBLE"})
    void shouldSettleAnUnpinnedGitLabOccasionAfterWithdrawal(
            boolean replay, ItemEventState state, ReviewRequestReason reason) {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getItemVersion()).isNull();
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(incompletePublications(pending)).isEmpty();

        jdbc.queryForList(
                "SELECT item_end(workspace_id, id, now()) FROM item WHERE workspace_id = ? AND id = ?",
                prepared.item().workspaceId(),
                prepared.item().itemId());
        var deadline = pending.getOccurredAt().plus(ledger.pendingLapseAfter());
        long offersBeforeSweep = offers(pending.getId());
        reaper.advance(deadline.minusSeconds(1));
        assertThat(offers(pending.getId())).isEqualTo(offersBeforeSweep);
        assertThat(events.findById(pending.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.RECORDED);

        if (replay) offerAgain(prepared, pending);
        reaper.advance(deadline.plusSeconds(1));

        var settled = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(settled.getState()).isEqualTo(state);
        assertThat(settled.getReason()).isEqualTo(reason);
        assertThat(settled.getItemVersion()).isNull();
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(incompletePublications(pending)).isEmpty();
    }

    @Test
    void shouldDecideAnEventAtItsNextCheckWhenTheAgentWasOffAtItsArrival(@Autowired ReviewStarts starts) {
        when(starts.enabled()).thenReturn(false);
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        publish(prepared);
        var recorded = event(prepared);
        assertThat(recorded.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(recorded.getReason()).isNull();
        assertThat(itemReviews(prepared)).isEmpty();

        when(starts.enabled()).thenReturn(true);
        reaper.advance(clock.instant());
        assertThat(event(prepared).getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(itemReviews(prepared)).isEmpty();

        reaper.advance(clock.instant().plus(ledger.pendingRetryAfter()));
        assertThat(event(prepared).getState()).isEqualTo(ItemEventState.STARTED);
        assertThat(itemReviews(prepared)).extracting(Review::getEventId).containsExactly(recorded.getId());
    }

    @Test
    void shouldGiveAPendingOccasionTheVersionThatWorkStoredWhenItsPublicationIsLost() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var event = UUID.randomUUID();
        var now = clock.instant();
        var recorded = Timestamp.from(now.minusSeconds(61));
        jdbc.update(
                """
                INSERT INTO item_event(id,workspace_id,item_id,name,pending_fence,pin_due_at,occurred_at,found_by,recorded_at)
                VALUES(?,?,?,?,'pending',?,?,'WEBHOOK',?)
                """, event, item.workspaceId(), item.itemId(), prepared.name().value(), recorded, recorded, recorded);
        OccasionHistory.decide(event, "RECORDED", null, now.plusSeconds(60));
        String version = prepared.version().value();
        jdbc.update("UPDATE item_event SET item_version=?,pin_due_at=NULL WHERE id=?", version, event);

        reaper.recover(
                now,
                ledger.sweepBatchSize(),
                System.nanoTime() + Duration.ofSeconds(30).toNanos());

        assertThat(decisions.find(item.workspaceId(), event).orElseThrow().itemVersion())
                .isEqualTo(version);
    }

    @Test
    void shouldRecoverACommittedEventAndAcceptItsOldPublicationOnlyOnce() {
        var prepared = prepare(IdentityProviderType.GITHUB, false);
        var item = prepared.item();
        var missed = UUID.randomUUID();
        var stopped = UUID.randomUUID();
        var retired = UUID.randomUUID();
        var stoppedLater = UUID.randomUUID();
        var now = clock.instant();
        var recorded = Timestamp.from(now.minusSeconds(61));
        transactions.executeWithoutResult(ignored -> {
            var evidence = source.retain(item, prepared.version(), FoundBy.WEBHOOK);
            jdbc.update(
                    """
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,evidence,evidence_expires_at,recorded_at)
                VALUES(?,?,?,?,?,?,'WEBHOOK',CAST(? AS jsonb),?,?)
                """,
                    missed,
                    item.workspaceId(),
                    item.itemId(),
                    prepared.name().value(),
                    prepared.version().value(),
                    recorded,
                    evidence,
                    Timestamp.from(now.plus(ledger.retainFor())),
                    recorded);
        });
        for (var id : List.of(stopped, retired)) {
            jdbc.update(
                    """
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,stop_reason,recorded_at)
                VALUES(?,?,?,?,?,?,'WEBHOOK',?,?)
                """,
                    id,
                    item.workspaceId(),
                    item.itemId(),
                    prepared.name().value(),
                    id.toString(),
                    id.equals(retired)
                            ? Timestamp.from(now.minus(ledger.retainFor()).minusSeconds(1))
                            : recorded,
                    id.equals(stopped) ? Stop.ARRIVED_LATE.name() : null,
                    recorded);
        }
        jdbc.update(
                """
                INSERT INTO item_event(id,workspace_id,item_id,name,pending_fence,pin_due_at,occurred_at,found_by,recorded_at)
                VALUES(?,?,?,?,'pending',?,?,'WEBHOOK',?)
                """,
                stoppedLater,
                item.workspaceId(),
                item.itemId(),
                prepared.name().value(),
                recorded,
                recorded,
                recorded);
        OccasionHistory.decide(stoppedLater, "RECORDED", null, now.plusSeconds(60));
        jdbc.update("UPDATE item_event SET stop_reason='VERSION_MOVED',pin_due_at=NULL WHERE id=?", stoppedLater);
        assertThat(decisions.find(item.workspaceId(), missed)).isEmpty();
        assertThat(decisions.pendingAt(
                        item.workspaceId(), item.itemId(), prepared.version().value()))
                .isTrue();
        long stop = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        reaper.recover(now, ledger.sweepBatchSize(), stop);
        assertThat(decisions.find(item.workspaceId(), missed).orElseThrow().state())
                .isEqualTo(ItemEventState.STARTED);
        assertThat(decisions.find(item.workspaceId(), stopped).orElseThrow().state())
                .isEqualTo(ItemEventState.EXPIRED);
        assertThat(decisions.find(item.workspaceId(), retired)).isEmpty();
        assertThat(decisions
                        .find(item.workspaceId(), stoppedLater)
                        .orElseThrow()
                        .state())
                .isEqualTo(ItemEventState.WITHHELD);
        reaper.recover(now.plusSeconds(900), ledger.sweepBatchSize(), stop);
        var before = applicationEvents.stream(ReviewWakeEvent.class, ReviewWakeEvent::itemId, item.itemId())
                .count();
        assertThat(before).isEqualTo(3);
        // This is the three-id publication stored by the preceding release.
        var old = new ItemEventRecorded(item.workspaceId(), missed, item.itemId());
        transactions.executeWithoutResult(ignored -> {
            publisher.publishEvent(old);
            publisher.publishEvent(old);
        });
        assertThat(applicationEvents.stream(ReviewWakeEvent.class, ReviewWakeEvent::itemId, item.itemId())
                        .count())
                .isEqualTo(before);
        assertThat(itemReviews(prepared)).extracting(Review::getEventId).containsExactly(missed);
    }

    @Test
    void shouldRetireCurrentClaimsWhenReadinessPinsToAnExistingOccasion() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var item = prepared.item();
        var workspace = workspaces.findById(item.workspaceId()).orElseThrow();
        workspace.getFeatures().setPracticeReviewEventEnabled(false);
        workspaces.saveAndFlush(workspace);
        long pullId = Objects.requireNonNull(item.sourceId());
        var pull = pulls.findById(pullId).orElseThrow();
        var author =
                users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
        var scenario = new ReviewIntegrationData.Scenario(
                workspace,
                accounts.findById(account(author)).orElseThrow(),
                practices
                        .findByWorkspaceIdAndSlug(item.workspaceId(), "event-test")
                        .orElseThrow(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        synchronizeHead(prepared, "b".repeat(40), false);
        var original = events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                        item.workspaceId(),
                        item.itemId(),
                        ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value(),
                        prepared.version().value())
                .map(OccasionHistory::of)
                .orElseThrow();
        assertThat(original.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(original.getReason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD);
        assertThat(reviews.findByWorkspaceIdAndEventId(item.workspaceId(), original.getId()))
                .isEmpty();
        synchronizeHead(prepared, "c".repeat(40), false);
        var intervening = source.pin(item, null).version();
        assertThat(intervening).isNotEqualTo(prepared.version());
        var at = Instant.now();
        var current = resultData.result(scenario, ResultOutcome.MET, at, at, intervening.value());

        // GitLab stores a force-pushed head before its readiness read pairs that head's diff base.
        synchronizeHead(prepared, "b".repeat(40), true);
        var pendingIds = jdbc.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?" + " AND name=? AND item_version IS NULL",
                UUID.class,
                item.workspaceId(),
                item.itemId(),
                ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value());
        assertThat(pendingIds).hasSize(1);
        var pending =
                events.findById(pendingIds.getFirst()).map(OccasionHistory::of).orElseThrow();
        assertThat(pending.getState()).isEqualTo(ItemEventState.RECORDED);
        assertThat(resultRows.findById(current.getId()).orElseThrow().getEndedAt())
                .isNull();
        assertThat(resultRows.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .doesNotContain(current.getId());
        var occasions = jdbc.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                UUID.class,
                item.workspaceId(),
                item.itemId());
        var reviewIds = itemReviews(prepared).stream().map(Review::getId).toList();
        long recorded = applicationEvents.stream(ItemEventRecorded.class, ItemEventRecorded::itemId, item.itemId())
                .filter(event -> event.workspaceId() == item.workspaceId())
                .count();
        assertThat(applicationEvents.stream(ItemSourceObserved.class, ItemSourceObserved::itemId, item.itemId())
                        .filter(event -> event.workspaceId() == item.workspaceId()))
                .isEmpty();

        assertThat(readiness(
                        pulls.findById(pullId).orElseThrow(),
                        new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        var duplicate =
                events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(duplicate.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(duplicate.getReason()).isEqualTo(ReviewRequestReason.CONCURRENT_DUPLICATE);
        assertThat(duplicate.getFact().getStopReason()).isEqualTo(Stop.DUPLICATE_VERSION);
        assertThat(duplicate.getItemVersion()).isNull();
        assertThat(duplicate.getOccurredAt()).isEqualTo(pending.getOccurredAt());
        var retained =
                events.findById(original.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(retained.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(retained.getOccurredAt()).isEqualTo(original.getOccurredAt());
        assertThat(retained.getState()).isEqualTo(original.getState());
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                        UUID.class,
                        item.workspaceId(),
                        item.itemId()))
                .containsExactlyInAnyOrderElementsOf(occasions);
        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactlyInAnyOrderElementsOf(reviewIds);
        assertThat(applicationEvents.stream(ItemEventRecorded.class, ItemEventRecorded::itemId, item.itemId())
                        .filter(event -> event.workspaceId() == item.workspaceId())
                        .count())
                .isEqualTo(recorded + 1);
        assertThat(source.pin(item, null).version()).isEqualTo(prepared.version());
        var retired = resultRows.findById(current.getId()).orElseThrow();
        assertThat(retired.getItemVersion()).isEqualTo(intervening.value());
        assertThat(retired.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(resultRows.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .doesNotContain(current.getId());
        assertThat(applicationEvents.stream(ItemSourceObserved.class, ItemSourceObserved::itemId, item.itemId())
                        .filter(event -> event.workspaceId() == item.workspaceId()))
                .isEmpty();
    }

    private void synchronizeHead(Prepared prepared, String head, boolean withoutBase) {
        transactions.executeWithoutResult(ignored -> {
            long pullId = Objects.requireNonNull(prepared.item().sourceId());
            if (withoutBase) jdbc.update("UPDATE issue SET base_ref_oid=NULL WHERE id=?", pullId);
            var pull = pulls.findById(pullId).orElseThrow();
            pull.setHeadRefOid(head);
            pulls.saveAndFlush(pull);
            var context = new EventContext(
                    UUID.randomUUID(),
                    Instant.now(),
                    prepared.item().workspaceId(),
                    null,
                    DataSource.WEBHOOK,
                    "synchronize",
                    UUID.randomUUID().toString(),
                    IdentityProviderType.GITLAB,
                    Objects.requireNonNull(pull.getAuthor()).getId());
            publisher.publishEvent(
                    new ScmDomainEvent.PullRequestSynchronized(ScmEventPayload.PullRequestData.from(pull), context));
        });
    }

    @Test
    void shouldWithholdAPendingOccasionWhenTheHeadMovesBeforeItsDiffBaseIsKnown() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        transactions.executeWithoutResult(ignored -> {
            var moved = pulls.findById(pull.getId()).orElseThrow();
            moved.setHeadRefOid("c".repeat(40));
            moved.setBaseRefOid("a".repeat(40));
            publisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(
                    ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(moved)), context(prepared)));
        });

        var withheld = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.VERSION_SUPERSEDED);
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"title", "body"})
    void shouldWithholdAPendingOccasionWhenItsTextChangesBeforeItsDiffBaseIsKnown(String field) {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        transactions.executeWithoutResult(ignored -> {
            var edited = pulls.findById(pull.getId()).orElseThrow();
            if (field.equals("title")) edited.setTitle("A retitled change");
            else edited.setBody("A rewritten description");
            publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    ScmEventPayload.PullRequestData.from(pulls.saveAndFlush(edited)),
                    Set.of(field),
                    context(prepared)));
        });

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();

        var withheld = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.VERSION_SUPERSEDED);
        assertThat(withheld.getItemVersion()).isNull();
        var edit = jdbc.queryForObject(
                "SELECT item_version FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                String.class,
                prepared.item().workspaceId(),
                prepared.item().itemId(),
                ScmItemEvents.PULL_REQUEST_EDITED.value());
        assertThat(edit)
                .isEqualTo(source.pin(prepared.item(), null).version().value())
                .isNotEqualTo(prepared.version().value());
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldWithholdAPendingOccasionWhenAClosedIssueChangesBeforeItsDiffBaseIsKnown() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        long pullId = Objects.requireNonNull(prepared.item().sourceId());
        long issueId = Objects.requireNonNull(transactions.execute(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            var issue = new Issue();
            issue.setNativeId(nativeId());
            issue.setProviderId(pull.getProviderId());
            issue.setRepository(pull.getRepository());
            issue.setNumber(4);
            issue.setTitle("The problem");
            issue.setBody("What is wrong");
            issue.setState(Issue.State.OPEN);
            issue.setAuthor(pull.getAuthor());
            issue.setHtmlUrl(pull.getHtmlUrl() + "/issues/4");
            issue.setCreatedAt(Instant.now());
            issue.setUpdatedAt(Instant.now());
            issue = issueRows.saveAndFlush(issue);
            pull.replaceClosingIssues(Set.of(issue));
            pulls.saveAndFlush(pull);
            return issue.getId();
        }));
        withoutBase(prepared);
        publish(prepared);
        var pending = onlyEvent(prepared);
        transactions.executeWithoutResult(ignored -> {
            var issue = issueRows.findById(issueId).orElseThrow();
            issue.setBody("What is wrong, restated");
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    ScmEventPayload.IssueData.from(issueRows.saveAndFlush(issue)), Set.of("body"), context(prepared)));
        });

        var withheld = events.findById(pending.getId()).map(OccasionHistory::of).orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.VERSION_SUPERSEDED);
        assertThat(itemReviews(prepared)).isEmpty();
    }

    @Test
    void shouldKeepOnePendingOccasionAndOneReviewWhenTheHookIsRedelivered() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = withoutBase(prepared);
        for (int delivery = 0; delivery < 3; delivery++) publish(prepared);
        var pending = onlyEvent(prepared);
        assertThat(pending.getItemVersion()).isNull();

        assertThat(readiness(pull, new GitLabMergeRequestReadinessReader.DiffRefs("b".repeat(40), "a".repeat(40))))
                .isTrue();
        publish(prepared);

        var resolved = onlyEvent(prepared);
        assertThat(resolved.getId()).isEqualTo(pending.getId());
        assertThat(resolved.getItemVersion()).isEqualTo(prepared.version().value());
        assertThat(resolved.getState()).isEqualTo(ItemEventState.STARTED);
        assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
            assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
            assertThat(review.getItemVersion()).isEqualTo(prepared.version().value());
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStartOneRequestedReviewWhenSyncFindsACommand(IdentityProviderType type) {
        var prepared = prepare(type, false);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        long noteId = nativeId();
        Instant createdAt = Instant.now();

        syncCommand(prepared, pull, author, type, noteId, createdAt, createdAt);
        assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
            assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
            assertThat(review.getRequestedById()).isEqualTo(account(author));
            assertThat(review.command().orElseThrow().commentId()).isEqualTo(noteId);
        });

        syncCommand(prepared, pull, author, type, noteId, createdAt, createdAt);
        assertThat(itemReviews(prepared)).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldIgnoreAnOldOrEditedCommandFoundBySync(IdentityProviderType type) {
        var prepared = prepare(type, false);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        Instant now = Instant.now();
        Instant old = now.minus(Duration.ofHours(6)).minusSeconds(1);

        syncCommand(prepared, pull, author, type, nativeId(), old, old);
        syncCommand(prepared, pull, author, type, nativeId(), null, null);
        syncCommand(prepared, pull, author, type, nativeId(), now.minusSeconds(1), now);

        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(commandReplies(prepared)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,true", "GITHUB,false", "GITLAB,true", "GITLAB,false"})
    void shouldKeepOneReviewWhenBothSyncAndWebhookFindTheCommand(IdentityProviderType type, boolean syncFirst) {
        var prepared = prepareWebhookCommand(type);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        long noteId = nativeId();
        Instant at = Instant.now();
        Runnable sync = () -> syncCommand(prepared, pull, author, type, noteId, at, at);
        Runnable webhook = webhookCommand(prepared, pull, author, type, noteId, at);

        if (syncFirst) {
            sync.run();
            assertThat(itemReviews(prepared)).hasSize(1);
            webhook.run();
            assertThat(commandEvents(prepared, noteId)).hasSize(2);
        } else {
            webhook.run();
            assertThat(itemReviews(prepared)).hasSize(1);
            sync.run();
            assertThat(commandEvents(prepared, noteId)).hasSize(1);
        }

        assertThat(itemReviews(prepared)).hasSize(1);
        assertThat(commandReplies(prepared)).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepOneReviewWhenSyncAndWebhookWriteTheCommandConcurrently(IdentityProviderType type) throws Exception {
        var prepared = prepareWebhookCommand(type);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        long noteId = nativeId();
        Instant at = Instant.now();
        var together = new CountDownLatch(2);
        Runnable webhook = webhookCommand(prepared, pull, author, type, noteId, at);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var sync = executor.submit(
                    () -> raceCommandWrite(together, () -> syncCommand(prepared, pull, author, type, noteId, at, at)));
            var delivery = executor.submit(() -> raceCommandWrite(together, webhook));
            sync.get(60, TimeUnit.SECONDS);
            delivery.get(60, TimeUnit.SECONDS);
        }

        assertThat(itemReviews(prepared)).hasSize(1);
        assertThat(commandReplies(prepared)).isZero();
    }

    private void raceCommandWrite(CountDownLatch together, Runnable write) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                if (attempt == 1) {
                    transactions.executeWithoutResult(status -> {
                        together.countDown();
                        awaitLatch(together);
                        write.run();
                    });
                } else {
                    write.run();
                }
                return;
            } catch (DataIntegrityViolationException conflict) {
                if (attempt == 3
                        || !Objects.toString(conflict.getMostSpecificCause().getMessage(), "")
                                .contains("uq_issue_comment_provider_native_id")) throw conflict;
            } catch (ConcurrencyFailureException conflict) {
                if (attempt == 3) throw conflict;
            }
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldAnswerOnceWhenSyncAndWebhookFindAnUnauthorizedCommand(IdentityProviderType type) {
        var prepared = prepareWebhookCommand(type);
        var pull = commandPull(prepared);
        var provider = providers.findById(pull.getProviderId()).orElseThrow();
        confirmSource(prepared.item());
        var commenter =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "unlinked-" + UUID.randomUUID(), provider));
        long noteId = nativeId();
        Instant at = Instant.now();

        syncCommand(prepared, pull, commenter, type, noteId, at, at);
        assertThat(commandReplies(prepared)).isEqualTo(1);
        webhookCommand(prepared, pull, commenter, type, noteId, at).run();

        assertThat(commandEvents(prepared, noteId)).hasSize(2);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(commandReplies(prepared)).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,true", "GITHUB,false", "GITLAB,true", "GITLAB,false"})
    void shouldStartNoReviewWhenSyncFindsACommandWhileReviewIsStopped(IdentityProviderType type, boolean workspace) {
        var prepared = prepare(type, false);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        if (workspace) {
            var paused = workspaces.findById(prepared.item().workspaceId()).orElseThrow();
            paused.suspend();
            workspaces.saveAndFlush(paused);
        } else {
            stop(eventPractice(prepared));
        }
        Instant at = Instant.now();
        syncCommand(prepared, pull, author, type, nativeId(), at, at);

        assertThat(itemReviews(prepared)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,moved",
        "GITLAB,moved",
        "GITHUB,missing",
        "GITLAB,missing",
        "GITLAB,visibility",
        "GITHUB,time",
        "GITLAB,time"
    })
    void shouldStoreWithoutAnswerWhenSyncCannotVerifyTheCommand(IdentityProviderType type, String reason) {
        var prepared = prepare(type, false);
        var pull = commandPull(prepared);
        long noteId = nativeId();
        Instant at = Instant.now();
        var head = switch (reason) {
            case "moved" -> "c".repeat(40);
            case "missing" -> null;
            default -> pull.getHeadRefOid();
        };
        syncCommand(
                prepared,
                pull,
                commandAuthor(pull),
                type,
                noteId,
                at,
                reason.equals("time") ? null : at,
                new CommentRead(
                        head,
                        !reason.equals("visibility"),
                        Objects.requireNonNull(prepared.item().connectionId())));
        assertThat(commandEvents(prepared, noteId)).isEmpty();
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(commandReplies(prepared)).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveSharedRepositoryCommandsToTheWebhook(IdentityProviderType type) {
        var prepared = prepareWebhookCommand(type);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        var repository = repositories.findById(pull.requireRepository().getId()).orElseThrow();
        var other = fixture(
                        type,
                        providers
                                .findById(repository.getProviderId())
                                .orElseThrow()
                                .getServerUrl())
                .workspace();
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                other, repository.getNameWithOwner() + "-before-rename", repository.getNativeId()));
        other.suspend();
        workspaces.saveAndFlush(other);
        long noteId = nativeId();
        Instant at = Instant.now();
        syncCommand(prepared, pull, author, type, noteId, at, at);
        assertThat(commandEvents(prepared, noteId)).isEmpty();
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(commandReplies(prepared)).isZero();
        webhookCommand(prepared, pull, author, type, noteId, at).run();
        assertThat(itemReviews(prepared)).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldOnlyRecoverAGitLabDiffCommandWithKnownVisibility(boolean visible) {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var pull = commandPull(prepared);
        var author = commandAuthor(pull);
        long noteId = nativeId();
        long workspaceId = prepared.item().workspaceId();
        Instant at = Instant.now();
        var threadData = new GitLabPullRequestReviewThreadProcessor.ThreadData(
                "gid://gitlab/Discussion/abc123", null, null, "File.java", 1, null, null, null, null, at, null);
        var thread = Objects.requireNonNull(
                gitLabThreads.findOrCreateThread(threadData, pull, pull.getProviderId(), workspaceId));
        var note = new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                "gid://gitlab/DiffNote/" + noteId,
                "/hephaestus review",
                null,
                "File.java",
                1,
                null,
                "File.java",
                null,
                null,
                null,
                null,
                at,
                at);
        var comment = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                thread, pull, author, pull.getProviderId(), null, null, workspaceId, true, author.getNativeId());

        assertThat(gitLabDiffComments.findOrCreateComment(
                        note,
                        comment,
                        new CommentRead(
                                pull.getHeadRefOid(),
                                visible,
                                Objects.requireNonNull(prepared.item().connectionId()))))
                .isNotNull();
        if (!visible) {
            assertThat(commandEvents(prepared, noteId)).isEmpty();
            assertThat(itemReviews(prepared)).isEmpty();
            assertThat(commandReplies(prepared)).isZero();
            return;
        }
        assertThat(itemReviews(prepared))
                .singleElement()
                .satisfies(review ->
                        assertThat(review.command().orElseThrow().commentId()).isEqualTo(noteId));
        assertThat(gitLabDiffComments.findOrCreateComment(
                        note,
                        comment,
                        new CommentRead(
                                pull.getHeadRefOid(),
                                true,
                                Objects.requireNonNull(prepared.item().connectionId()))))
                .isNotNull();
        assertThat(commandEvents(prepared, noteId)).hasSize(1);
    }

    private List<BotCommandReceivedEvent> commandEvents(Prepared prepared, long noteId) {
        return applicationEvents
                .of(
                        BotCommandReceivedEvent.class,
                        BotCommandReceivedEvent::workspaceId,
                        prepared.item().workspaceId())
                .stream()
                .filter(event -> event.commentId() == noteId)
                .toList();
    }

    private void confirmSource(ItemRef item) {
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=? AND connection_id=?",
                item.workspaceId(),
                item.connectionId());
    }

    private Prepared prepareWebhookCommand(IdentityProviderType type) {
        if (type != IdentityProviderType.GITLAB) return prepare(type, false);
        var fixture = fixture(type, context.getBean(GitLabServers.class).require(null));
        return prepare(fixture, false, Map.of(), false, List.of(), null);
    }

    private PullRequest commandPull(Prepared prepared) {
        return pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                .orElseThrow();
    }

    private User commandAuthor(PullRequest pull) {
        return users.findById(Objects.requireNonNull(pull.getAuthor()).getId()).orElseThrow();
    }

    private Runnable webhookCommand(
            Prepared prepared, PullRequest pull, User author, IdentityProviderType type, long noteId, Instant at) {
        var repository = repositories
                .findById(Objects.requireNonNull(pull.getRepository()).getId())
                .orElseThrow();
        var payload = mapper.createObjectNode();
        if (type == IdentityProviderType.GITHUB) {
            payload.put("action", "created");
            var issue = payload.putObject("issue");
            issue.put("number", pull.getNumber()).putObject("pull_request");
            payload.putObject("repository")
                    .put("id", repository.getNativeId())
                    .put("full_name", repository.getNameWithOwner());
            var comment = payload.putObject("comment");
            comment.put("id", noteId)
                    .put("node_id", "comment-" + noteId)
                    .put("body", "/hephaestus review")
                    .put("created_at", at.toString())
                    .put("updated_at", at.toString());
            comment.putObject("user")
                    .put("id", author.getNativeId())
                    .put("login", author.getLogin())
                    .put("type", "User");
            var event = mapper.treeToValue(payload, GitHubIssueCommentEventDTO.class);
            return () -> transactions.executeWithoutResult(status -> TestEventAttempt.handleIn(
                    prepared.item().workspaceId(),
                    prepared.item().connectionId(),
                    context.getBean(GitHubIssueCommentEventHandler.class),
                    event,
                    TestEventAttempt.receivedAt(Instant.now())));
        }

        payload.putObject("project")
                .put("id", repository.getNativeId())
                .put("path_with_namespace", repository.getNameWithOwner());
        payload.putObject("merge_request")
                .put("id", pull.getNativeId())
                .put("iid", pull.getNumber())
                .put("target_project_id", repository.getNativeId());
        payload.putObject("user").put("id", author.getNativeId()).put("username", author.getLogin());
        payload.putObject("object_attributes")
                .put("id", noteId)
                .put("note", "/hephaestus review")
                .put("action", "create")
                .put("noteable_type", "MergeRequest")
                .put("noteable_id", pull.getNativeId())
                .put("project_id", repository.getNativeId())
                .put("discussion_id", "abc123")
                .put("author_id", author.getNativeId())
                .put("created_at", at.toString())
                .put("updated_at", at.toString());
        var event = mapper.treeToValue(payload, GitLabNoteEventDTO.class);
        var workspace = workspaces.findById(prepared.item().workspaceId()).orElseThrow();
        var route = new GitLabRouteTestFixtures.Deliveries(
                connections,
                context.getBean(ConnectionSettings.class),
                context.getBean(GitLabProjectAdmission.class),
                mapper,
                transactions,
                context.getBean(GitLabServers.class).require(null),
                context.getBeanProvider(ProviderEventProof.class)
                        .orderedStream()
                        .toList());
        return () -> route.handle(
                workspace,
                repository,
                event,
                () -> transactions.executeWithoutResult(status -> TestEventAttempt.handleIn(
                        prepared.item().workspaceId(),
                        prepared.item().connectionId(),
                        context.getBean(GitLabNoteEventHandler.class),
                        event,
                        TestEventAttempt.receivedAt(Instant.now()))));
    }

    private void syncCommand(
            Prepared prepared,
            PullRequest pull,
            User author,
            IdentityProviderType type,
            long noteId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt) {
        syncCommand(
                prepared,
                pull,
                author,
                type,
                noteId,
                createdAt,
                updatedAt,
                new CommentRead(
                        pull.getHeadRefOid(),
                        true,
                        Objects.requireNonNull(prepared.item().connectionId())));
    }

    private void syncCommand(
            Prepared prepared,
            PullRequest pull,
            User author,
            IdentityProviderType type,
            long noteId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            CommentRead read) {
        long workspaceId = prepared.item().workspaceId();
        if (type == IdentityProviderType.GITHUB) {
            var repository = repositories
                    .findById(Objects.requireNonNull(pull.getRepository()).getId())
                    .orElseThrow();
            var actor = new GitHubUserDTO(null, author.getNativeId(), author.getLogin(), null, null, null, null);
            var dto = new GitHubCommentDTO(
                    noteId, "comment-" + noteId, null, "/hephaestus review", actor, createdAt, updatedAt);
            assertThat(gitHubCommandComments.process(
                            dto, pull.getNumber(), gitHubContext(workspaceId, repository.getId(), null), read))
                    .isNotNull();
        } else {
            var dto = new SyncNoteData(
                    noteId,
                    "/hephaestus review",
                    null,
                    "gid://gitlab/User/" + author.getNativeId(),
                    author.getLogin(),
                    null,
                    null,
                    null,
                    false,
                    createdAt == null ? null : createdAt.toString(),
                    updatedAt == null ? null : updatedAt.toString());
            assertThat(gitLabCommandComments.processFromSync(
                            dto, pull, pull.getProviderId(), workspaceId, "gid://gitlab/Discussion/abc123", read))
                    .isNotNull();
        }
    }

    private int commandReplies(Prepared prepared) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'",
                Integer.class,
                prepared.item().workspaceId()));
    }

    @Test
    void shouldStartOneRequestedReviewWhenTheSameCommandNoteArrivesThreeTimes() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var author = Objects.requireNonNull(transactions.execute(ignored -> users.findById(
                        Objects.requireNonNull(pulls.findById(Objects.requireNonNull(
                                                prepared.item().sourceId()))
                                        .orElseThrow()
                                        .getAuthor())
                                .getId())
                .orElseThrow()));
        long noteId = nativeId();
        for (int delivery = 0; delivery < 3; delivery++) command(prepared, author, noteId);

        assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
            assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
            assertThat(review.command())
                    .contains(new ReviewRequest.CommentAnswer(IntegrationKind.GITLAB, noteId, null));
            assertThat(review.getRequestedById()).isEqualTo(account(author));
            assertThat(review.getItemVersion()).isEqualTo(prepared.version().value());
        });
    }

    @Test
    void shouldNotSayThatNoReviewStartedWhenTheSameCommandNoteArrivesTwiceAtOnce() throws Exception {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var author = Objects.requireNonNull(transactions.execute(ignored -> users.findById(
                        Objects.requireNonNull(pulls.findById(Objects.requireNonNull(
                                                prepared.item().sourceId()))
                                        .orElseThrow()
                                        .getAuthor())
                                .getId())
                .orElseThrow()));
        long noteId = nativeId();
        var together = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var deliveries = new ArrayList<Future<?>>();
            for (int delivery = 0; delivery < 2; delivery++) {
                deliveries.add(executor.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    command(prepared, author, noteId, "gid://gitlab/MergeRequest/7 gid://gitlab/Discussion/abc");
                    return null;
                }));
            }
            for (var delivery : deliveries) delivery.get(60, TimeUnit.SECONDS);
        }

        assertThat(itemReviews(prepared)).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'",
                        Integer.class,
                        prepared.item().workspaceId()))
                .isZero();
    }

    @Test
    void shouldStartNoReviewWhenACommenterHasNoStandingOnTheWork() {
        var prepared = prepare(IdentityProviderType.GITLAB, false);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.test")
                .orElseThrow();
        var colleague =
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "colleague-" + UUID.randomUUID(), provider));
        TestUserFactory.ensureAccountForUser(accounts, identities, colleague);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,joined_at) VALUES (?,?,'MEMBER',now())",
                prepared.item().workspaceId(),
                account(colleague));

        command(prepared, colleague, nativeId());

        assertThat(itemReviews(prepared)).isEmpty();
    }

    private PullRequest withoutBase(Prepared prepared) {
        long id = Objects.requireNonNull(prepared.item().sourceId());
        // A merge request hook stores the head before GitLab has paired a diff base with it.
        jdbc.update("UPDATE issue SET base_ref_oid = NULL WHERE id = ?", id);
        return pulls.findById(id).orElseThrow();
    }

    private OccasionHistory onlyEvent(Prepared prepared) {
        var ids = jdbc.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                UUID.class,
                prepared.item().workspaceId(),
                prepared.item().itemId(),
                prepared.name().value());
        assertThat(ids).hasSize(1);
        return events.findById(ids.getFirst()).map(OccasionHistory::of).orElseThrow();
    }

    private List<Review> itemReviews(Prepared prepared) {
        return reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                prepared.item().workspaceId(), prepared.item().itemId());
    }

    private EventContext context(Prepared prepared) {
        return ((ScmDomainEvent.ContextualEvent) prepared.event()).context();
    }

    private boolean readiness(PullRequest pull, GitLabMergeRequestReadinessReader.DiffRefs diffRefs) {
        var repository = repositories
                .findById(Objects.requireNonNull(pull.getRepository()).getId())
                .orElseThrow();
        var facts = new GitLabMergeRequestReadinessReader.Facts(
                repository.getNativeId(),
                pull.getNativeId(),
                "opened",
                Instant.now(),
                Objects.requireNonNull(pull.getHeadRefOid()),
                true,
                "mergeable",
                null,
                GitLabHeadPipeline.NO_PIPELINE,
                List.of(),
                null,
                GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                null,
                diffRefs);
        return mergeRequestReadiness.applyReadiness(
                repository,
                pull.getNumber(),
                facts,
                Instant.now(),
                ProcessingContext.forWebhook(repository.getId(), repository, "update", IdentityProviderType.GITLAB));
    }

    private void command(Prepared prepared, User commenter, long noteId) {
        command(prepared, commenter, noteId, null);
    }

    private void command(Prepared prepared, User commenter, long noteId, @Nullable String address) {
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(new BotCommandReceivedEvent(
                IntegrationKind.GITLAB,
                prepared.item().workspaceId(),
                prepared.item().itemId(),
                providerId(commenter),
                commenter.getNativeId(),
                noteId,
                address)));
    }

    private long account(User user) {
        return Objects.requireNonNull(transactions.execute(ignored -> identities
                .findActiveByProviderSubject(providerId(user), Long.toString(user.getNativeId()), null)
                .orElseThrow()
                .getAccount()
                .getId()));
    }

    private long providerId(User user) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT provider_id FROM \"user\" WHERE id = ?", Long.class, user.getId()));
    }

    private OccasionHistory event(Prepared prepared) {
        return events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                        prepared.item().workspaceId(),
                        prepared.item().itemId(),
                        prepared.name().value(),
                        prepared.version().value())
                .map(OccasionHistory::of)
                .orElseThrow();
    }

    private void publish(Prepared prepared) {
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(prepared.event()));
    }

    private Prepared prepare(IdentityProviderType type, boolean reviewed) {
        return prepare(type, reviewed, Map.of(), false);
    }

    private Prepared prepare(
            IdentityProviderType type, boolean reviewed, Map<String, Set<String>> state, boolean draft) {
        return prepare(type, reviewed, state, draft, List.of());
    }

    private Prepared prepare(
            IdentityProviderType type,
            boolean reviewed,
            Map<String, Set<String>> state,
            boolean draft,
            List<ItemEventName> alsoOn) {
        return prepare(type, reviewed, state, draft, alsoOn, null);
    }

    /** The work moves while the practice is stopped. The resume starts nothing, and the next push starts a review. */
    @Test
    void shouldStartNoReviewFromAnEventWhileThePracticeIsStoppedAndReplayNoneAfterTheResume() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long practice = eventPractice(prepared);
        stop(practice);

        publish(prepared);
        closeWindows(prepared);
        assertThat(itemReviews(prepared)).isEmpty();

        resume(practice);
        closeWindows(prepared);
        assertThat(itemReviews(prepared)).isEmpty();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM review_occasion WHERE workspace_id=? AND state='WAITING'",
                                Long.class,
                                prepared.item().workspaceId()))
                .isZero();

        deliver(
                prepared,
                "synchronize",
                pullRequestPayload(prepared, "c".repeat(40), Instant.now().plusSeconds(60)));
        closeWindows(prepared);
        assertThat(membersOf(
                        prepared.item().workspaceId(), newestReview(prepared).getId()))
                .containsOnlyKeys(practice);
    }

    /** Before the stop, the version owed the practice for its checks. The stop ends that debt for good. */
    @Test
    void shouldNotFinishWhatAVersionOwedAPracticeThatAnAdminStoppedAndResumed() {
        var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(), ReadNeed.REQUIRED);
        long workspace = prepared.item().workspaceId();
        long practice = eventPractice(prepared);
        setFeedbackMode(practice, FeedbackMode.OFF);
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.observeHeadChecks(Objects.requireNonNull(pull.getHeadRefOid()), CheckState.PENDING, true);
            pulls.saveAndFlush(pull);
        });
        publish(prepared);
        var opened = newestReview(prepared);
        assertThat(reasonOf(membersOf(workspace, opened.getId()), practice)).isEqualTo("CHECKS_PENDING");

        stop(practice);
        resume(practice);
        settleChecks(prepared);
        closeWindows(prepared);

        assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(opened.getId());
    }

    private long eventPractice(Prepared prepared) {
        return practices
                .findByWorkspaceIdAndSlug(prepared.item().workspaceId(), "event-test")
                .orElseThrow()
                .getId();
    }

    private void stop(long practiceId) {
        jdbc.update("UPDATE practice SET state='STOPPED', stopped_at=clock_timestamp() WHERE id=?", practiceId);
    }

    private void resume(long practiceId) {
        jdbc.update("UPDATE practice SET state='ACTIVE' WHERE id=?", practiceId);
    }

    /** @param checks how the practice reads the pull request's checks, or null when it does not read them */
    private Prepared prepare(
            IdentityProviderType type,
            boolean reviewed,
            Map<String, Set<String>> state,
            boolean draft,
            List<ItemEventName> alsoOn,
            @Nullable ReadNeed checks) {
        return prepare(fixture(type), reviewed, state, draft, alsoOn, checks);
    }

    private Prepared prepare(
            Fixture fixture,
            boolean reviewed,
            Map<String, Set<String>> state,
            boolean draft,
            List<ItemEventName> alsoOn,
            @Nullable ReadNeed checks) {
        var workspace = fixture.workspace();
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        TestUserFactory.ensureAccountForUser(accounts, identities, fixture.author());
        long account = Objects.requireNonNull(identities
                .findActiveByProviderSubject(
                        Objects.requireNonNull(fixture.provider().getId()),
                        Long.toString(fixture.author().getNativeId()),
                        null)
                .orElseThrow()
                .getAccount()
                .getId());
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,role_source,joined_at) VALUES (?,?,'OWNER','PERSON',now())",
                workspace.getId(),
                account);
        var kind = reviewed ? ScmItemEvents.PULL_REQUEST_REVIEW : ScmItemEvents.PULL_REQUEST;
        var name = reviewed ? ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED : ScmItemEvents.PULL_REQUEST_OPENED;
        var original = DefinitionTestFixtures.definition(kind, "Describe the work", "Explain the work.", null);
        var definition = new PracticeDefinition(
                original.name(),
                new ReviewOn(Stream.concat(Stream.of(name), alsoOn.stream()).toList(), state),
                original.appliesWhen(),
                reviewed ? AboutRole.REVIEWER : AboutRole.AUTHOR,
                checks == null
                        ? original.reads()
                        : new PracticeReads(Stream.concat(
                                        original.reads().sources().stream(),
                                        Stream.of(new PracticeReadSource(PullRequestChecksRecord.KIND, checks)))
                                .toList()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance());
        versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "event-test", kind, definition, null, 0, account));
        var pull = new PullRequest();
        pull.setNativeId(nativeId());
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(3);
        pull.setTitle("A bounded change");
        pull.setBody("Describe this change");
        pull.setState(Issue.State.OPEN);
        pull.setDraft(draft);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/3");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setBaseRefName("main");
        pull.setHeadRefName("topic");
        pull.setBaseRefOid("a".repeat(40));
        pull.setHeadRefOid("b".repeat(40));
        pull.setCommits(1);
        pull = pulls.saveAndFlush(pull);
        var holder = repositoryItem(fixture);
        var ref = writer.upsert(new ItemRegistration(
                workspace.getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                workspace.getId(),
                null,
                DataSource.WEBHOOK,
                "created",
                UUID.randomUUID().toString(),
                fixture.provider().getType(),
                fixture.author().getId());
        ScmDomainEvent.Event event;
        if (reviewed) {
            var review = new PullRequestReview();
            review.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
            review.setNativeId(nativeId());
            review.setPullRequest(pull);
            review.setAuthor(fixture.author());
            review.setBody("Review this change");
            review.setState(PullRequestReview.State.COMMENTED);
            review.setCommitId(pull.getHeadRefOid());
            review.setSubmittedAt(Instant.now());
            review.setHtmlUrl(pull.getHtmlUrl() + "#review");
            review = providerReviews.saveAndFlush(review);
            ref = writer.upsert(new ItemRegistration(
                    workspace.getId(), ScmItemEvents.PULL_REQUEST_REVIEW, review.getId(), ref.itemId(), null));
            event = new ScmDomainEvent.ReviewSubmitted(
                    ScmEventPayload.ReviewData.from(review).orElseThrow(), context);
        } else {
            event = new ScmDomainEvent.PullRequestCreated(ScmEventPayload.PullRequestData.from(pull), context);
        }
        return new Prepared(ref, source.pin(ref, null).version(), name, event);
    }

    /**
     * A merged pull request reported by its merge. Its author, its merger and the person who approved it before the
     * merge are three people; the practice is about the merger and keeps the fixture definition's criteria.
     */
    private MergedWork mergedWork(IdentityProviderType type) {
        var fixture = fixture(type);
        var workspace = fixture.workspace();
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        var author = fixture.author();
        var merger = users.saveAndFlush(
                TestUserFactory.createUser(nativeId(), author.getLogin() + "-merger", fixture.provider()));
        var approver = users.saveAndFlush(
                TestUserFactory.createUser(nativeId(), author.getLogin() + "-approver", fixture.provider()));
        TestUserFactory.ensureAccountForUser(accounts, identities, author);
        TestUserFactory.ensureAccountForUser(accounts, identities, merger);
        long authorAccount = account(author);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,role_source,joined_at) VALUES (?,?,'OWNER','PERSON',now())",
                workspace.getId(),
                authorAccount);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role,joined_at) VALUES (?,?,'MEMBER',now())",
                workspace.getId(),
                account(merger));
        var original = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Describe the work", "Explain the work.", null);
        var definition = new PracticeDefinition(
                original.name(),
                new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_MERGED), Map.of()),
                original.appliesWhen(),
                AboutRole.MERGER,
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance());
        versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "event-test", ScmItemEvents.PULL_REQUEST, definition, null, 0, authorAccount));
        // Whole seconds, so the stored and the captured times compare exactly.
        Instant mergedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        var pull = new PullRequest();
        pull.setNativeId(nativeId());
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(3);
        pull.setTitle("A bounded change");
        pull.setBody("Describe this change");
        pull.setState(Issue.State.MERGED);
        pull.setMerged(true);
        pull.setMergedAt(mergedAt);
        pull.setClosedAt(mergedAt);
        pull.setMergedBy(merger);
        pull.setAuthor(author);
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/3");
        pull.setCreatedAt(mergedAt.minusSeconds(7200));
        pull.setUpdatedAt(mergedAt);
        pull.setBaseRefName("main");
        pull.setHeadRefName("topic");
        pull.setBaseRefOid("a".repeat(40));
        pull.setHeadRefOid("b".repeat(40));
        pull.setCommits(1);
        pull = pulls.saveAndFlush(pull);
        Instant approvedAt = mergedAt.minusSeconds(600);
        var approval = approve(Objects.requireNonNull(pull.getId()), approver, approvedAt, "b".repeat(40));
        var holder = repositoryItem(fixture);
        var ref = writer.upsert(new ItemRegistration(
                workspace.getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                workspace.getId(),
                null,
                DataSource.WEBHOOK,
                "merge",
                UUID.randomUUID().toString(),
                type,
                merger.getId());
        var event = new ScmDomainEvent.PullRequestMerged(ScmEventPayload.PullRequestData.from(pull), context);
        var prepared = new Prepared(ref, source.pin(ref, null).version(), ScmItemEvents.PULL_REQUEST_MERGED, event);
        return new MergedWork(prepared, fixture.provider(), author, merger, approver, approval, approvedAt, mergedAt);
    }

    private record MergedWork(
            Prepared prepared,
            IdentityProvider provider,
            User author,
            User merger,
            User approver,
            PullRequestReview approval,
            Instant approvedAt,
            Instant mergedAt) {}

    /** An approval of the pull request {@code pullId} by {@code approver}, submitted on {@code commit}. */
    private PullRequestReview approve(long pullId, User approver, Instant submittedAt, String commit) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            var pull = pulls.findById(pullId).orElseThrow();
            var review = new PullRequestReview();
            review.setProviderId(pull.getProviderId());
            review.setNativeId(nativeId());
            review.setPullRequest(pull);
            review.setAuthor(users.findById(approver.getId()).orElseThrow());
            review.setState(PullRequestReview.State.APPROVED);
            review.setCommitId(commit);
            review.setSubmittedAt(submittedAt);
            review.setHtmlUrl(pull.getHtmlUrl() + "#approval-" + review.getNativeId());
            return providerReviews.saveAndFlush(review);
        }));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    @Test
    void shouldHoldANewerOccasionWhileAnEarlierReviewMeasuresItsPracticeAndRunItWhenThatReviewEnds() {
        var prepared = prepare(
                IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
        long workspace = prepared.item().workspaceId();
        publish(prepared);
        var first = reviews.findByWorkspaceIdAndEventId(
                        workspace, event(prepared).getId())
                .orElseThrow();
        // The earlier review has started, so a newer occasion cannot replace it.
        jdbc.update(
                "UPDATE review SET checks = checks || jsonb_build_object('startedAt', now()) WHERE id=?",
                first.getId());

        deliver(prepared, "synchronize", pullRequestPayload(prepared, "c".repeat(40), Instant.now()), "b".repeat(40));
        var pushed = occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED);
        assertThat(pushed.getState()).isEqualTo(ItemEventState.WAITING);
        assertThat(pushed.getReason()).isEqualTo(ReviewRequestReason.REVIEW_IN_PROGRESS);
        assertThat(reviews.findByWorkspaceIdAndEventId(workspace, pushed.getId()))
                .isEmpty();

        // While the earlier review runs, the closed window is offered again and still waits.
        closeWindows(prepared);
        assertThat(occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED).getState())
                .isEqualTo(ItemEventState.WAITING);

        jdbc.update(
                "UPDATE review SET status='CANCELLED', stop_reason='CANCELLED', completed_at=now() WHERE id=?",
                first.getId());
        closeWindows(prepared);
        // The push also recorded the edit of its head: one review runs at the newest occasion of that window.
        assertThat(itemEvents(prepared))
                .filteredOn(event -> !event.getName().equals(ScmItemEvents.PULL_REQUEST_OPENED.value()))
                .extracting(OccasionHistory::getState)
                .containsOnly(ItemEventState.STARTED, ItemEventState.WITHHELD)
                .containsOnlyOnce(ItemEventState.STARTED);
        assertThat(itemReviews(prepared))
                .hasSize(2)
                .filteredOn(review -> !review.getId().equals(first.getId()))
                .singleElement()
                .satisfies(review -> assertThat(review.getItemVersion()).isEqualTo(pushed.getItemVersion()));
    }

    @Test
    void shouldWithholdAContinuingOccasionWhenEverySelectedPracticeIsCurrentButMeasureAgainOnAMilestone() {
        var prepared = prepare(
                IdentityProviderType.GITHUB,
                false,
                Map.of(),
                false,
                List.of(ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED, ScmItemEvents.PULL_REQUEST_READY));
        long workspace = prepared.item().workspaceId();
        publish(prepared);
        var first = reviews.findByWorkspaceIdAndEventId(
                        workspace, event(prepared).getId())
                .orElseThrow();
        var practice = practices.findByWorkspaceId(workspace).getFirst();
        jdbc.update(
                """
                INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,item_version,
                    outcome,evidence,facts,recorded_at)
                VALUES(?,?,?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'MET','{}'::jsonb,'{}'::jsonb,now())
                """,
                UUID.randomUUID(),
                workspace,
                first.getId(),
                practice.getId(),
                practice.getCurrentVersion().getId(),
                prepared.item().itemId(),
                prepared.item().itemId(),
                workspace,
                prepared.item().itemId(),
                workspace,
                prepared.version().value());
        jdbc.update("UPDATE review SET status='COMPLETE', completed_at=now() WHERE id=?", first.getId());

        settleChecks(prepared);
        var checks = occasion(prepared, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED);
        assertThat(checks.getState()).isEqualTo(ItemEventState.WITHHELD);
        assertThat(checks.getReason()).isEqualTo(ReviewRequestReason.ALREADY_CURRENT);

        // Ready is a milestone: it measures the practice again although its result is current.
        deliver(prepared, "ready_for_review", pullRequestPayload(prepared, "b".repeat(40), Instant.now()));
        var ready = occasion(prepared, ScmItemEvents.PULL_REQUEST_READY);
        assertThat(ready.getState()).isEqualTo(ItemEventState.STARTED);
    }

    @Test
    void shouldWithholdAPracticeThatNeedsTheChecksUntilTheyFinishAndRunItOnTheChecksEvent() {
        var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(), ReadNeed.REQUIRED);
        long workspace = prepared.item().workspaceId();
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.observeHeadChecks(Objects.requireNonNull(pull.getHeadRefOid()), CheckState.PENDING, true);
            pulls.saveAndFlush(pull);
        });
        publish(prepared);
        var opened = event(prepared);
        assertThat(opened.getState()).isEqualTo(ItemEventState.STARTED);
        var waiting =
                reviews.findByWorkspaceIdAndEventId(workspace, opened.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, waiting.getId()))
                .singleElement()
                .satisfies(member -> {
                    assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
                    assertThat(member.getReason()).isEqualTo("CHECKS_PENDING");
                });

        // No practice selects Checks finished: the practice that waits for the checks is selected by it.
        settleChecks(prepared);
        var checks = occasion(prepared, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED);
        assertThat(checks.getState()).isEqualTo(ItemEventState.STARTED);
        var measured =
                reviews.findByWorkspaceIdAndEventId(workspace, checks.getId()).orElseThrow();
        assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, measured.getId()))
                .singleElement()
                .satisfies(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED));
    }

    @Test
    void shouldNeverWaitForTheChecksOfAPracticeThatReadsThemAsOptional() {
        var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(), ReadNeed.OPTIONAL);
        long workspace = prepared.item().workspaceId();
        transactions.executeWithoutResult(ignored -> {
            var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                    .orElseThrow();
            pull.observeHeadChecks(Objects.requireNonNull(pull.getHeadRefOid()), CheckState.PENDING, true);
            pulls.saveAndFlush(pull);
        });
        publish(prepared);
        var review = reviews.findByWorkspaceIdAndEventId(
                        workspace, event(prepared).getId())
                .orElseThrow();
        assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, review.getId()))
                .singleElement()
                .satisfies(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED));
    }

    /** The context of GitHub's processors, which take the stored repository of GitHub. No action means a sync. */
    private de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext gitHubContext(
            long workspaceId, long repositoryId, @Nullable String action) {
        var repository = context.getBean(
                        de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository.class)
                .findById(repositoryId)
                .orElseThrow();
        return action == null
                ? de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext.forSync(
                        workspaceId, repository, IdentityProviderType.GITHUB)
                : de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext.forWebhook(
                        workspaceId, repository, action, IdentityProviderType.GITHUB);
    }

    @Nested
    @TestPropertySource(properties = "hephaestus.item-event-ledger.pull-request-quiet-window=30m")
    class QuietWindow {
        @Autowired
        ReviewFreshness freshness;

        @Autowired
        ReviewJobService reviewJobs;

        @Autowired
        LlmConnectionRepository llmConnections;

        @Autowired
        LlmModelRepository llmModels;

        @Autowired
        LlmModelPriceRepository modelPrices;

        @Autowired
        LlmModelResolver modelResolver;

        @Autowired
        WorkspaceModelAssignmentRepository modelAssignments;

        @Autowired
        AgentRuns runs;

        @TestBean(name = "clock", methodName = "windowClock", enforceOverride = true)
        private @Nullable Clock windowClock;

        static MutableClock windowClock() {
            return new MutableClock(Instant.now(), Clock.systemUTC().getZone());
        }

        @BeforeEach
        void resetWindowClock() {
            var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            advance(Duration.between(clock.instant(), now));
        }

        @Test
        void shouldQueueTheCommentRequestWhenAnOccasionStillWaitsInItsQuietWindow() {
            var prepared = prepare(IdentityProviderType.GITLAB, false);
            var item = prepared.item();
            publish(prepared);
            var opened = event(prepared);
            var closesAt = clock.instant().plus(Duration.ofMinutes(30));
            assertWaitingUntil(opened, closesAt);
            var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            var author = users.findById(Objects.requireNonNull(pull.getAuthor()).getId())
                    .orElseThrow();

            command(prepared, author, nativeId());

            assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
                assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                assertThat(review.getItemVersion()).isEqualTo(opened.getItemVersion());
                assertThat(review.getCreatedAt()).isEqualTo(clock.instant());
            });
            assertWaitingUntil(
                    events.findById(opened.getId()).map(OccasionHistory::of).orElseThrow(), closesAt);
        }

        /** The occasion already left its quiet window, so another offer asks at once and never hides the reason. */
        @ParameterizedTest
        @EnumSource(
                value = ReviewRequestReason.class,
                names = {"COMMIT_AUTHOR_UNKNOWN", "COMMITS_UNREADABLE"})
        void shouldKeepTheReasonOfAWaitForCommitPeopleWhenTheLedgerOffersItAgain(ReviewRequestReason reason) {
            var prepared = prepare(IdentityProviderType.GITHUB, false);
            doReturn(Optional.of(reason)).when(reviewHold).hold(any(), any());
            publish(prepared);
            var opened = event(prepared);
            assertWaitingUntil(opened, clock.instant().plus(Duration.ofMinutes(30)));
            advance(Duration.ofMinutes(30));
            closeDueWindows();
            assertThat(events.findById(opened.getId())
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getReason())
                    .isEqualTo(reason);

            advance(Duration.ofHours(1));
            offerAgain(prepared, opened);

            var waiting =
                    events.findById(opened.getId()).map(OccasionHistory::of).orElseThrow();
            assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(waiting.getReason()).isEqualTo(reason);

            doReturn(Optional.empty()).when(reviewHold).hold(any(), any());
            offerAgain(prepared, opened);

            assertThat(events.findById(opened.getId())
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(ItemEventState.STARTED);
            assertThat(itemReviews(prepared)).hasSize(1);
        }

        @Test
        void shouldQueueAnotherReviewWhenAnAdminRequestsItDuringTheQuietWindow() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            long workspace = prepared.item().workspaceId();
            long requester = memberAccount(workspace);
            var previous = service.request(request(prepared)
                    .origin(ReviewOrigin.REQUEST)
                    .requestedById(requester)
                    .build());
            assertThat(service.cancel(workspace, previous)).isTrue();
            var pushed = push(prepared, "c", "b");
            var closesAt = clock.instant().plus(Duration.ofMinutes(30));
            assertWaitingUntil(pushed, closesAt);

            // The request wait has ended, but the push still waits for the 30-minute quiet window.
            advance(Duration.ofMinutes(16));
            var requested = requestFromWeb(prepared, requester);

            assertThat(itemReviews(prepared))
                    .filteredOn(review -> !review.getId().equals(previous))
                    .singleElement()
                    .satisfies(review -> {
                        assertThat(review.getId()).isEqualTo(requested);
                        assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
                        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                        assertThat(review.getItemVersion()).isEqualTo(pushed.getItemVersion());
                        assertThat(review.getCreatedAt()).isEqualTo(clock.instant());
                    });
            assertWaitingUntil(
                    events.findById(pushed.getId()).map(OccasionHistory::of).orElseThrow(), closesAt);
        }

        @ParameterizedTest(name = "Later push: {0}, window closes at minute {1}")
        @CsvSource({"false, 30", "true, 40"})
        void shouldKeepTheRequestedReviewQueuedWhenItsItemsQuietWindowCloses(boolean laterPush, int dueMinute) {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            var item = prepared.item();
            long workspace = item.workspaceId();
            var firstPushAt = clock.instant();
            var first = push(prepared, "c", "b");
            assertWaitingUntil(first, firstPushAt.plus(Duration.ofMinutes(30)));

            advance(Duration.ofMinutes(5));
            bindPricedReviewModel(workspace);
            var requested = requestFromWeb(prepared, memberAccount(workspace));
            var manual = reviews.findByIdAndWorkspaceId(requested, workspace).orElseThrow();
            assertThat(manual.getItemVersion()).isEqualTo(first.getItemVersion());
            assertThat(manual.getOrderedAt()).isEqualTo(clock.instant());
            var listed = memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, requested);
            assertThat(listed).extracting(ReviewItem::getState).containsExactly(ReviewItemState.LISTED);
            var practice = listed.getFirst();
            // The agent is off in tests, so no ReviewJobEventListener queues the request's job before it commits.
            var jobId = Objects.requireNonNull(transactions.execute(status -> reviewJobs.enqueue(
                    service.find(workspace, requested).orElseThrow(),
                    item.itemId(),
                    assignmentQuery.executable(workspace, requested, item.itemId()))));
            var run = reviewJobs.getJob(workspace, jobId).run();

            if (laterPush) {
                advance(Duration.ofMinutes(5));
                var second = push(prepared, "d", "c");
                assertThat(second.getItemVersion()).isNotEqualTo(first.getItemVersion());
                assertThat(second.getOccurredAt()).isAfter(manual.getOrderedAt());
            }
            assertThat(freshness.capturedCurrentness(workspace, requested))
                    .isEqualTo(laterPush ? Currentness.STALE : Currentness.CURRENT);
            var newest = decisions.open(workspace, item.itemId()).getLast();
            var dueAt = firstPushAt.plus(Duration.ofMinutes(dueMinute));
            assertWaitingUntil(
                    events.findById(newest.id()).map(OccasionHistory::of).orElseThrow(), dueAt);

            advance(Duration.between(clock.instant(), dueAt));
            closeDueWindows();

            var offers = applicationEvents.of(ItemEventOffered.class, ItemEventOffered::itemId, item.itemId());
            assertThat(offers).hasSize(1);
            var held = events.findById(offers.getFirst().eventId())
                    .map(OccasionHistory::of)
                    .orElseThrow();
            assertThat(held.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(held.getReason()).isEqualTo(ReviewRequestReason.REVIEW_IN_PROGRESS);
            var nextDue = dueAt.plus(ledger.pullRequestQuietWindow());
            assertThat(held.getRetryAt()).isEqualTo(nextDue);
            assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
                assertThat(review.getId()).isEqualTo(requested);
                assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                assertThat(review.getItemVersion()).isEqualTo(first.getItemVersion());
                assertThat(review.isCancelRequested()).isFalse();
                assertThat(review.getStopReason()).isNull();
            });
            assertThat(memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspace, requested))
                    .singleElement()
                    .satisfies(member -> {
                        assertThat(member.getPracticeId()).isEqualTo(practice.getPracticeId());
                        assertThat(member.getJobId()).isEqualTo(jobId);
                        assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED);
                        assertThat(member.getReason()).isNull();
                    });
            var queuedJob = reviewJobs.getJob(workspace, jobId);
            assertThat(jobs(prepared)).isEqualTo(1);
            assertThat(queuedJob.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(queuedJob.getCancellationReason()).isNull();
            assertThat(queuedJob.run()).isEqualTo(run);
            var queuedRun = runs.find(run).orElseThrow();
            assertThat(queuedRun.getBand()).isEqualTo(AgentRunBand.INTERACTIVE);
            assertThat(queuedRun.getState()).isEqualTo(AgentRunState.QUEUED);
            assertThat(queuedRun.getLeaseEpoch()).isZero();
            assertThat(jdbc.queryForList(
                            "SELECT id FROM agent_run WHERE workspace_id=? AND concurrency_key=? AND state <> 'ENDED'",
                            UUID.class,
                            workspace,
                            queuedRun.getConcurrencyKey()))
                    .containsExactly(run.id());
            assertThat(runs.dueOf(
                            Set.of(AgentRunKind.REVIEW), List.of(workspace), List.of(queuedRun.getConcurrencyKey())))
                    .extracting(AgentRuns.DueRun::run)
                    .containsExactly(run);
            assertThat(applicationEvents.of(
                            ReviewCancellationRequested.class, ReviewCancellationRequested::reviewId, requested))
                    .isEmpty();

            if (laterPush) {
                assertThat(service.cancel(workspace, requested)).isTrue();
                var cancelled =
                        reviews.findByIdAndWorkspaceId(requested, workspace).orElseThrow();
                assertThat(cancelled.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
                assertThat(cancelled.getStopReason()).isEqualTo(ReviewStopReason.CANCELLED);
                if (reviews.findByWorkspaceIdAndEventId(workspace, newest.id()).isEmpty()) {
                    advance(Duration.between(clock.instant(), nextDue));
                    closeDueWindows();
                }

                var version = source.pin(item, null).version();
                assertThat(version.value()).isEqualTo(newest.itemVersion());
                assertThat(itemReviews(prepared))
                        .filteredOn(review -> review.getOrigin() == ReviewOrigin.EVENT)
                        .singleElement()
                        .satisfies(review -> {
                            assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                            assertThat(review.getEventId()).isEqualTo(newest.id());
                            assertThat(review.getItemVersion()).isEqualTo(version.value());
                        });
                assertThat(events.findById(newest.id())
                                .map(OccasionHistory::of)
                                .orElseThrow()
                                .getState())
                        .isEqualTo(ItemEventState.STARTED);
            }
        }

        /**
         * Binds the workspace's practice-review model at an open price, so a queued job is admitted. The method that a
         * request pins must name the same model, so the planner's model bindings answer from that binding too.
         */
        private void bindPricedReviewModel(long workspace) {
            transactions.executeWithoutResult(status -> {
                AdmittedReviewJobFixtures.snapshot(
                        workspaces.findById(workspace).orElseThrow(),
                        llmConnections,
                        llmModels,
                        modelAssignments,
                        modelResolver,
                        mapper);
                var price = new LlmModelPrice();
                price.setModel(Objects.requireNonNull(reviewBinding(workspace).getInstanceModel()));
                price.setPricingMode(PricingMode.PRICED);
                price.setPer1mInputUsd(BigDecimal.ONE);
                price.setPer1mOutputUsd(BigDecimal.ONE);
                price.setPer1mCacheReadUsd(BigDecimal.ONE);
                price.setPer1mCacheWriteUsd(BigDecimal.ONE);
                price.setEffectiveFrom(Instant.now());
                modelPrices.save(price);
            });
            var routing = mock(RunModelRoutes.class);
            when(routing.routeForPeople(eq(workspace), eq(RunModelUse.PRACTICE_REVIEW), anyList()))
                    .thenAnswer(call -> Optional.of(
                            RunModelPortFixtures.route(workspace, reviewBinding(workspace), modelResolver)));
            var bindings = new ReviewModelBindingsAdapter(routing, reviewMethods, mock(MemberAiPreferences.class));
            when(models.models(eq(workspace), anyList()))
                    .thenAnswer(call -> bindings.models(workspace, call.getArgument(1)));
        }

        private WorkspaceModelAssignment reviewBinding(long workspace) {
            return modelAssignments
                    .findByWorkspaceIdAndPurposeAndDataHandlingTier(
                            workspace, ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED)
                    .orElseThrow();
        }

        private UUID requestFromWeb(Prepared prepared, long requester) {
            var item = prepared.item();
            var outcome = http.post()
                    .uri(
                            "/workspaces/{slug}/practices/review-requests",
                            workspaces
                                    .findById(item.workspaceId())
                                    .orElseThrow()
                                    .getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + requester))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("itemId", Long.toString(item.itemId())))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(ReviewRequestOutcomeDTO.class)
                    .returnResult()
                    .getResponseBody();
            var accepted = Objects.requireNonNull(outcome);
            assertThat(accepted.status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
            return Objects.requireNonNull(accepted.reviewId());
        }

        @Test
        void shouldQueueOneReviewOfTheTenthPushAtTheCap() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            var firstPushAt = clock.instant();
            var cap = firstPushAt.plus(Duration.ofMinutes(60));
            var pushes = new ArrayList<OccasionHistory>();
            var before = "b";
            for (int i = 0; i < 10; i++) {
                String head = Integer.toHexString(i + 1);
                var push = push(prepared, head, before);
                pushes.add(push);
                var quiet = clock.instant().plus(Duration.ofMinutes(30));
                assertWaitingUntil(push, quiet.isBefore(cap) ? quiet : cap);
                before = head;
                if (i < 9) advance(Duration.ofMinutes(6));
            }
            advance(Duration.between(clock.instant(), cap).minusSeconds(1));
            closeDueWindows();
            assertThat(itemReviews(prepared)).isEmpty();
            advance(Duration.ofSeconds(1));
            closeDueWindows();
            // The push and the edit of its head happen at the same time, so either of them can carry the review.
            var newest = pushes.removeLast();
            assertThat(itemReviews(prepared))
                    .extracting(Review::getItemVersion)
                    .containsExactly(newest.getItemVersion());
            offerAgain(prepared, newest);
            for (var older : pushes) {
                var settled =
                        events.findById(older.getId()).map(OccasionHistory::of).orElseThrow();
                assertThat(settled.getReason()).isEqualTo(ReviewRequestReason.COALESCED);
            }
            assertThat(itemReviews(prepared)).singleElement().satisfies(review -> {
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                assertThat(review.getItemVersion()).isEqualTo(newest.getItemVersion());
                assertThat(review.getCreatedAt()).isEqualTo(cap);
            });
        }

        @Test
        void shouldQueueOnlyTheNewestVersionAndLetOtherItemsProceedWhenPushesChurn() {
            var changing = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            var stable = anotherPullRequest(changing, 4);
            var manual = anotherPullRequest(changing, 5);
            var stablePush = push(stable, "c", "b");
            advance(Duration.ofMinutes(5));
            var first = push(changing, "c", "b");
            advance(Duration.ofMinutes(5));
            var second = push(changing, "d", "c");
            advance(Duration.ofMinutes(5));
            var third = push(changing, "e", "d");
            long workspace = manual.item().workspaceId();

            var requested = requests.request(workspace, manual.item().itemId(), memberAccount(workspace));
            assertThat(requested.status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
            assertThat(itemReviews(manual)).singleElement().satisfies(review -> {
                assertThat(review.getId()).isEqualTo(requested.reviewId());
                assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.REQUEST);
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
            });

            advance(Duration.ofMinutes(15));
            closeDueWindows();
            assertThat(itemReviews(stable)).singleElement().satisfies(review -> {
                assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                assertThat(review.getItemVersion()).isEqualTo(stablePush.getItemVersion());
            });
            assertThat(itemReviews(changing)).isEmpty();
            assertWaitingUntil(
                    events.findById(third.getId()).map(OccasionHistory::of).orElseThrow(),
                    clock.instant().plus(Duration.ofMinutes(15)));

            advance(Duration.ofMinutes(15));
            closeDueWindows();
            var current = source.pin(changing.item(), null).version();
            assertThat(current.value()).isEqualTo(third.getItemVersion());
            assertThat(itemReviews(changing)).singleElement().satisfies(review -> {
                assertThat(review.getOrigin()).isEqualTo(ReviewOrigin.EVENT);
                assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                assertThat(review.getItemVersion()).isEqualTo(current.value());
            });
            for (var older : List.of(first, second)) {
                var coalesced =
                        events.findById(older.getId()).map(OccasionHistory::of).orElseThrow();
                assertThat(coalesced.getState()).isEqualTo(ItemEventState.WITHHELD);
                assertThat(coalesced.getReason()).isEqualTo(ReviewRequestReason.COALESCED);
            }
        }

        private void advance(Duration duration) {
            ((MutableClock) Objects.requireNonNull(windowClock)).advance(duration);
        }

        private OccasionHistory push(Prepared prepared, String head, String before) {
            var item = prepared.item();
            var headOid = head.repeat(40);
            deliver(
                    prepared,
                    "synchronize",
                    pullRequestPayload(prepared, headOid, clock.instant().plusSeconds(60)),
                    before.repeat(40),
                    clock.instant());
            var version = source.pin(item, null).version();
            assertThat(ScmVersion.reviewedHead(version)).isEqualTo(headOid);
            return events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                            item.workspaceId(),
                            item.itemId(),
                            ScmItemEvents.PULL_REQUEST_SYNCHRONIZED.value(),
                            version.value())
                    .map(OccasionHistory::of)
                    .orElseThrow();
        }

        private void assertWaitingUntil(OccasionHistory occasion, Instant closesAt) {
            assertThat(occasion.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.QUIET_WINDOW);
            assertThat(occasion.getRetryAt()).isEqualTo(closesAt);
        }

        @Test
        void shouldWithholdOnlyTheNewestOccasionWhenItsItemLeavesTheIndexDuringSelection() throws Exception {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            var item = prepared.item();
            publish(prepared);
            var older = event(prepared);
            var newest = Objects.requireNonNull(transactions.execute(ignored -> itemEvents.record(new ItemEventInput(
                    item.workspaceId(),
                    item.itemId(),
                    ScmItemEvents.PULL_REQUEST_SYNCHRONIZED,
                    prepared.version().value(),
                    null,
                    older.getOccurredAt().plusSeconds(1),
                    FoundBy.WEBHOOK,
                    null,
                    null,
                    source.retain(item, prepared.version(), FoundBy.WEBHOOK)))));
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE review_occasion SET decided_at = now() - interval '31 minutes' WHERE workspace_id=? AND id IN"
                                    + " (?,?)",
                            item.workspaceId(),
                            older.getId(),
                            newest);

            var missingItem = new AtomicReference<@Nullable EntityNotFoundException>();
            doAnswer(call -> {
                        try {
                            return call.callRealMethod();
                        } catch (EntityNotFoundException missing) {
                            missingItem.set(missing);
                            throw missing;
                        }
                    })
                    .when(productItems)
                    .require(item.workspaceId(), item.itemId());
            var read = blockFirstFingerprintRead(item);
            var executor = Executors.newSingleThreadExecutor();
            try {
                var offered = executor.submit(() -> offerAgain(prepared, older));
                awaitLatch(read.reading());
                // The window and first admission read the visible item. The second admission must read it again.
                jdbc.queryForList(
                        "SELECT item_end(workspace_id, id, now()) FROM item WHERE id = ? AND workspace_id = ?",
                        item.itemId(),
                        item.workspaceId());
                read.release().countDown();
                offered.get(30, TimeUnit.SECONDS);

                assertThat(missingItem.get()).isNotNull();
                var waiting =
                        events.findById(older.getId()).map(OccasionHistory::of).orElseThrow();
                assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
                assertThat(waiting.getReason()).isEqualTo(ReviewRequestReason.QUIET_WINDOW);
                var decided = events.findById(newest).map(OccasionHistory::of).orElseThrow();
                assertThat(decided.getState()).isEqualTo(ItemEventState.WITHHELD);
                assertThat(decided.getReason()).isEqualTo(ReviewRequestReason.ITEM_NOT_VISIBLE);
                assertThat(decided.getRetryAt()).isNull();
                assertThat(itemReviews(prepared)).isEmpty();
                assertThat(incompletePublications(older)).isEmpty();
            } finally {
                read.release().countDown();
                executor.shutdownNow();
            }
        }

        @Test
        void shouldExpireAnOldWindowWhenItsWorkerReturnsBeforeTheExpiryPass() {
            var prepared = prepare(IdentityProviderType.GITHUB, false);
            publish(prepared);
            var occasion = event(prepared);
            var owner = PostgreSQLTestContainer.ownerJdbc();
            var token = UUID.randomUUID();
            owner.update(
                    "UPDATE review_occasion SET wake_id=?,wake_at=now(),wake_retry_at=now() WHERE id=?",
                    token,
                    occasion.getId());
            advance(ledger.pendingLapseAfter().plusSeconds(5));
            wakes.retry(clock.instant(), ledger.sweepBatchSize());
            var expired = OccasionHistory.of(occasion.getFact());
            assertThat(expired.getState()).isEqualTo(ItemEventState.EXPIRED);
            assertThat(expired.getReason()).isEqualTo(ReviewRequestReason.PENDING_DEADLINE_EXCEEDED);
            assertThat(itemReviews(prepared)).isEmpty();
        }

        @Test
        void shouldClaimAQueuedWakeOnceAndIgnoreItsLateAcknowledgement() {
            var prepared = prepare(IdentityProviderType.GITHUB, false);
            publish(prepared);
            var occasion = event(prepared);
            var now = clock.instant();
            var owner = PostgreSQLTestContainer.ownerJdbc();
            var original = UUID.randomUUID();
            owner.update(
                    "UPDATE review_occasion SET wake_id=?,wake_at=? WHERE id=?",
                    original,
                    Timestamp.from(now),
                    occasion.getId());
            assertThat(occasions.due(now.plusSeconds(59), Integer.MAX_VALUE))
                    .noneMatch(wake -> occasion.getId().equals(wake.eventId()));
            var first = occasions.due(now.plusSeconds(60), Integer.MAX_VALUE).stream()
                    .filter(wake -> occasion.getId().equals(wake.eventId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(first.wakeId()).isNotEqualTo(original);
            assertThat(occasions.due(now.plusSeconds(70), Integer.MAX_VALUE))
                    .noneMatch(wake -> occasion.getId().equals(wake.eventId()));
            transactions.executeWithoutResult(ignored -> {
                occasionOwners.ofWorkspaceJob(first.workspaceId());
                assertThat(occasions.attemptWake(
                                first.workspaceId(), first.itemId(), first.wakeId(), now.plusSeconds(60)))
                        .isOne();
                assertThat(occasions.attemptWake(
                                first.workspaceId(), first.itemId(), first.wakeId(), now.plusSeconds(61)))
                        .isZero();
            });
            assertThat(occasions.due(now.plusSeconds(659), Integer.MAX_VALUE))
                    .noneMatch(wake -> occasion.getId().equals(wake.eventId()));
            var next = occasions.due(now.plusSeconds(660), Integer.MAX_VALUE).stream()
                    .filter(wake -> occasion.getId().equals(wake.eventId()))
                    .findFirst()
                    .orElseThrow();
            transactions.executeWithoutResult(ignored -> {
                occasionOwners.ofWorkspaceJob(first.workspaceId());
                occasions.complete(first.workspaceId(), occasion.getId(), first.wakeId());
            });
            assertThat(owner.queryForObject(
                            "SELECT wake_id FROM review_occasion WHERE id=?", UUID.class, occasion.getId()))
                    .isEqualTo(next.wakeId());
        }

        @Test
        @ExtendWith(OutputCaptureExtension.class)
        void shouldReofferAFailedWindowWithoutWritingAPublication(
                CapturedOutput output, @Autowired ReviewEventHistory history) {
            var prepared = prepare(IdentityProviderType.GITHUB, false);
            publish(prepared);
            var occasion = event(prepared);
            assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.QUIET_WINDOW);
            assertThat(incompletePublications(occasion)).isEmpty();
            String retained = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT evidence::text FROM item_event WHERE id=?", String.class, occasion.getId()));
            // A record that a newer server wrote fails this offer, and a later offer can pass.
            jdbc.update(
                    "UPDATE item_event SET evidence = jsonb_set(evidence, '{schema}', to_jsonb(CAST(? AS integer))) WHERE id=?",
                    ScmOccasionEvidence.SCHEMA + 1,
                    occasion.getId());
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE review_occasion SET decided_at=? WHERE id=?",
                            Timestamp.from(clock.instant().minus(ledger.pullRequestQuietWindow())),
                            occasion.getId());

            closeWindows(prepared);
            for (int offer = 0; offer < 2; offer++) {
                if (offer > 0) {
                    advance(Duration.ofSeconds(1));
                    wakes.retry(clock.instant(), ledger.sweepBatchSize());
                }
                var waiting = events.findById(occasion.getId())
                        .map(OccasionHistory::of)
                        .orElseThrow();
                assertThat(waiting.getState()).isEqualTo(ItemEventState.WAITING);
                assertThat(waiting.getReason()).isEqualTo(ReviewRequestReason.QUIET_WINDOW);
                assertThat(waiting.getRetryAt()).isAfter(clock.instant());
                assertThat(incompletePublications(occasion)).isEmpty();
                var retry = clock.instant().plus(Duration.ofMinutes(5));
                var ws = prepared.item().workspaceId();
                assertThat(PostgreSQLTestContainer.ownerJdbc()
                                .queryForObject(
                                        "SELECT source_unavailable FROM review_occasion WHERE workspace_id=? AND id=?",
                                        Boolean.class,
                                        ws,
                                        occasion.getId()))
                        .isTrue();
                var shown = Objects.requireNonNull(
                        history.references(ws, List.of(occasion.getId())).get(occasion.getId()));
                assertThat(shown.state()).isEqualTo(ItemEventState.WAITING);
                assertThat(shown.reason()).isEqualTo(ReviewRequestReason.SOURCE_UNAVAILABLE);
                assertThat(shown.retryAt()).isEqualTo(retry);
                advance(Duration.ofSeconds(299));
                wakes.retry(clock.instant(), ledger.sweepBatchSize());
                assertThat(history.references(ws, List.of(occasion.getId())).get(occasion.getId()))
                        .isEqualTo(shown);
            }
            assertThat(itemReviews(prepared)).isEmpty();
            assertThat(output.getAll()
                            .lines()
                            .filter(line -> line.contains("The review occasion will be tried again"))
                            .count())
                    .isEqualTo(2);

            jdbc.update("UPDATE item_event SET evidence=CAST(? AS jsonb) WHERE id=?", retained, occasion.getId());
            advance(Duration.ofSeconds(1));
            wakes.retry(clock.instant(), ledger.sweepBatchSize());
            var recovered =
                    Objects.requireNonNull(history.references(prepared.item().workspaceId(), List.of(occasion.getId()))
                            .get(occasion.getId()));
            assertThat(recovered.state()).isEqualTo(ItemEventState.STARTED);
            assertThat(recovered.reason()).isNull();
            assertThat(recovered.retryAt()).isNull();
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT source_unavailable FROM review_occasion WHERE workspace_id=? AND id=?",
                                    Boolean.class,
                                    prepared.item().workspaceId(),
                                    occasion.getId()))
                    .isFalse();

            assertThat(events.findById(occasion.getId())
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(ItemEventState.STARTED);
            assertThat(itemReviews(prepared)).hasSize(1);
            assertThat(incompletePublications(occasion)).isEmpty();
        }

        @Test
        void shouldReconcileTheOlderReviewedOccasionWhenItsParentRepositoryLeavesTheIndex() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            var item = prepared.item();
            publish(prepared);
            var older = event(prepared);
            var recorded = service.request(eventRequest(prepared, older, Set.of()));
            var newer = Objects.requireNonNull(transactions.execute(ignored -> itemEvents.record(new ItemEventInput(
                    item.workspaceId(),
                    item.itemId(),
                    ScmItemEvents.PULL_REQUEST_SYNCHRONIZED,
                    prepared.version().value(),
                    null,
                    older.getOccurredAt().plusSeconds(1),
                    FoundBy.WEBHOOK,
                    null,
                    null,
                    source.retain(item, prepared.version(), FoundBy.WEBHOOK)))));
            assertThat(events.findById(newer)
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getReason())
                    .isEqualTo(ReviewRequestReason.QUIET_WINDOW);
            // Restore the unsettled occasion and close its window with a distinct event for the same version.
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE review_occasion SET state='WAITING', reason='QUIET_WINDOW', decided_at=?"
                                    + " WHERE workspace_id=? AND id IN (?,?)",
                            Timestamp.from(clock.instant().minus(ledger.pullRequestQuietWindow())),
                            item.workspaceId(),
                            older.getId(),
                            newer);
            assertThat(writer.remove(item.workspaceId(), Objects.requireNonNull(item.parentId()), clock.instant()))
                    .isTrue();
            assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                            .orElseThrow()
                            .getRemovedAt())
                    .isNull();

            offerAgain(prepared, older);

            var reconciled =
                    events.findById(older.getId()).map(OccasionHistory::of).orElseThrow();
            var withheld = events.findById(newer).map(OccasionHistory::of).orElseThrow();
            assertThat(reconciled.getState()).isEqualTo(ItemEventState.STARTED);
            assertThat(reconciled.getReason()).isNull();
            assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.ITEM_NOT_VISIBLE);
            assertThat(itemReviews(prepared)).extracting(Review::getId).containsExactly(recorded);
            assertThat(incompletePublications(older)).isEmpty();
        }

        @Test
        void shouldStartOneReviewAtTheNewestOccasionWhenTheWindowCloses() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            publish(prepared);
            var opened = event(prepared);
            var closesAt = clock.instant().plus(Duration.ofMinutes(30));
            assertWaitingUntil(opened, closesAt);

            deliver(
                    prepared,
                    "synchronize",
                    pullRequestPayload(prepared, "c".repeat(40), Instant.now()),
                    "b".repeat(40));
            var pushed = occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED);
            assertThat(pushed.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(pushed.getReason()).isEqualTo(ReviewRequestReason.QUIET_WINDOW);
            assertThat(itemReviews(prepared)).isEmpty();

            // A window that has not closed is not offered.
            closeDueWindows();
            assertThat(itemReviews(prepared)).isEmpty();

            advance(Duration.ofMinutes(30));
            closeDueWindows();
            // The push also recorded the edit of its head: one review runs at the newest occasion, at the pushed head.
            assertThat(itemReviews(prepared))
                    .singleElement()
                    .satisfies(review -> assertThat(review.getItemVersion()).isEqualTo(pushed.getItemVersion()));
            assertThat(itemEvents(prepared))
                    .extracting(OccasionHistory::getState)
                    .containsOnly(ItemEventState.STARTED, ItemEventState.WITHHELD)
                    .containsOnlyOnce(ItemEventState.STARTED);
            var coalesced =
                    events.findById(opened.getId()).map(OccasionHistory::of).orElseThrow();
            assertThat(coalesced.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(coalesced.getReason()).isEqualTo(ReviewRequestReason.COALESCED);
        }

        @Test
        void shouldRetryWhenExpiryWinsTheLockOnAnOlderOccasion() throws Exception {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            publish(prepared);
            var older = event(prepared);
            deliver(
                    prepared,
                    "synchronize",
                    pullRequestPayload(prepared, "c".repeat(40), Instant.now()),
                    "b".repeat(40));
            var newest = occasion(prepared, ScmItemEvents.PULL_REQUEST_SYNCHRONIZED);
            var request = eventRequest(prepared, newest, Set.of(older.getId()));

            var expiry = HeldTransaction.holdIn(transactions, jdbc, () -> {
                occasionOwners.ofWorkspaceJob(prepared.item().workspaceId());
                jdbc.update(
                        "UPDATE review_occasion SET state = 'EXPIRED', reason = 'PENDING_DEADLINE_EXCEEDED', "
                                + "decided_at = now(), retry_at = NULL WHERE id = ?",
                        older.getId());
            });
            var refusal = CompletableFuture.supplyAsync(() -> catchThrowable(() -> service.request(request)));
            expiry.commitAfter(refusal, () -> assertThat(refusal).isNotDone());

            assertThat(refusal.get(20, TimeUnit.SECONDS))
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            rejected -> assertThat(rejected.reason())
                                    .isEqualTo(ReviewRequestRejected.Reason.PRACTICES_CHANGED));
            assertThat(itemReviews(prepared)).isEmpty();
            assertThat(events.findById(newest.getId())
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(ItemEventState.WAITING);
        }

        @Test
        void shouldKeepTheClosingTimeOfTheWindowWhenAHeldMergeIsOfferedAgain() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_MERGED));
            var item = prepared.item();
            publish(prepared);
            var opened = event(prepared);
            var start = clock.instant();
            var closesAt = start.plus(Duration.ofMinutes(30));
            assertWaitingUntil(opened, closesAt);
            transactions.executeWithoutResult(ignored -> decisions.postponeWindow(
                    item.workspaceId(),
                    item.itemId(),
                    ScmItemEvents.PULL_REQUEST,
                    opened.getId(),
                    closesAt.minusSeconds(1)));
            assertWaitingUntil(event(prepared), closesAt);

            var merged = recordMerge(prepared);
            OccasionHistory.decide(merged, "WAITING", "REVIEW_IN_PROGRESS", start.plus(Duration.ofMinutes(20)));
            advance(Duration.ofMinutes(20));
            closeDueWindows();
            assertThat(events.findById(merged)
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isNotEqualTo(ItemEventState.WAITING);
            assertWaitingUntil(event(prepared), closesAt);

            // The merge comes due first in the same pass. The window still closes in that pass.
            OccasionHistory.decide(merged, "WAITING", "REVIEW_IN_PROGRESS", start.plus(Duration.ofMinutes(29)));
            advance(Duration.ofMinutes(10));
            closeDueWindows();
            assertThat(event(prepared).getReason()).isNotEqualTo(ReviewRequestReason.QUIET_WINDOW);
        }

        @Test
        void shouldReadTheSourceOnlyOnceForAWindowWhoseReadFails() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB,
                    false,
                    Map.of(),
                    false,
                    List.of(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED));
            publish(prepared);
            push(prepared, "c", "b");
            // A record that a newer server wrote fails each offer, and a later offer can pass.
            jdbc.update(
                    "UPDATE item_event SET evidence = jsonb_set(evidence, '{schema}', to_jsonb(CAST(? AS integer))) WHERE item_id=?",
                    ScmOccasionEvidence.SCHEMA + 1,
                    prepared.item().itemId());

            // The other occasions of the window would come due 30 minutes after the first offer.
            advance(Duration.ofMinutes(30));
            for (int offer = 0; offer < 8; offer++) {
                closeDueWindows();
                wakes.retry(clock.instant(), ledger.sweepBatchSize());
                advance(Duration.ofSeconds(301));
            }

            assertThat(itemEvents(prepared))
                    .hasSizeGreaterThan(1)
                    .extracting(OccasionHistory::getState)
                    .containsOnly(ItemEventState.WAITING);
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT count(*) FROM review_occasion WHERE item_id=? AND wake_id IS NOT NULL",
                                    Integer.class,
                                    prepared.item().itemId()))
                    .isOne();
        }

        private UUID recordMerge(Prepared prepared) {
            return Objects.requireNonNull(transactions.execute(ignored -> itemEvents.record(new ItemEventInput(
                    prepared.item().workspaceId(),
                    prepared.item().itemId(),
                    ScmItemEvents.PULL_REQUEST_MERGED,
                    prepared.version().value(),
                    Instant.now(),
                    FoundBy.WEBHOOK,
                    null,
                    null))));
        }

        @Test
        void shouldDecideAMergeAtOnceWithoutClosingTheWindow() {
            var prepared = prepare(
                    IdentityProviderType.GITHUB, false, Map.of(), false, List.of(ScmItemEvents.PULL_REQUEST_MERGED));
            publish(prepared);
            assertThat(event(prepared).getState()).isEqualTo(ItemEventState.WAITING);
            var merged = recordMerge(prepared);
            assertThat(events.findById(merged)
                            .map(OccasionHistory::of)
                            .orElseThrow()
                            .getState())
                    .isNotIn(ItemEventState.RECORDED, ItemEventState.WAITING);
            assertThat(event(prepared).getState()).isEqualTo(ItemEventState.WAITING);
        }
    }

    /** What a sync or the backfill finds is judged by when it happened at the provider, not by when it was read. */
    @Nested
    class WorkFoundByASync {
        private static final List<ItemEventName> EVERY_EVENT = List.of(
                ScmItemEvents.PULL_REQUEST_READY,
                ScmItemEvents.PULL_REQUEST_SYNCHRONIZED,
                ScmItemEvents.PULL_REQUEST_EDITED,
                ScmItemEvents.PULL_REQUEST_CLOSED,
                ScmItemEvents.PULL_REQUEST_MERGED);

        @Autowired
        GitLabMergeRequestProcessor mergeRequestProcessor;

        @Autowired
        GitHubIssueProcessor gitHubIssues;

        @Autowired
        GitLabIssueProcessor gitLabIssues;

        @Autowired
        ProviderEventConsumerProperties inbox;

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldReviewNothingWhenAFirstSyncFindsAnOldOpenPullRequest(IdentityProviderType type) {
            var known = prepare(type, false);
            var old = Found.open(ago(Duration.ofDays(90)));

            sync(type, known, old);
            sync(type, known, old);

            assertExpired(known, old, ScmItemEvents.PULL_REQUEST_OPENED);
            assertThat(reviewsOf(known)).isZero();
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldTakeTheLimitOfLateWebhooksWhenASyncFindsAPullRequest(IdentityProviderType type) {
            var known = prepare(type, false);
            var limit = inbox.retry().transientWindow();
            var outside = Found.open(ago(limit.plusMinutes(5)));
            var inside = Found.open(ago(limit.minusMinutes(5)));

            sync(type, known, outside);
            assertExpired(known, outside, ScmItemEvents.PULL_REQUEST_OPENED);
            assertThat(reviewsOf(known)).isZero();

            sync(type, known, inside);
            sync(type, known, inside);
            assertStarted(known, inside, ScmItemEvents.PULL_REQUEST_OPENED);
            assertThat(reviewsOf(known)).isOne();
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldTreatWorkAsOldWhenTheProviderGivesNoTimeOfIt(IdentityProviderType type) {
            var known = prepare(type, false);
            var undated = new Found(
                    nativeId(),
                    "open",
                    null,
                    ago(Duration.ofHours(1)),
                    null,
                    null,
                    "d".repeat(40),
                    "Found work",
                    false);

            sync(type, known, undated);

            assertExpired(known, undated, ScmItemEvents.PULL_REQUEST_OPENED);
            assertThat(jdbc.queryForObject(
                            """
                SELECT e.stop_reason FROM item_event e JOIN item i ON i.workspace_id=e.workspace_id AND i.id=e.item_id
                JOIN issue w ON w.id=i.source_id WHERE e.workspace_id=? AND w.native_id=? AND e.name=?
                """,
                            String.class,
                            known.item().workspaceId(),
                            undated.nativeId(),
                            ScmItemEvents.PULL_REQUEST_OPENED.value()))
                    .isEqualTo(Stop.TIME_UNKNOWN.name());
            assertThat(reviewsOf(known)).isZero();
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldReviewOnlyTheRecentEndWhenASyncFirstFindsOldWorkThatEnded(IdentityProviderType type) {
            var known = prepare(type, false, Map.of(), false, EVERY_EVENT);
            var created = ago(Duration.ofDays(90));
            var longAgo = ago(Duration.ofDays(80));
            var today = ago(Duration.ofHours(1));
            var mergedLongAgo = Found.merged(created, longAgo);
            var closedLongAgo = Found.closed(created, longAgo);

            sync(type, known, mergedLongAgo);
            sync(type, known, closedLongAgo);
            assertExpired(known, mergedLongAgo, ScmItemEvents.PULL_REQUEST_OPENED);
            assertExpired(known, mergedLongAgo, ScmItemEvents.PULL_REQUEST_MERGED);
            assertExpired(known, closedLongAgo, ScmItemEvents.PULL_REQUEST_OPENED);
            assertExpired(known, closedLongAgo, ScmItemEvents.PULL_REQUEST_CLOSED);
            assertThat(reviewsOf(known)).isZero();

            var mergedToday = Found.merged(created, today);
            var closedToday = Found.closed(created, today);
            sync(type, known, mergedToday);
            sync(type, known, closedToday);
            assertExpired(known, mergedToday, ScmItemEvents.PULL_REQUEST_OPENED);
            assertStarted(known, mergedToday, ScmItemEvents.PULL_REQUEST_MERGED);
            assertExpired(known, closedToday, ScmItemEvents.PULL_REQUEST_OPENED);
            assertStarted(known, closedToday, ScmItemEvents.PULL_REQUEST_CLOSED);
            assertThat(reviewsOf(known)).isEqualTo(2);
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldReviewOnlyThePushOfTodayWhenASyncFindsItAfterAnOldPush(IdentityProviderType type) {
            var name = ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;
            var known = prepare(type, false, Map.of(), false, List.of(name));
            var old = Found.open(ago(Duration.ofDays(90)));
            sync(type, known, old);

            sync(type, known, old.pushed("e".repeat(40), ago(Duration.ofDays(2))));
            assertExpired(known, old, name);
            assertThat(reviewsOf(known)).isZero();

            sync(type, known, old.pushed("f".repeat(40), ago(Duration.ofHours(1))));
            assertThat(occasions(known, old, name)).hasSize(2);
            assertThat(reviewsOf(known)).isOne();
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldExpireOldIssuesAndKeepNewActivityWhenASyncFindsThem(IdentityProviderType type) {
            var known = prepare(type, false);
            var old = Found.open(ago(Duration.ofDays(90)));
            var closed = Found.closed(ago(Duration.ofDays(90)), ago(Duration.ofDays(80)));
            var recent = Found.open(ago(Duration.ofHours(1)));

            syncIssue(type, known, old, "Old issue");
            syncIssue(type, known, closed, "Closed issue");
            syncIssue(type, known, recent, "New issue");
            assertExpired(known, old, ScmItemEvents.ISSUE_OPENED);
            assertExpired(known, closed, ScmItemEvents.ISSUE_OPENED);
            assertExpired(known, closed, ScmItemEvents.ISSUE_CLOSED);
            assertThat(states(known, recent, ScmItemEvents.ISSUE_OPENED))
                    .singleElement()
                    .isNotEqualTo("EXPIRED");

            syncIssue(type, known, old.pushed("", ago(Duration.ofHours(1))), "Old issue, edited today");
            assertThat(states(known, old, ScmItemEvents.ISSUE_UPDATED))
                    .singleElement()
                    .isNotEqualTo("EXPIRED");
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldStartNothingWhenAFirstSyncFindsAnOldIssueWithACommentOfToday(IdentityProviderType type) {
            var known = prepare(type, false);
            var commented = Found.open(ago(Duration.ofDays(90))).pushed("", ago(Duration.ofHours(1)));

            syncIssue(type, known, commented, "Old issue, commented today");

            assertExpired(known, commented, ScmItemEvents.ISSUE_OPENED);
        }

        /** The change's own webhook is lost, or arrives after the sync. */
        @ParameterizedTest
        @CsvSource({
            "GITHUB, synchronized",
            "GITHUB, ready",
            "GITHUB, closed",
            "GITHUB, merged",
            "GITLAB, synchronized",
            "GITLAB, ready",
            "GITLAB, closed",
            "GITLAB, merged",
        })
        void shouldReviewAMissedChangeOnceWhenASyncFindsIt(IdentityProviderType type, String change) {
            var name = new ItemEventName("scm.pull_request." + change);
            var known = prepare(type, false, Map.of(), false, List.of(name));
            var old = Found.open(ago(Duration.ofDays(90))).draft(change.equals("ready"), ago(Duration.ofDays(90)));
            sync(type, known, old);
            assertThat(occasions(known, old, name)).isEmpty();

            var today = ago(Duration.ofHours(1));
            var changed = switch (change) {
                case "synchronized" -> old.pushed("e".repeat(40), today);
                case "ready" -> old.draft(false, today);
                case "closed" -> old.closed(today);
                default -> old.merged(today);
            };
            sync(type, known, changed);
            assertRecordedAndReviewedOnce(known, changed, name);

            sync(type, known, changed);
            assertRecordedAndReviewedOnce(known, changed, name);

            if (type == IdentityProviderType.GITLAB) {
                gitLabWebhook(known, change, changed, old.head());
            } else {
                String action = switch (change) {
                    case "synchronized" -> "synchronize";
                    case "ready" -> "ready_for_review";
                    default -> "closed";
                };
                webhook(known, action, changed, old.head());
            }
            assertRecordedAndReviewedOnce(known, changed, name);
        }

        /** GitLab locks a merge request while it merges it, and gives no close date. */
        @Test
        void shouldRecordOnlyTheMergeWhenASyncSawTheMergeRequestLockedBefore() {
            var known = prepare(IdentityProviderType.GITLAB, false, Map.of(), false, EVERY_EVENT);
            var open = Found.open(ago(Duration.ofDays(90)));
            sync(IdentityProviderType.GITLAB, known, open);

            sync(IdentityProviderType.GITLAB, known, open.locked(ago(Duration.ofHours(2))));
            sync(IdentityProviderType.GITLAB, known, open.merged(ago(Duration.ofHours(1))));

            assertThat(occasions(known, open, ScmItemEvents.PULL_REQUEST_CLOSED))
                    .isEmpty();
            assertRecordedAndReviewedOnce(known, open, ScmItemEvents.PULL_REQUEST_MERGED);
        }

        @Test
        void shouldRecordOnlyTheRealCloseWhenTheMergeOfALockedMergeRequestFailed() {
            var known = prepare(IdentityProviderType.GITLAB, false, Map.of(), false, EVERY_EVENT);
            long repository = Objects.requireNonNull(
                    transactions.execute(ignored -> repositoryOf(known).getId()));
            var open = Found.open(ago(Duration.ofDays(90)));
            sync(IdentityProviderType.GITLAB, known, open);

            sync(IdentityProviderType.GITLAB, known, open.locked(ago(Duration.ofHours(3))));
            sync(IdentityProviderType.GITLAB, known, open.reopened(ago(Duration.ofHours(2))));
            assertThat(occasions(known, open, ScmItemEvents.PULL_REQUEST_CLOSED))
                    .isEmpty();
            sync(IdentityProviderType.GITLAB, known, open.closed(ago(Duration.ofHours(1))));

            assertThat(applicationEvents.inRepository(ScmDomainEvent.PullRequestReopened.class, repository))
                    .isEmpty();
            assertRecordedAndReviewedOnce(known, open, ScmItemEvents.PULL_REQUEST_CLOSED);
        }

        @Test
        void shouldAddNoPushWhenTheWebhooksOfTwoPushesArriveAfterASyncSawOnlyTheirResult() {
            var name = ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;
            var known = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(name));
            var start = Found.open(ago(Duration.ofDays(90)));
            var first = start.pushed("e".repeat(40), ago(Duration.ofHours(3)));
            var second = first.pushed("f".repeat(40), ago(Duration.ofHours(2)));
            sync(IdentityProviderType.GITHUB, known, start);
            sync(IdentityProviderType.GITHUB, known, second);
            // Another title is another version, so only the identity of the push can absorb its webhook.
            var edited = second.titled("Later words", ago(Duration.ofHours(1)));
            webhook(known, "edited", edited, null);
            // The new title can replace the review that waits. The late webhooks add none to these.
            long reviewsBefore = reviewsOf(known);

            webhook(known, "synchronize", first, start.head());
            webhook(known, "synchronize", second, first.head());
            assertThat(occasions(known, start, name)).hasSize(1);
            assertThat(reviewsOf(known)).isEqualTo(reviewsBefore);

            webhook(known, "synchronize", edited.pushed("1".repeat(40), ago(Duration.ofMinutes(5))), second.head());
            assertThat(occasions(known, start, name)).hasSize(2);
        }

        @Test
        void shouldAddNoReadyWhenItsWebhookArrivesAfterALaterChangeMovedTheUpdateTime() {
            var name = ScmItemEvents.PULL_REQUEST_READY;
            var known = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(name));
            var start = Found.open(ago(Duration.ofDays(90))).draft(true, ago(Duration.ofDays(90)));
            var ready = start.draft(false, ago(Duration.ofHours(3)));
            sync(IdentityProviderType.GITHUB, known, start);
            sync(IdentityProviderType.GITHUB, known, ready.draft(false, ago(Duration.ofHours(2))));
            var edited = ready.titled("Later words", ago(Duration.ofHours(1)));
            webhook(known, "edited", edited, null);
            long reviewsBefore = reviewsOf(known);

            webhook(known, "ready_for_review", ready, null);
            assertThat(occasions(known, start, name)).hasSize(1);
            assertThat(reviewsOf(known)).isEqualTo(reviewsBefore);

            webhook(known, "converted_to_draft", edited.draft(true, ago(Duration.ofMinutes(20))), null);
            webhook(
                    known,
                    "ready_for_review",
                    edited.draft(false, ago(Duration.ofMinutes(10))).titled("Ready words", ago(Duration.ofMinutes(10))),
                    null);
            assertThat(occasions(known, start, name)).hasSize(2);
        }

        /** The next sync finds no difference, because the later webhook stored the change of the lost one. */
        @Test
        void shouldRecordAMissedChangeWhenTheWebhookOfALaterChangeStoresIt() {
            var known = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, EVERY_EVENT);
            var start = Found.open(ago(Duration.ofDays(90)));
            sync(IdentityProviderType.GITHUB, known, start);
            var merged = start.merged(ago(Duration.ofHours(7)));

            webhook(known, "labeled", merged.titled("Found work", ago(Duration.ofMinutes(1))), null);
            sync(IdentityProviderType.GITHUB, known, merged.titled("Found work", ago(Duration.ofMinutes(1))));

            // The webhook is of now, and the merge is older than the limit.
            assertExpired(known, start, ScmItemEvents.PULL_REQUEST_MERGED);
            assertThat(reviewsOf(known)).isZero();
        }

        @ParameterizedTest
        @EnumSource(
                value = IdentityProviderType.class,
                names = {"GITHUB", "GITLAB"})
        void shouldPublishADraftChangeAndAReopenOnceAndReviewNothingWhenASyncFindsThem(IdentityProviderType type) {
            var known = prepare(type, false, Map.of(), false, EVERY_EVENT);
            long repository = Objects.requireNonNull(
                    transactions.execute(ignored -> repositoryOf(known).getId()));
            var open = Found.open(ago(Duration.ofDays(90)));
            var closed = Found.closed(ago(Duration.ofDays(90)), ago(Duration.ofDays(80)));
            sync(type, known, open);
            sync(type, known, closed);

            var drafted = open.draft(true, ago(Duration.ofHours(1)));
            var reopened = closed.reopened(ago(Duration.ofHours(1)));
            for (int run = 0; run < 2; run++) {
                sync(type, known, drafted);
                sync(type, known, reopened);
            }

            assertThat(applicationEvents.inRepository(ScmDomainEvent.PullRequestDrafted.class, repository))
                    .hasSize(1);
            assertThat(applicationEvents.inRepository(ScmDomainEvent.PullRequestReopened.class, repository))
                    .hasSize(1);
            assertThat(reviewsOf(known)).isZero();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldRecordAPushOnceWhenItsWebhookAndASyncRunAtOnce(boolean syncFirst) throws Exception {
            var name = ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;
            var known = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, List.of(name));
            var start = Found.open(ago(Duration.ofDays(90)));
            sync(IdentityProviderType.GITHUB, known, start);
            // The sync read a later title. If the webhook is first, the two see different versions of the work.
            var pushed = start.pushed("f".repeat(40), ago(Duration.ofHours(2)));
            Runnable webhook = () -> webhook(known, "synchronize", pushed, "e".repeat(40));
            Runnable sync = () ->
                    sync(IdentityProviderType.GITHUB, known, pushed.titled("Later words", ago(Duration.ofHours(1))));
            var stored = new CountDownLatch(1);
            var release = new CountDownLatch(1);

            try (var executor = Executors.newFixedThreadPool(2)) {
                var first = executor.submit(() -> transactions.executeWithoutResult(ignored -> {
                    (syncFirst ? sync : webhook).run();
                    stored.countDown();
                    awaitLatch(release);
                }));
                try {
                    awaitLatch(stored);
                    var second = executor.submit(() -> contentionRetries.invoke(syncFirst ? webhook : sync));
                    // The second one waits for the row of the pull request until the first one commits.
                    assertThatThrownBy(() -> second.get(300, TimeUnit.MILLISECONDS))
                            .isInstanceOf(TimeoutException.class);
                    release.countDown();
                    first.get(60, TimeUnit.SECONDS);
                    second.get(60, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                }
            }

            // The new title can replace the review that waits, so only the events are counted.
            assertThat(occasions(known, start, name)).hasSize(1);
        }

        private void assertRecordedAndReviewedOnce(Prepared known, Found found, ItemEventName name) {
            assertThat(occasions(known, found, name)).hasSize(1);
            assertThat(reviewsOf(known)).isOne();
            if (name.equals(ScmItemEvents.PULL_REQUEST_CLOSED) || name.equals(ScmItemEvents.PULL_REQUEST_MERGED)) {
                assertThat(jdbc.queryForList(
                                "SELECT a.event_type FROM activity_event a JOIN issue w ON w.id = a.target_id"
                                        + " WHERE a.workspace_id = ? AND a.target_type = 'pull_request' AND w.native_id = ?"
                                        + " AND a.event_type <> 'PULL_REQUEST_OPENED'",
                                String.class,
                                known.item().workspaceId(),
                                found.nativeId()))
                        .hasSize(1);
            }
        }

        /** GitLab names a ready and a push as an update, and sends no time of a close or a merge. */
        private void gitLabWebhook(Prepared known, String change, Found found, String oldHead) {
            String action = switch (change) {
                case "closed" -> "close";
                case "merged" -> "merge";
                default -> "update";
            };
            transactions.executeWithoutResult(ignored -> {
                var author = authorOf(known);
                var repository = repositoryOf(known);
                var context = ProcessingContext.forWebhook(
                        known.item().workspaceId(), repository, action, IdentityProviderType.GITLAB);
                var event = new JsonMapper()
                        .readValue(
                                """
                                {"object_kind": "merge_request", "event_type": "merge_request",
                                 "user": {"id": %d, "name": "%s", "username": "%s"},
                                 "object_attributes": {"id": %d, "iid": %d, "title": "%s", "description": "Words",
                                  "state": "%s", "action": "%s", "source_branch": "found", "target_branch": "main",
                                  "draft": %b, "author_id": %d, "created_at": %s, "updated_at": %s,
                                  "url": "https://gitlab.example.test/found", "last_commit": {"id": "%s"}%s}}
                                """.formatted(
                                        author.getNativeId(),
                                        author.getLogin(),
                                        author.getLogin(),
                                        found.nativeId(),
                                        found.number(),
                                        found.title(),
                                        found.gitLabState(),
                                        action,
                                        found.draft(),
                                        author.getNativeId(),
                                        json(found.createdAt()),
                                        json(found.updatedAt()),
                                        found.head(),
                                        change.equals("synchronized") ? ", \"oldrev\": \"" + oldHead + "\"" : ""),
                                GitLabMergeRequestEventDTO.class);
                switch (action) {
                    case "close" -> mergeRequestProcessor.processClosed(event, context);
                    case "merge" -> {
                        mergeRequestProcessor.processMerged(event, context);
                        mergeRequestProcessor.offerMerge(repository, found.number(), context);
                    }
                    default -> mergeRequestProcessor.process(event, context);
                }
            });
        }

        private void webhook(Prepared known, String action, Found found, @Nullable String before) {
            transactions.executeWithoutResult(ignored -> {
                var context = gitHubContext(
                        known.item().workspaceId(), repositoryOf(known).getId(), action);
                var payload = gitHubPage(authorOf(known), found);
                switch (action) {
                    case "synchronize" -> pullRequestProcessor.processSynchronize(payload, before, context);
                    case "ready_for_review" -> pullRequestProcessor.processReadyForReview(payload, context);
                    case "converted_to_draft" -> pullRequestProcessor.processConvertedToDraft(payload, context);
                    case "closed" -> pullRequestProcessor.processClosed(payload, context);
                    default -> pullRequestProcessor.process(payload, context);
                }
            });
        }

        /** Every other time of the pull request says the opposite, so only the act's own time gives the answer. */
        @ParameterizedTest
        @CsvSource({
            "scm.pull_request.opened, false",
            "scm.pull_request.opened, true",
            "scm.pull_request.ready, false",
            "scm.pull_request.ready, true",
            "scm.pull_request.synchronized, false",
            "scm.pull_request.synchronized, true",
            "scm.pull_request.edited, false",
            "scm.pull_request.edited, true",
            "scm.pull_request.closed, false",
            "scm.pull_request.closed, true",
            "scm.pull_request.merged, false",
            "scm.pull_request.merged, true",
        })
        void shouldMeasureEachEventByTheTimeOfItsOwnActWhenASyncReportsIt(String event, boolean old) {
            var prepared = prepare(IdentityProviderType.GITHUB, false, Map.of(), false, EVERY_EVENT);
            var name = new ItemEventName(event);
            var acted = ago(Duration.ofHours(old ? 7 : 1));
            var other = ago(Duration.ofHours(old ? 1 : 7));
            var context = syncContext(prepared);
            transactions.executeWithoutResult(ignored -> {
                var pull = pulls.findById(Objects.requireNonNull(prepared.item().sourceId()))
                        .orElseThrow();
                boolean ended = name.equals(ScmItemEvents.PULL_REQUEST_CLOSED)
                        || name.equals(ScmItemEvents.PULL_REQUEST_MERGED);
                pull.setCreatedAt(name.equals(ScmItemEvents.PULL_REQUEST_OPENED) ? acted : other);
                pull.setClosedAt(name.equals(ScmItemEvents.PULL_REQUEST_CLOSED) ? acted : other);
                pull.setMergedAt(name.equals(ScmItemEvents.PULL_REQUEST_MERGED) ? acted : other);
                pull.setUpdatedAt(ended || name.equals(ScmItemEvents.PULL_REQUEST_OPENED) ? other : acted);
                var data = ScmEventPayload.PullRequestData.from(pull);
                publisher.publishEvent(
                        switch (event) {
                            case "scm.pull_request.opened" -> new ScmDomainEvent.PullRequestCreated(data, context);
                            case "scm.pull_request.ready" -> new ScmDomainEvent.PullRequestReady(data, context);
                            case "scm.pull_request.synchronized" ->
                                new ScmDomainEvent.PullRequestSynchronized(data, context);
                            case "scm.pull_request.edited" ->
                                new ScmDomainEvent.PullRequestUpdated(data, Set.of("title"), context);
                            case "scm.pull_request.closed" ->
                                new ScmDomainEvent.PullRequestClosed(data, false, context);
                            default -> new ScmDomainEvent.PullRequestMerged(data, context);
                        });
            });

            assertExpiredOnlyWhen(old, occasion(prepared, name));
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldMeasureTheChecksByTheEndOfTheirLastRunWhenASyncReadsThem(boolean old) {
            var prepared = prepare(IdentityProviderType.GITHUB, false);
            var readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var context = Objects.requireNonNull(transactions.execute(ignored -> ProcessingContext.forSync(
                    prepared.item().workspaceId(), repositoryOf(prepared), IdentityProviderType.GITHUB)));
            long repositoryId = Objects.requireNonNull(context.repository()).getId();
            String head = storedHead(prepared);

            checkRuns.observe(
                    repositoryId,
                    settled(
                            head,
                            List.of(
                                    checkRun("lint", "success", ago(Duration.ofHours(9))),
                                    checkRun("build", "success", ago(Duration.ofHours(old ? 7 : 1)))),
                            readAt),
                    context,
                    EventSteps.untracked());

            assertExpiredOnlyWhen(old, occasion(prepared, ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED));
        }

        @ParameterizedTest
        @CsvSource({"1, false", "7, true", ", true"})
        void shouldMeasureASubmittedReviewByItsSubmissionWhenASyncReportsIt(@Nullable Integer hoursAgo, boolean old) {
            var prepared = prepare(IdentityProviderType.GITHUB, true);
            var context = syncContext(prepared);
            transactions.executeWithoutResult(ignored -> {
                var review = providerReviews
                        .findById(Objects.requireNonNull(prepared.item().sourceId()))
                        .orElseThrow();
                review.setSubmittedAt(hoursAgo == null ? null : ago(Duration.ofHours(hoursAgo)));
                publisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(
                        ScmEventPayload.ReviewData.from(review).orElseThrow(), context));
            });

            assertExpiredOnlyWhen(old, onlyEvent(prepared));
            assertThat(reviewsOf(prepared)).isEqualTo(old ? 0 : 1);
        }

        private EventContext syncContext(Prepared prepared) {
            return EventContext.forSync(
                    prepared.item().workspaceId(), null, IdentityProviderType.GITHUB, Instant.now());
        }

        private void assertExpiredOnlyWhen(boolean old, OccasionHistory occasion) {
            if (old) {
                assertThat(occasion.getState()).isEqualTo(ItemEventState.EXPIRED);
                assertThat(occasion.getReason()).isEqualTo(ReviewRequestReason.PENDING_DEADLINE_EXCEEDED);
            } else {
                assertThat(occasion.getState()).isNotEqualTo(ItemEventState.EXPIRED);
            }
        }

        private void assertExpired(Prepared known, Found found, ItemEventName name) {
            assertThat(occasions(known, found, name))
                    .singleElement()
                    .satisfies(occasion -> assertThat(occasion)
                            .containsEntry("state", "EXPIRED")
                            .containsEntry("reason", "PENDING_DEADLINE_EXCEEDED"));
        }

        private void assertStarted(Prepared known, Found found, ItemEventName name) {
            assertThat(states(known, found, name)).containsExactly("STARTED");
        }

        private List<String> states(Prepared known, Found found, ItemEventName name) {
            return occasions(known, found, name).stream()
                    .map(occasion -> String.valueOf(occasion.get("state")))
                    .toList();
        }

        private List<Map<String, @Nullable Object>> occasions(Prepared known, Found found, ItemEventName name) {
            return PostgreSQLTestContainer.ownerJdbc()
                    .queryForList(
                            "SELECT e.state, e.reason FROM review_occasion e"
                                    + " JOIN item i ON i.workspace_id = e.workspace_id AND i.id = e.item_id"
                                    + " JOIN issue w ON w.id = i.source_id"
                                    + " WHERE e.workspace_id = ? AND w.native_id = ? AND e.name = ?",
                            known.item().workspaceId(),
                            found.nativeId(),
                            name.value());
        }

        private long reviewsOf(Prepared known) {
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT count(*) FROM review WHERE workspace_id = ?",
                    Long.class,
                    known.item().workspaceId()));
        }

        private Repository repositoryOf(Prepared known) {
            var pull = pulls.findById(Objects.requireNonNull(known.item().sourceId()))
                    .orElseThrow();
            return repositories
                    .findById(Objects.requireNonNull(pull.getRepository()).getId())
                    .orElseThrow();
        }

        private User authorOf(Prepared known) {
            var pull = pulls.findById(Objects.requireNonNull(known.item().sourceId()))
                    .orElseThrow();
            return users.findById(Objects.requireNonNull(pull.getAuthor()).getId())
                    .orElseThrow();
        }

        /** Reads one page with this pull request, as the first sync and the backfill both do. */
        private void sync(IdentityProviderType type, Prepared known, Found found) {
            transactions.executeWithoutResult(ignored -> {
                var workspaceId = known.item().workspaceId();
                var repository = repositoryOf(known);
                if (type == IdentityProviderType.GITHUB)
                    pullRequestProcessor.process(
                            gitHubPage(authorOf(known), found), gitHubContext(workspaceId, repository.getId(), null));
                else
                    mergeRequestProcessor.processFromSync(
                            gitLabPage(authorOf(known), found),
                            ProcessingContext.forSync(workspaceId, repository, type));
            });
        }

        private void syncIssue(IdentityProviderType type, Prepared known, Found found, String title) {
            transactions.executeWithoutResult(ignored -> {
                var author = authorOf(known);
                var workspaceId = known.item().workspaceId();
                var repository = repositoryOf(known);
                if (type == IdentityProviderType.GITHUB) {
                    gitHubIssues.process(
                            new JsonMapper()
                                    .readValue(
                                            """
                                            {"id": %d, "node_id": "I_%d", "number": %d, "title": "%s", "body": "Words",
                                             "state": "%s", "html_url": "https://github.com/found/issues/%d",
                                             "created_at": %s, "updated_at": %s, "closed_at": %s, "locked": false,
                                             "user": {"id": %d, "login": "%s", "type": "User"}}
                                            """.formatted(
                                                            found.nativeId(),
                                                            found.nativeId(),
                                                            found.number(),
                                                            title,
                                                            found.state(),
                                                            found.number(),
                                                            json(found.createdAt()),
                                                            json(found.updatedAt()),
                                                            json(found.closedAt()),
                                                            author.getNativeId(),
                                                            author.getLogin()),
                                            GitHubIssueDTO.class),
                            gitHubContext(workspaceId, repository.getId(), null));
                } else {
                    gitLabIssues.processFromSync(
                            new GitLabIssueProcessor.SyncIssueData(
                                    "gid://gitlab/Issue/" + found.nativeId(),
                                    Integer.toString(found.number()),
                                    title,
                                    "Words",
                                    found.gitLabState(),
                                    false,
                                    "https://gitlab.example.test/found/-/issues/" + found.number(),
                                    text(found.createdAt()),
                                    text(found.updatedAt()),
                                    text(found.closedAt()),
                                    "gid://gitlab/User/" + author.getNativeId(),
                                    author.getLogin(),
                                    author.getLogin(),
                                    null,
                                    null,
                                    false,
                                    0,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null),
                            ProcessingContext.forSync(workspaceId, repository, type));
                }
            });
        }

        private GitHubPullRequestDTO gitHubPage(User author, Found found) {
            return new JsonMapper()
                    .readValue(
                            """
                            {"id": %d, "node_id": "PR_%d", "number": %d, "title": "%s", "body": "Words",
                             "state": "%s", "html_url": "https://github.com/found/pull/%d",
                             "created_at": %s, "updated_at": %s, "closed_at": %s, "merged_at": %s,
                             "draft": %b, "merged": %b, "locked": false, "commits": 1, "additions": 0,
                             "deletions": 0, "changed_files": 0, "comments": 0, "review_comments": 0,
                             "maintainerCanModify": false,
                             "user": {"id": %d, "login": "%s", "type": "User"},
                             "head": {"ref": "found", "sha": "%s"}, "base": {"ref": "main", "sha": "%s"}}
                            """.formatted(
                                            found.nativeId(),
                                            found.nativeId(),
                                            found.number(),
                                            found.title(),
                                            found.state(),
                                            found.number(),
                                            json(found.createdAt()),
                                            json(found.updatedAt()),
                                            json(found.closedAt()),
                                            json(found.mergedAt()),
                                            found.draft(),
                                            found.mergedAt() != null,
                                            author.getNativeId(),
                                            author.getLogin(),
                                            found.head(),
                                            "a".repeat(40)),
                            GitHubPullRequestDTO.class);
        }

        private GitLabMergeRequestProcessor.SyncMergeRequestData gitLabPage(User author, Found found) {
            boolean merged = found.mergedAt() != null;
            String user = "gid://gitlab/User/" + author.getNativeId();
            return new GitLabMergeRequestProcessor.SyncMergeRequestData(
                    "gid://gitlab/MergeRequest/" + found.nativeId(),
                    Integer.toString(found.number()),
                    found.title(),
                    "Words",
                    found.gitLabState(),
                    found.draft(),
                    true,
                    "MERGEABLE",
                    false,
                    "https://gitlab.example.test/found/-/merge_requests/" + found.number(),
                    text(found.createdAt()),
                    text(found.updatedAt()),
                    text(found.closedAt()),
                    text(found.mergedAt()),
                    1,
                    0,
                    0,
                    0,
                    "found",
                    "main",
                    found.head(),
                    "a".repeat(40),
                    merged ? "9".repeat(40) : null,
                    false,
                    0,
                    user,
                    author.getLogin(),
                    author.getLogin(),
                    null,
                    null,
                    null,
                    false,
                    merged ? user : null,
                    merged ? author.getLogin() : null,
                    merged ? author.getLogin() : null,
                    null,
                    null,
                    null,
                    merged ? false : null,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    GitLabHeadPipeline.NO_PIPELINE,
                    List.of(),
                    null);
        }

        private static Instant ago(Duration age) {
            return Instant.now().minus(age).truncatedTo(ChronoUnit.SECONDS);
        }

        private static String json(@Nullable Instant at) {
            return at == null ? "null" : '"' + at.toString() + '"';
        }

        private static @Nullable String text(@Nullable Instant at) {
            return at == null ? null : at.toString();
        }
    }

    /** Work that a page of the provider lists, in the words of GitHub. */
    private record Found(
            long nativeId,
            String state,
            @Nullable Instant createdAt,
            Instant updatedAt,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            String head,
            String title,
            boolean draft) {
        static Found open(Instant createdAt) {
            return new Found(
                    ScmEventReviewIntegrationTest.nativeId(),
                    "open",
                    createdAt,
                    createdAt,
                    null,
                    null,
                    "d".repeat(40),
                    "Found work",
                    false);
        }

        static Found closed(Instant createdAt, Instant at) {
            return open(createdAt).closed(at);
        }

        static Found merged(Instant createdAt, Instant at) {
            return open(createdAt).merged(at);
        }

        Found closed(Instant at) {
            return new Found(nativeId, "closed", createdAt, at, at, null, head, title, draft);
        }

        Found merged(Instant at) {
            return new Found(nativeId, "closed", createdAt, at, at, at, head, title, draft);
        }

        Found locked(Instant at) {
            return new Found(nativeId, "locked", createdAt, at, null, null, head, title, draft);
        }

        Found reopened(Instant at) {
            return new Found(nativeId, "open", createdAt, at, null, null, head, title, draft);
        }

        Found pushed(String newHead, Instant at) {
            return new Found(nativeId, state, createdAt, at, closedAt, mergedAt, newHead, title, draft);
        }

        Found titled(String newTitle, Instant at) {
            return new Found(nativeId, state, createdAt, at, closedAt, mergedAt, head, newTitle, draft);
        }

        Found draft(boolean isDraft, Instant at) {
            return new Found(nativeId, state, createdAt, at, closedAt, mergedAt, head, title, isDraft);
        }

        /** One number for each native ID, clear of the numbers that the fixtures use. */
        int number() {
            return 1_000 + (int) (nativeId % 1_000_000);
        }

        String gitLabState() {
            if (mergedAt != null) return "merged";
            return state.equals("open") ? "opened" : state;
        }
    }

    private OccasionHistory occasion(Prepared prepared, ItemEventName name) {
        return itemEvents(prepared).stream()
                .filter(event -> event.getName().equals(name.value()))
                .reduce((older, newer) -> newer)
                .orElseThrow();
    }

    /** Settles the head's checks, which records the checks event of the pull request. */
    private void settleChecks(Prepared prepared) {
        var item = prepared.item();
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        long repositoryId = Objects.requireNonNull(pull.getRepository()).getId();
        var context = Objects.requireNonNull(transactions.execute(status -> ProcessingContext.forWebhook(
                item.workspaceId(),
                repositories.findById(repositoryId).orElseThrow(),
                "completed",
                IdentityProviderType.GITHUB)));
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        Instant readAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        checkRuns.observe(
                repositoryId,
                settled(head, List.of(checkRun("build", "success", readAt)), readAt),
                context,
                EventSteps.untracked());
    }

    /** Makes every window of this item due, then runs the closer once. */
    private void closeWindows(Prepared prepared) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_occasion SET retry_at=? WHERE workspace_id=? AND item_id=? AND state='WAITING'",
                        Timestamp.from(clock.instant().minusSeconds(1)),
                        prepared.item().workspaceId(),
                        prepared.item().itemId());
        closeDueWindows();
    }

    private void closeDueWindows() {
        reaper.run(
                clock.instant(),
                true,
                false,
                ledger.sweepBatchSize(),
                System.nanoTime() + Duration.ofSeconds(30).toNanos());
    }

    private record Prepared(ItemRef item, ItemVersion version, ItemEventName name, ScmDomainEvent.Event event) {}

    private Fixture fixture(IdentityProviderType type) {
        return fixture(
                type, type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test");
    }

    private Fixture fixture(IdentityProviderType type, String url) {
        String slug = "scm-source-" + UUID.randomUUID();
        var provider = providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)));
        Workspace workspace = type == IdentityProviderType.GITHUB
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(
                                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug),
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE))
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
        WorkspaceTestFixtures.insertSettings(jdbc, workspace.getId());
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("source");
        repository.setNameWithOwner(slug + "/source");
        repository.setHtmlUrl(url + "/" + slug + "/source");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug + "-author", provider));
        return new Fixture(workspace, provider, repository, author, monitor.getConnectionId());
    }

    private ItemRef repositoryItem(Fixture fixture) {
        return writer.importRoot(
                new ItemRegistration(
                        fixture.workspace().getId(),
                        ScmItemEvents.REPOSITORY,
                        fixture.repository().getId(),
                        null,
                        null),
                fixture.connectionId());
    }

    private record Fixture(
            Workspace workspace, IdentityProvider provider, Repository repository, User author, long connectionId) {}
}
