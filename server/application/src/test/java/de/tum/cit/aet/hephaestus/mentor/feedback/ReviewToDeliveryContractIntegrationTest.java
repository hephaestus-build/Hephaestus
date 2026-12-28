package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ComposeRunGateway;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.agentruns.task.TaskEnvelope;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackReadbackObservedEvent;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionClosing;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionPlans;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionSessions;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionRecords;
import de.tum.cit.aet.hephaestus.mentor.handler.PublicationContextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionInputsRelease;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionToolTrace;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewComposeRunKind;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionResume;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.runtime.AgentRuntimeWithoutCluster;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.handler.PracticeCatalogInjector;
import de.tum.cit.aet.hephaestus.reviews.handler.PracticeScriptInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.WorkflowInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.CompositionAttemptEnded;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.RefusalOutcome;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxRuns;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxReviewClaims;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.PublicReviewTimes;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.testconfig.AfterCommitCheckpoint;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.commons.io.FileUtils;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One item review from the worker's admission to its posted copy on the pull request. Admission, preparation, the
 * gate, the target resolver and the send state machine are the application's own beans; only GitHub's GraphQL
 * transport is scripted.
 */
class ReviewToDeliveryContractIntegrationTest extends BaseIntegrationTest {
    private static final Duration KILLED_SERVER_LEASE = Duration.ofSeconds(5);
    private static final String RECORD = "context/pull-request.md";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";
    private static final String PLACE_SUMMARY =
            "Name the failure cause in the error message, so the next reader can act on it.";
    private static final String TREE_SOURCE = "scm.repository.tree";
    private static final String TREE_HEAD = SandboxLayout.REPO_MOUNT_RELATIVE + ".git/HEAD";
    private static final String TREE_FILE = "export.txt";
    private static final String UNCITED_FILE = "uncited.txt";
    private static final String CHANGE_RECORD = "context/change.json";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ResultAdmissionService admission;

    @Autowired
    private CompositionAdmissions compositionAdmissions;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private EvidenceFileReads reads;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private CompositionRecords compositionRecords;

    @Autowired
    private PublicReviewTimes publicReviewTimes;

    @Autowired
    private ReviewCompositionContinuation continuation;

    @Autowired
    private FeedbackRepair repairs;

    @Autowired
    private ReviewJobAssignments assignments;

    @Autowired
    private ItemDescriptorRegistry descriptors;

    @Autowired
    private PracticeReviewProperties reviewProperties;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository basis;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackCopiedIdentities copiedIdentities;

    @Autowired
    private HistoryCustodyQuery custody;

    @Autowired
    private FeedbackSendQueue sendQueue;

    @Autowired
    private ScmItemService itemSource;

    @Autowired
    private ItemRepository items;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private FeedbackStoreService feedbackStore;

    @Autowired
    private CredentialBundleConverter credentials;

    private boolean silencedBefore;

    @Autowired
    private ReviewStart reviewStart;

    @Autowired
    private CompositionToolTrace toolTrace;

    @Autowired
    private RunModelAdmission runModels;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PracticeStagingStore stagingStore;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private ReviewCompositionResume compositionResume;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ReviewJobCompletionService completion;

    @Autowired
    private ReviewCompositionBasisRepository compositionBases;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private FeedbackProducerSelection producerSelection;

    @Autowired
    private OwnerScope owners;

    @BeforeEach
    void deliverPublicCopies() {
        // A new instance starts silenced, and so does the test database; these tests assert what is posted.
        silencedBefore = SilentModeRows.isOn(jdbc);
        silence(false);
    }

    private @Nullable String publicDigest(UUID jobId) {
        var found = PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT public_review_digest FROM composition_record WHERE job_id = ?", String.class, jobId);
        return found.isEmpty() ? null : found.getFirst();
    }

    @Test
    void shouldReopenACompactSealAndWithholdWhenItsStagedTextIsGone() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), true)) {
            var identity = review.identity();
            var request = request(review);
            var candidate = (ObjectNode) request.results().getFirst().candidate();
            var citation = (ObjectNode)
                    candidate.path("problems").path(0).path("citations").path(0);
            String head = "a".repeat(40);
            citation.put("sourceKind", TREE_SOURCE)
                    .put("sourcePath", TREE_HEAD)
                    .put("path", TREE_FILE)
                    .put("commit", head)
                    .put("startLine", 2)
                    .put("endLine", 2);
            admission.stage(identity, request);
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), identity.jobId()))
                    .hasValueSatisfying(
                            basis -> assertThat(basis.getPayload().path("files").propertyNames())
                                    .contains(
                                            SandboxLayout.REPO_MOUNT_RELATIVE + TREE_FILE,
                                            SandboxLayout.REPO_MOUNT_RELATIVE + UNCITED_FILE));

            var directory =
                    files.renderingDirectory(jobs.findById(identity.jobId()).orElseThrow());
            review.inputs().close();
            FileUtils.deleteDirectory(directory.toFile());
            assertThat(admission.sealIfComplete(identity)).isTrue();
            var job = jobs.findById(identity.jobId()).orElseThrow();
            var basis = compositionBases
                    .findByWorkspaceIdAndJobId(review.workspaceId(), identity.jobId())
                    .orElseThrow();
            assertThat(basis.getBasisVersion()).isEqualTo(2);
            assertThat(basis.getCopies()).hasSize(1);

            var remaining = new TreeMap<>(continuation.retainedInputs(job));
            assertThat(remaining.keySet()).contains(RECORD, CHANGE_RECORD).noneMatch(path -> path.startsWith("repos/"));
            var manifest = mapper.readTree(Objects.requireNonNull(remaining.get(SandboxLayout.MANIFEST_PATH)));
            String stagedPath =
                    manifest.path("citableTexts").path(0).path("stagedPath").asString();
            assertThat(stagedPath).startsWith("context/staged/");
            var sessions = sessions();
            assertThat(sessions.next(job, identity, Set.of()))
                    .hasValueSatisfying(next -> assertThat(next)
                            .isInstanceOfSatisfying(CompositionSessions.Session.class, session -> {
                                assertThat(session.destination()).isEqualTo(FeedbackDestination.ON_WORK);
                                assertThat(session.input())
                                        .contains("`" + TREE_FILE + "` at `" + head + "`", "[L2] " + QUOTE)
                                        .doesNotContain("Uncited checkout text");
                            }));

            assertThat(remaining.remove(stagedPath)).isNotNull();
            ((ObjectNode) basis.getPayload().path("files")).remove(stagedPath);
            basis.setBasisDigest(ReviewCompositionBasis.digest(remaining));
            transactions.executeWithoutResult(status -> compositionBases.save(basis));
            assertThatThrownBy(() -> continuation.retainedInputs(job))
                    .isInstanceOf(ReviewCompositionContinuation.InputsUnavailableException.class)
                    .hasMessage("The original citable text is unavailable");
            assertThat(sessions.next(job, identity, Set.of()))
                    .contains(new CompositionSessions.Unavailable(CompositionStop.INPUTS_GONE));
        }
    }

    @AfterEach
    void restoreInstanceSettings() {
        silence(silencedBefore);
        ReviewHistoryStartRows.set(jdbc, null);
    }

    /**
     * A stage holds the copy fence in its transaction, then its admission policy reads custody through a lease. If an
     * erasure queued behind that transaction meanwhile, the read runs under the stage's own hold instead of waiting
     * behind the erasure for good: the stage completes, and the erasure goes next.
     */
    @Test
    void shouldCompleteAStageThatAnErasureQueuedBehind() throws Exception {
        String fence = "locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2"
                + " AND database=(SELECT oid FROM pg_database WHERE datname=current_database())";
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID jobId = review.identity().jobId();
            var rowHeld = new CompletableFuture<Integer>();
            var releaseRow = new CountDownLatch(1);
            var executor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                // The stage takes the fence, then waits for this job row: an erasure then queues behind its hold.
                var rowLock = executor.submit(() -> transactions.executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT id FROM review_job WHERE id=? FOR UPDATE", jobId);
                    rowHeld.complete(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    try {
                        assertThat(releaseRow.await(20, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }));
                int row = rowHeld.get(15, TimeUnit.SECONDS);
                var staging = executor.submit(() -> admission.stage(review.identity(), request(review)));
                int stage = await().atMost(8, TimeUnit.SECONDS)
                        .until(
                                () -> jdbc
                                        .queryForList(
                                                "SELECT pid FROM pg_locks WHERE " + fence
                                                        + " AND mode='ShareLock' AND granted AND ?=ANY(pg_blocking_pids(pid))",
                                                Integer.class,
                                                row)
                                        .stream()
                                        .findFirst()
                                        .orElse(-1),
                                pid -> pid > 0);
                // An erasure's exclusive wait, on this test's own session with no lock bound, as the erasure runner's.
                var erasureBackend = new CompletableFuture<Integer>();
                var erasure = executor.submit(() -> {
                    try (var connection =
                            Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
                        try (var statement = connection.createStatement()) {
                            try (var result = statement.executeQuery("SELECT pg_backend_pid()")) {
                                result.next();
                                erasureBackend.complete(result.getInt(1));
                            }
                            statement.execute("SET lock_timeout = 0");
                            statement.execute("SELECT pg_advisory_lock(2165,1)");
                            statement.execute("SELECT pg_advisory_unlock(2165,1)");
                            statement.execute("RESET lock_timeout");
                        } catch (SQLException | RuntimeException failed) {
                            // Never return a session in an unknown lock state to the pool.
                            connection.abort(Runnable::run);
                            throw failed;
                        }
                    }
                    return null;
                });
                int erasing = erasureBackend.get(15, TimeUnit.SECONDS);
                await().atMost(8, TimeUnit.SECONDS)
                        .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT count(*) FROM pg_locks WHERE " + fence
                                                + " AND mode='ExclusiveLock' AND NOT granted AND pid=?"
                                                + " AND ?=ANY(pg_blocking_pids(pid))",
                                        Integer.class,
                                        erasing,
                                        stage))
                                > 0);
                releaseRow.countDown();
                rowLock.get(15, TimeUnit.SECONDS);
                try {
                    assertThat(staging.get(15, TimeUnit.SECONDS))
                            .as("the stage completes; its custody read did not queue behind the erasure")
                            .isNotNull();
                    erasure.get(15, TimeUnit.SECONDS);
                } finally {
                    // Only this test's own erasure session, if it still waits or holds.
                    if (!erasure.isDone())
                        jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, erasing);
                }
            } finally {
                releaseRow.countDown();
                executor.shutdownNow();
            }

            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.STAGED));
        }
    }

    @Test
    void shouldKeepStagingPrivateAndSealAfterAnInterruptedAttemptWithoutItsFolder() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            var receipt = admission.stage(review.identity(), request);
            assertThat(admission.stage(review.identity(), request)).isEqualTo(receipt);
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.STAGED);
                        assertThat(member.getResultId()).isNull();
                    });
            assertThatThrownBy(() -> admission.stage(review.identity(), request(review, "A changed candidate")))
                    .isInstanceOf(AdmissionConflictException.class);
            var before = jobs.findById(review.identity().jobId()).orElseThrow();
            var directory = files.renderingDirectory(before);
            review.inputs().close();
            FileUtils.deleteDirectory(directory.toFile());
            RuntimeJobTestData.reclaim(jdbc, before);
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    before.getId(), review.workspaceId(), 1, before.getRunId());
            assertThatThrownBy(() -> admission.stage(review.identity(), request))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            var captured = capturedFiles(review);
            assertThat(captured).isNotEmpty();
            transactions.executeWithoutResult(status -> {
                assertThat(admission.sealIfComplete(identity)).isTrue();
                assertThat(capturedFiles(review))
                        .as("the seal ends the captured work in its own transaction")
                        .isEmpty();
                status.setRollbackOnly();
            });
            assertThat(capturedFiles(review))
                    .as("a seal that does not commit leaves the captured work as it was")
                    .isEqualTo(captured);
            assertThat(admission.sealIfComplete(identity)).isTrue();
            assertThat(capturedFiles(review)).isEmpty();
            assertThat(admission.sealIfComplete(identity)).isFalse();
            var sealed = jobs.findById(before.getId()).orElseThrow();
            assertThat(resultIds(review)).hasSize(1);
            assertThat(sealed.getAdmissionAttempt()).isEqualTo(1);
            assertThat(continuation.retainedInputs(sealed)).anySatisfy((path, bytes) -> {
                assertThat(path).startsWith("context/staged/");
                assertThat(new String(bytes, StandardCharsets.UTF_8)).contains(QUOTE);
            });
        }
    }

    /**
     * A person who wrote words of the capture refuses AI while the review runs. The next attempt captures without their
     * words and the review finishes. A practice that was staged before is not run again. Its citations came from the
     * earlier capture, so no composition reads them.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishAReviewOnANewCaptureWhenAWriterRefusesAiWhileItRuns(boolean stagedBefore) {
        // The refusal stays in the database, so each case has its own writer.
        var subject = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE));
        var writer = new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), List.of(writer))) {
            var sibling = sibling(review, "second-practice", DefinitionTestFixtures.definition());
            if (stagedBefore) admission.stage(review.identity(), request(review));
            UUID jobId = review.identity().jobId();
            var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 1L, review.workspaceId());
            var calls = reviewCalls();
            var call = call(review.identity());
            assertThat(calls.refusal(call, model)).isNull();

            refusesAi(writer);

            assertThat(calls.refusal(call, model)).isEqualTo(AttemptCallScope.Refusal.INPUTS_OUTDATED);
            calls.inputsOutdated(call);
            review.inputs().close();
            var job = claimAgain(jobs.findById(jobId).orElseThrow());
            jdbc.update("UPDATE review SET status='RUNNING' WHERE id=?", review.reviewId());
            assertThat(assignments.open(job))
                    .extracting(ReviewAssignmentSnapshot::practiceSlug)
                    .containsExactlyInAnyOrderElementsOf(
                            stagedBefore
                                    ? List.of(sibling.getSlug())
                                    : List.of(review.practiceSlug(), sibling.getSlug()));
            assertThat(context.getBean(ScmCaptureConsent.class).admits(contributor(writer)))
                    .as("the new capture leaves their words out")
                    .isFalse();
            var identity = identity(job);
            try (var again = capture(job, review.work(), List.of(), false)) {
                jobs.saveAndFlush(job);
                assertThat(calls.refusal(call(identity), model)).isNull();
                if (!stagedBefore) admission.stage(identity, request(review, identity, review.practiceSlug()));
                admission.stage(identity, request(review, identity, sibling.getSlug()));
                assertThat(again).isNotNull();
            }

            assertThat(admission.sealIfComplete(identity)).isTrue();

            var sealed = jobs.findById(jobId).orElseThrow();
            assertThat(resultIds(review)).hasSize(2);
            assertThat(sealed.getAdmissionAttempt()).isEqualTo(identity.attempt());
            assertThat(RuntimeJobTestData.spent(jdbc, sealed)).isOne();
            if (stagedBefore)
                assertThatThrownBy(() -> continuation.retainedInputs(sealed))
                        .isInstanceOfSatisfying(
                                ReviewCompositionContinuation.InputsUnavailableException.class,
                                gone -> assertThat(gone.erased()).isFalse());
            else assertThat(continuation.retainedInputs(sealed)).isNotEmpty();
        }
    }

    /** The author of a linked issue is nobody whom the review is about, so only the receipt's writers name them. */
    @Test
    void shouldSendNoCallOnceTheAuthorOfALinkedIssueRefusesAi() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
            var author = users.save(TestUserFactory.createUser(
                    nativeId, "issue-author-" + nativeId, review.work().provider()));
            transactions.executeWithoutResult(status -> {
                var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
                var issue = new Issue();
                issue.setNativeId(nativeId);
                issue.setProviderId(gitHub());
                issue.setRepository(pull.getRepository());
                issue.setNumber(21);
                issue.setTitle("Exports fail");
                issue.setBody("The export fails and nobody sees why.");
                issue.setState(Issue.State.OPEN);
                issue.setAuthor(author);
                issue.setHtmlUrl("https://github.com/" + review.repository() + "/issues/21");
                issue.setCreatedAt(Instant.now());
                issue.setUpdatedAt(Instant.now());
                pull.replaceClosingIssues(
                        Set.of(context.getBean(IssueRepository.class).save(issue)));
                pullRequests.save(pull);
            });
            review.inputs().close();
            var claimed = jobs.findById(review.identity().jobId()).orElseThrow();
            reapLost(claimed);
            var job = claimAgain(claimed);
            var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 1L, review.workspaceId());

            try (var inputs = capture(job, review.work(), List.of(), false, () -> {
                var request = new CaptureRequest(
                        review.reviewId(),
                        job.getId(),
                        job.getAttempt(),
                        Set.of(LinkedWorkItemContentSource.KIND),
                        ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE,
                        3);
                var linked = itemSource
                        .capture(itemSource.pin(review.item(), null), request)
                        .files();
                assertThat(new String(
                                Objects.requireNonNull(linked.get("context/linked_work_items/21.md")),
                                StandardCharsets.UTF_8))
                        .contains("nobody sees why");
                return linked;
            })) {
                assertThat(inputs).isNotNull();
                assertThat(reviewCalls().refusal(call(identity(job)), model)).isNull();

                refusesAi(new PersonCopyIdentity("GITHUB", "https://github.com", Long.toString(nativeId), null));

                assertThat(reviewCalls().refusal(call(identity(job)), model))
                        .isEqualTo(AttemptCallScope.Refusal.INPUTS_OUTDATED);
            }
        }
    }

    /** The refusal comes between two calls of one composition: it ends with its own cause, and nothing runs after it. */
    @Test
    void shouldEndACompositionWithoutAnotherCallWhenAWriterRefusesAiDuringIt() throws Exception {
        var writer = new PersonCopyIdentity("GITHUB", "https://github.com", "9003", null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), List.of(writer))) {
            var response = admitStaged(review.identity(), request(review));
            review.inputs().close();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID composeRun = composeRun(job);
            UUID result = response.admitted().getFirst().resultId();
            var calls = new AtomicInteger();
            double unexpected = stopped(CompositionStop.UNEXPECTED);
            double gone = stopped(CompositionStop.INPUTS_GONE);

            try (var gateway = new ComposeRunGateway(
                    context, composingPolicy(true), new ReviewAttemptCustody(agentRuns), request -> {
                        if (calls.incrementAndGet() == 1) refusesAi(writer);
                        return composerAnswer(request, result);
                    })) {
                String token = gateway.sandbox(review.workspaceId(), subjectOf(composeRun));
                assertThat(gateway.drive(token)).isEqualTo("{\"ended\":204}");
                assertThat(gateway.drive(token)).isEqualTo("{\"idle\":true}");
            }

            assertThat(calls).hasValue(1);
            assertThat(stopped(CompositionStop.INPUTS_GONE)).isGreaterThan(gone);
            assertThat(stopped(CompositionStop.UNEXPECTED)).isEqualTo(unexpected);
            var completed = jobs.findById(job.getId()).orElseThrow();
            assertThat(completed.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
            assertThat(completed.getRunId()).as("no further attempt").isEqualTo(composeRun);
            assertThat(resultIds(review)).containsExactly(result);
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isNotEmpty()
                    .allSatisfy(withheld -> {
                        assertThat(withheld.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(withheld.getStopReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                    });
        }
    }

    private double stopped(CompositionStop cause) {
        return meters.find(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED).tag("cause", cause.tag()).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    /** What Reviews answer the model gateway before each call, with every other rule permitting it. */
    private AttemptCallScope reviewCalls() {
        var policy = mock(ReviewMemberAiPolicy.class);
        SandboxReviewClaims.answering(policy, true);
        var routes = mock(RunModelRoutes.class);
        when(routes.kindOf(anyLong(), any())).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        return ReviewCallFixtures.calls(
                jobs,
                SandboxReviewClaims.permission(context, policy, context.getBean(ReviewJobAssignments.class)),
                routes,
                mock(ReviewJobLifecycleService.class),
                context.getBean(AttemptCopyReceipts.class),
                reviewRuns,
                Objects.requireNonNull(transactions.getTransactionManager()));
    }

    private static CallAttempt call(ResultAdmissionService.AdmissionIdentity identity) {
        return new CallAttempt(
                CallSource.REVIEW, identity.jobId(), identity.attempt(), identity.runId(), identity.workspaceId());
    }

    /** The first result of {@link #request(ClaimedReview)} for another practice, as this attempt sends it. */
    private AdmissionRequestDTO request(
            ClaimedReview review, ResultAdmissionService.AdmissionIdentity identity, String practiceSlug) {
        var sent = request(review).results().getFirst();
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                identity.jobId(),
                identity.attempt(),
                List.of(new SubmittedResultDTO(
                        practiceSlug, sent.itemId(), sent.itemVersion(), sent.candidate(), sent.readReceipts(), null)),
                List.of(),
                null);
    }

    private ScmCaptureConsent.Contributor contributor(PersonCopyIdentity person) {
        return new ScmCaptureConsent.Contributor(new PersonIdentity(gitHub(), person.subject(), null), person);
    }

    private long gitHub() {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
    }

    private void refusesAi(PersonCopyIdentity person) {
        var account = new Account("Writer");
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        var link = new Identity();
        link.setAccount(context.getBean(AccountRepository.class).saveAndFlush(account));
        link.setProviderId(gitHub());
        link.setProviderUserKey(person.subject());
        identities.saveAndFlush(link);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldBuildTheFolderThatASealReadsAfterItsTransactionRollsBack(boolean interrupted) throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            Path folder = reads.verificationDirectory(job).source();
            // This server lost the attempt's folder, and the seal keeps the composition inputs from that folder.
            review.inputs().close();
            try (var paths = Files.walk(folder)) {
                paths.filter(Files::isDirectory)
                        .forEach(directory -> directory.toFile().setWritable(true));
            }
            FileUtils.deleteDirectory(folder.toFile());
            jdbc.update(
                    "DELETE FROM review_composition_basis WHERE workspace_id=? AND job_id=?",
                    review.workspaceId(),
                    job.getId());

            if (interrupted) admission.finishInterrupted(review.identity(), ReviewStopReason.EXECUTION_INCOMPLETE);
            else assertThat(admission.sealIfComplete(review.identity())).isTrue();

            assertThat(folder).as("built again after the seal rolled back").isDirectory();
            var sealed = jobs.findById(job.getId()).orElseThrow();
            assertThat(sealed.getAdmissionAttempt()).isZero();
            assertThat(continuation.retainedInputs(sealed)).containsKey(RECORD);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepProvenInapplicabilityWhenSealingRetainedWork(boolean interrupted) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "absent-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            ((ObjectNode) Objects.requireNonNull(job.getCapture()))
                    .withObject("readiness")
                    .withObject("applicability")
                    .set(
                            sibling.getSlug(),
                            mapper.valueToTree(new AppliesWhenCheck(
                                    true,
                                    "The occasion does not apply",
                                    List.of(new AppliesWhenCheck.Clause(
                                            "An applicable occasion",
                                            new SourceKind("scm.pull-request.core"),
                                            AppliesWhenCheck.Result.NOT_FOUND)))));
            jobs.saveAndFlush(job);

            assertThat(assignments.readyToSeal(job, assignments.load(job))).isTrue();
            if (interrupted) admission.finishInterrupted(review.identity(), ReviewStopReason.EXECUTION_INCOMPLETE);
            else assertThat(admission.sealIfComplete(review.identity())).isTrue();

            var member = reviewItems
                    .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            sibling.getId(),
                            review.item().itemId())
                    .orElseThrow();
            assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED);
            assertThat(member.getReason()).isNull();
            assertThat(results.findById(Objects.requireNonNull(member.getResultId()))
                            .orElseThrow()
                            .getOutcome())
                    .isEqualTo(ResultOutcome.DOES_NOT_APPLY);
            assertThat(resultIds(review)).hasSize(2);
        }
    }

    /** The practice stays owed whatever stopped the run, and the review says what that was. */
    @ParameterizedTest
    @CsvSource({"DEADLINE, DEADLINE", "EXECUTION_INCOMPLETE, EXECUTION_INCOMPLETE"})
    void shouldNameWhatStoppedTheReviewWhenAPracticeNeverFinished(ReviewStopReason stop, String named) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "unfinished-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            admission.stage(review.identity(), request(review));

            admission.finishInterrupted(review.identity(), stop);
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());

            await().untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(jdbc.queryForObject(
                                "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .isEqualTo("PARTIAL/" + named);
            });
            assertThat(jdbc.queryForObject(
                            "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?"
                                    + " AND practice_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId(),
                            sibling.getId()))
                    .isEqualTo("WITHHELD/NOT_RUN");
            assertThat(resultIds(review)).hasSize(1);
        }
    }

    @Test
    void shouldWithholdAPracticeThatFailedWhileItsAttemptRunsAndJudgeItsSibling() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "judged-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            var identity = review.identity();
            assertThat(jobs.findById(identity.jobId()).orElseThrow().getStatus())
                    .isEqualTo(ReviewJobStatus.RUNNING);
            var sent = request(review).results().getFirst();

            // The runner stages each practice as it ends, while its attempt still runs: here a script that failed
            // to load, then a sibling with a result.
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            identity.jobId(),
                            identity.attempt(),
                            List.of(),
                            List.of(new RuntimeNonResultDTO(review.practiceSlug(), ReviewStopReason.EXECUTION_FAILED)),
                            null));
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            identity.jobId(),
                            identity.attempt(),
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts(),
                                    null)),
                            List.of(),
                            null));
            var sealed = compositionAdmissions.admit(
                    identity,
                    new SealResultsRequestDTO(3, review.reviewId(), identity.jobId(), identity.attempt()),
                    () -> {});

            assertThat(sealed.admitted())
                    .singleElement()
                    .satisfies(value -> assertThat(value.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(jdbc.queryForObject(
                            "SELECT state || '/' || reason FROM review_item WHERE workspace_id=? AND review_id=? AND"
                                    + " practice_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId()))
                    .isEqualTo("WITHHELD/EXECUTION_FAILED");
            assertThat(resultIds(review)).hasSize(1);
        }
    }

    /**
     * Each answer of a workflow package stands alone. An answer names the agent step that checked its practice: no step
     * of another practice, no read, and no step at all for a practice without a package.
     */
    @Test
    void shouldSealTheAnswersOfAPackageWithTheStepsThatGaveThem(
            @Autowired WorkflowVersionService packages, @Autowired PracticeWorkflows workflows) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var definition = DefinitionTestFixtures.definition();
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            var first = earlier.pending().scenario().practice();
            var second = beside(earlier, "second-answer");
            var third = beside(earlier, "no-answer");
            long workflow = packages.save(
                    earlier.workspaceId(),
                    "hand-off",
                    Map.of("workflow.json", workflowManifest(earlier.item().kind()), "workflow.ts", "export {};\n"),
                    null);
            long explains = Objects.requireNonNull(
                    versions.appendWithWorkflow(first, definition, new WorkflowPin(workflow, "explains"), null)
                            .getId());
            long verify = Objects.requireNonNull(
                    versions.appendWithWorkflow(second, definition, new WorkflowPin(workflow, "verify"), null)
                            .getId());
            var pinned = workflows.pinned(earlier.workspaceId(), Set.of(explains, verify));

            try (var review = claim(earlier.work(), List.of(), false)) {
                admissions.assigned(review.pending(), second);
                admissions.assigned(review.pending(), third);
                var identity = review.identity();
                var run = checkedTogether(owner, review, workflow, first, second);
                useCurrentCopy(owner, identity.jobId());
                var ofFirst = Objects.requireNonNull(pinned.get(explains));
                var ofSecond = Objects.requireNonNull(pinned.get(verify));
                var checkedFirst = ReviewStepFixtures.succeeded(
                        owner, identity.jobId(), run, ReviewStepKind.AGENT, "check-practice", ofFirst);
                var checkedSecond = ReviewStepFixtures.succeeded(
                        owner, identity.jobId(), run, ReviewStepKind.AGENT, "check-practice", ofSecond);
                var read = ReviewStepFixtures.succeeded(
                        owner, identity.jobId(), run, ReviewStepKind.READ, "read-record", ofFirst);

                for (var refused : List.of(
                        answer(review, first.getSlug(), checkedFirst.replace("check-practice", "missing")),
                        answer(review, first.getSlug(), checkedSecond),
                        answer(review, first.getSlug(), read),
                        answer(review, third.getSlug(), checkedFirst)))
                    assertThatThrownBy(() -> admission.stage(identity, refused))
                            .isInstanceOf(AdmissionConflictException.class);
                admission.stage(identity, answer(review, second.getSlug(), checkedSecond));
                admission.stage(
                        identity,
                        new AdmissionRequestDTO(
                                3,
                                review.reviewId(),
                                identity.jobId(),
                                identity.attempt(),
                                List.of(),
                                List.of(new RuntimeNonResultDTO(third.getSlug(), ReviewStopReason.EXECUTION_FAILED)),
                                null));
                admission.stage(identity, answer(review, first.getSlug(), checkedFirst));
                assertThat(resultIds(review)).as("before the seal").isEmpty();

                var sealed = compositionAdmissions.admit(
                        identity,
                        new SealResultsRequestDTO(3, review.reviewId(), identity.jobId(), identity.attempt()),
                        () -> {});

                assertThat(sealed.admitted()).hasSize(2);
                assertThat(jdbc.queryForList(
                                "SELECT concat_ws('|', state, reason, detail->>'stepPath') FROM review_item"
                                        + " WHERE workspace_id=? AND review_id=? ORDER BY practice_id",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .containsExactly(
                                "JUDGED|" + checkedFirst, "JUDGED|" + checkedSecond, "WITHHELD|EXECUTION_FAILED");
            }
        }
    }

    /** Stores the one run of the package that checks both practices, as the plan of a review does. */
    private WorkflowInvocation checkedTogether(
            JdbcTemplate owner, ClaimedReview review, long workflow, Practice first, Practice second) {
        var run = new WorkflowInvocation(workflow, List.of(first.getId(), second.getId()));
        owner.update(
                "UPDATE review SET checks=jsonb_set(checks,'{invocations}',CAST(? AS jsonb)) WHERE id=?",
                mapper.writeValueAsString(List.of(run)),
                review.reviewId());
        return run;
    }

    private Practice beside(ClaimedReview review, String slug) {
        return versions.create(new PracticeVersionService.NewPractice(
                review.workspaceId(),
                slug,
                review.item().kind(),
                DefinitionTestFixtures.definition(),
                null,
                1,
                review.developerId()));
    }

    /**
     * The whole path of a review with a workflow package, with the runner's real process: the server stages the package,
     * the program reads the record once and starts one agent step for each practice, and both answers are sealed
     * together. Only the capture and the model's sessions are the test's.
     */
    @Test
    void shouldReviewTwoPracticesWithOnePackageFromItsProgramToTheSeal(
            @Autowired WorkflowVersionService packages, @TempDir Path workspace) throws Exception {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var definition = DefinitionTestFixtures.definition();
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            var first = earlier.pending().scenario().practice();
            var second = beside(earlier, "says-how-to-verify");
            long workflow = packages.save(
                    earlier.workspaceId(),
                    "hand-off",
                    Map.of("workflow.json", workflowManifest(earlier.item().kind()), "workflow.ts", """
                            import { defineWorkflow } from "@hephaestus/practice-scripts";

                            export default defineWorkflow(async (ctx) => {
                              const record = await ctx.read(
                                "read-record",
                                async (from) => (await from.evidence.record("pull-request.md")).text,
                              );
                              await ctx.each(ctx.assignments, async (assignment) => {
                                const context = [{ label: "Record", value: record }];
                                await ctx.review("check-practice", assignment, { context });
                              });
                            });
                            """),
                    null);
            versions.appendWithWorkflow(first, definition, new WorkflowPin(workflow, "explains"), null);
            versions.appendWithWorkflow(second, definition, new WorkflowPin(workflow, "verify"), null);

            try (var review = claim(earlier.work(), List.of(), false)) {
                admissions.assigned(review.pending(), second);
                admissions.onCloudModel(review.pending());
                var identity = review.identity();
                checkedTogether(owner, review, workflow, first, second);
                // Both practices read the same sources of the one capture.
                owner.update("""
                        UPDATE review_practice p SET capture_decision=f.capture_decision FROM review_practice f
                        WHERE p.review_id=? AND p.practice_id=? AND f.review_id=p.review_id AND f.practice_id=?
                        """, review.reviewId(), second.getId(), first.getId());
                useCurrentCopy(owner, identity.jobId());

                runPackage(
                        review,
                        workspace,
                        Map.of(
                                first.getSlug(), session("The export handler drops the failure cause"),
                                second.getSlug(), session("The export handler hides why it failed")));
                var steps = owner.queryForList(
                        "SELECT kind, status, path FROM review_step WHERE job_id=? ORDER BY started_at, path",
                        identity.jobId());
                assertThat(steps)
                        .extracting(step -> step.get("kind") + "/" + step.get("status"))
                        .containsExactly("WORKFLOW/SUCCEEDED", "READ/SUCCEEDED", "AGENT/SUCCEEDED", "AGENT/SUCCEEDED");
                assertThat(jdbc.queryForList(
                                "SELECT concat_ws('/', i.state, i.reason, r.summary, i.detail->>'stepPath')"
                                        + " FROM review_item i JOIN result r ON r.review_id=i.review_id"
                                        + " AND r.practice_id=i.practice_id AND r.workspace_id=i.workspace_id"
                                        + " WHERE i.workspace_id=? AND i.review_id=? ORDER BY i.practice_id",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .containsExactly(
                                "JUDGED/The export handler drops the failure cause/"
                                        + steps.get(2).get("path"),
                                "JUDGED/The export handler hides why it failed/"
                                        + steps.get(3).get("path"));
            }
        }
    }

    private void runPackage(ClaimedReview review, Path workspace, Map<String, ?> sessions) throws Exception {
        var identity = review.identity();
        var snapshots = context.getBean(ReviewSnapshotQuery.class);
        var catalog = context.getBean(PracticeCatalogInjector.class);
        var inputs = context.getBean(PracticeScriptInputs.class);
        var workflows = context.getBean(WorkflowInputs.class);
        for (var file : review.inputs().filesOnDisk().entrySet())
            stageInto(workspace, file.getKey(), Files.readAllBytes(file.getValue()));
        var stored = snapshots.find(review.workspaceId(), review.reviewId()).orElseThrow();
        var assigned = assignments.load(jobs.findById(identity.jobId()).orElseThrow());
        var staged = new TreeMap<String, byte[]>();
        catalog.inject(staged, assigned, Map.of());
        for (var assignment : assigned)
            staged.putAll(inputs.stage(stored, assignment, mapper.createObjectNode(), Instant.now()));
        workflows.stage(staged, identity.jobId(), stored, assigned);
        staged.put(
                SandboxLayout.TASK_ENVELOPE_FILENAME,
                mapper.writeValueAsBytes(TaskEnvelope.practiceReview(
                        review.reviewId(), identity.jobId(), identity.attempt(), review.workspaceId())));
        for (var file : staged.entrySet()) stageInto(workspace, file.getKey(), file.getValue());

        try (var server = new ReviewRunnerServer(context, identity)) {
            var ended = server.run(workspace, sessions);
            assertThat(ended.exitCode())
                    .as(() -> "exit of the runner: " + ended.errors())
                    .isZero();
        }
    }

    /** What the model's session of one practice reads and submits: {@code SessionScript} of the runner's test host. */
    private Map<String, Object> session(String summary) {
        return Map.of("reads", RECORD, "submits", List.of(mapper.readTree("""
                {"outcome":"NOT_MET","summary":"%1$s",
                 "explanation":"The pull request says its new export handler returns without the failure cause.",
                 "citations":[],
                 "problems":[{"severity":"MAJOR","summary":"%1$s",
                   "explanation":"The new handler catches the export failure and returns without it.",
                   "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%2$s","path":"%2$s",
                     "startLine":3,"endLine":3,"quote":"%3$s"}],
                   "basis":{"type":"duty","criterionQuote":"Explain the change and its purpose.","event":0,
                     "explanation":"The pull request must explain its change."},
                   "nextStep":"Rethrow the failure with its cause."}],
                 "evidence":{}}
                """.formatted(summary, RECORD, QUOTE))));
    }

    private String workflowManifest(ItemKind kind) {
        var practice = Map.of("itemKind", kind.value(), "modelPurposes", List.of("review-agent"));
        return mapper.writeValueAsString(Map.of(
                "format",
                "hephaestus.workflow/1",
                "name",
                "Hand-off",
                "runsTogether",
                true,
                "steps",
                List.of(
                        Map.of("name", "read-record", "kind", "READ", "label", "Reading the pull request"),
                        Map.of("name", "check-practice", "kind", "AGENT", "label", "Checking the practice")),
                "practices",
                Map.of("explains", practice, "verify", practice)));
    }

    private static void stageInto(Path workspace, String path, byte[] content) throws IOException {
        var file = workspace.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    /** Names the copy that the capture recorded as the job's current one. */
    private static void useCurrentCopy(JdbcTemplate owner, UUID jobId) {
        owner.update("""
                UPDATE review_job j SET evidence_copy_id=(SELECT c.id FROM person_evidence_copy c
                  WHERE c.job_id=j.id AND c.workspace_id=j.workspace_id AND c.state='READY') WHERE j.id=?
                """, jobId);
    }

    /** The first result of {@link #request(ClaimedReview)} for this practice, as a step of a package gave it. */
    private AdmissionRequestDTO answer(ClaimedReview review, String practiceSlug, String stepPath) {
        var identity = review.identity();
        var sent = request(review).results().getFirst();
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                identity.jobId(),
                identity.attempt(),
                List.of(new SubmittedResultDTO(
                        practiceSlug,
                        sent.itemId(),
                        sent.itemVersion(),
                        sent.candidate(),
                        sent.readReceipts(),
                        stepPath)),
                List.of(),
                null);
    }

    @Test
    void shouldSealTheValidPracticeWhenItsSiblingEvidenceExpired() {
        double recordedBefore = recorded();
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "retained-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            var original = request(review);
            var sent = original.results().getFirst();
            admission.stage(review.identity(), original);
            var firstBasis = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            assertThat(firstBasis.getAdmissionDigest()).isNull();
            assertThatThrownBy(() -> continuation.retainedInputs(
                            jobs.findById(review.identity().jobId()).orElseThrow()))
                    .isInstanceOf(ReviewCompositionContinuation.InputsUnavailableException.class);
            admission.stage(
                    review.identity(),
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            review.identity().jobId(),
                            0,
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts(),
                                    null)),
                            List.of(),
                            null));
            assertThat(compositionBases
                            .findByWorkspaceIdAndJobId(
                                    review.workspaceId(), review.identity().jobId())
                            .orElseThrow()
                            .getBasisDigest())
                    .isEqualTo(firstBasis.getBasisDigest());
            jdbc.update(
                    "UPDATE review_item SET staged_payload=jsonb_set(staged_payload,'{evidence,expiresAt}',to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId());
            var sealed = compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            assertThat(sealed.admitted())
                    .singleElement()
                    .satisfies(value -> assertThat(value.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(sealed.withheld())
                    .singleElement()
                    .satisfies(value -> assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE"));
            assertThat(resultIds(review)).hasSize(1);
            assertThat(recorded())
                    .as("the sealed result counts once its review commits")
                    .isEqualTo(recordedBefore + 1);
        }
    }

    private void addEarlierWriter(ClaimedReview earlier, UUID feedbackId, PersonCopyIdentity person) {
        jdbc.update(
                "INSERT INTO feedback_copied_identity(workspace_id, feedback_id, provider_type, provider_origin,"
                        + " subject) VALUES (?, ?, ?, ?, ?)",
                earlier.workspaceId(),
                feedbackId,
                person.providerType(),
                person.providerOrigin(),
                person.subject());
    }

    /**
     * Feedback hands its own copy record on (#6506). The earlier review's feedback read a person whom none of its
     * results names. Feedback composed from it must name that person too, or their erasure would keep it.
     */
    @Test
    void shouldNameThePeopleOfTheEarlierFeedbackOnWhatIsComposedFromIt() {
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "9001", null);
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID first = published(earlier, SUMMARY);
            assertThat(feedback.findById(first).orElseThrow().isCopiedIdentitiesRecorded())
                    .as("no earlier feedback on the work, so it read nobody's words")
                    .isTrue();
            assertThat(copiedIdentities.recorded(earlier.workspaceId(), List.of(first)))
                    .isEmpty();
            addEarlierWriter(earlier, first, person);
            deliveredOnTheWork(earlier.workspaceId(), first);

            try (var review = claim(earlier.work(), List.of(), false)) {
                UUID second = published(review, PLACE_SUMMARY);
                assertThat(feedback.findById(second).orElseThrow().isCopiedIdentitiesRecorded())
                        .isTrue();
                assertThat(copiedIdentities
                                .recorded(review.workspaceId(), List.of(second))
                                .get(second))
                        .contains(person);
            }
        }
    }

    /**
     * The earlier feedback names a person on its own record. A review after the start reads none of it, so its feedback
     * does not name them, while the earlier feedback keeps them for their erasure.
     */
    @Test
    void shouldNameNobodyOfTheFeedbackOfAReviewFromBeforeTheHistoryStart() {
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "9001", null);
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID first = published(earlier, SUMMARY);
            addEarlierWriter(earlier, first, person);
            deliveredOnTheWork(earlier.workspaceId(), first);
            ReviewHistoryStartRows.set(jdbc, Instant.now());

            try (var review = claim(earlier.work(), List.of(), false)) {
                UUID second = published(review, PLACE_SUMMARY);
                var history = compositionAdmissions.publicFeedbackHistory(review.identity());
                assertThat(history.history().feedback()).isEmpty();
                assertThat(feedback.findById(second).orElseThrow().isCopiedIdentitiesRecorded())
                        .isTrue();
                assertThat(copiedIdentities.recorded(review.workspaceId(), List.of(first, second)))
                        .containsEntry(first, List.of(person))
                        .doesNotContainKey(second);
            }
        }
    }

    /** A review corrects in place the comment of an earlier review from after the start, as before. */
    @Test
    void shouldCorrectInPlaceTheCommentOfAReviewFromAfterTheHistoryStart() {
        ReviewHistoryStartRows.set(jdbc, Instant.now());
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID first = published(earlier, SUMMARY);
            readBackOnTheWork(earlier.workspaceId(), first);

            try (var review = claim(earlier.work(), List.of(), false)) {
                var correction = correction(review, first);
                compositionAdmissions.checkPackage(review.identity(), correction);
                UUID second = compositionAdmissions
                        .publishPackage(review.identity(), correction)
                        .pieces()
                        .getFirst()
                        .feedbackId();

                assertThat(jdbc.queryForObject(
                                "SELECT replaces_id FROM feedback WHERE workspace_id = ? AND id = ?"
                                        + " AND composition->>'editOf' = replaces_id::text",
                                UUID.class,
                                review.workspaceId(),
                                second))
                        .isEqualTo(first);
            }
        }
    }

    /** A review does not read the comment of a review from before the start, so it cannot correct it. */
    @Test
    void shouldNotCorrectTheCommentOfAReviewFromBeforeTheHistoryStart() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID first = published(earlier, SUMMARY);
            readBackOnTheWork(earlier.workspaceId(), first);
            ReviewHistoryStartRows.set(jdbc, Instant.now());

            try (var review = claim(earlier.work(), List.of(), false)) {
                var correction = correction(review, first);

                assertThatThrownBy(() -> compositionAdmissions.checkPackage(review.identity(), correction))
                        .isInstanceOf(AdmissionConflictException.class);
                assertThatThrownBy(() -> compositionAdmissions.publishPackage(review.identity(), correction))
                        .isInstanceOf(AdmissionConflictException.class);
                assertThat(onWorkFeedback(review)).isEmpty();
            }
        }
    }

    /**
     * Intended (#6506): nobody can name every person of earlier feedback without a record, so feedback composed from it
     * gets an incomplete record. It names the people whom its jobs' receipts name, and an erasure decides it by these
     * rows, which can delete too much but never too little.
     */
    @Test
    void shouldRecordThePeopleOfItsJobsOnFeedbackComposedFromEarlierFeedbackWithoutARecord() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID first = published(earlier, SUMMARY);
            // As feedback from before the record existed.
            jdbc.update(
                    "UPDATE feedback SET copied_identities_recorded = false WHERE workspace_id = ? AND id = ?",
                    earlier.workspaceId(),
                    first);
            deliveredOnTheWork(earlier.workspaceId(), first);

            try (var review = claim(earlier.work(), List.of(), false)) {
                assertIncompleteRecord(review, published(review, PLACE_SUMMARY));
            }
        }
    }

    @FunctionalInterface
    private interface PairCheck {
        void check(ClaimedReview earlier, ClaimedReview review, long assignee, List<AdmittedResultDTO> pair);
    }

    private void twoPeople(List<PersonCopyIdentity> copies, PairCheck check) {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            var work = earlier.work();
            var scenario = work.reviewed();
            acceptsQuestions(scenario.workspace());
            mayHaveMentor(earlier);
            var member = data.member(earlier.workspaceId());
            linkGitHubUser(
                    member,
                    work.provider(),
                    "assignee",
                    ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE));
            long assignee = Objects.requireNonNull(member.getId());
            mayHaveMentor(earlier.workspaceId(), assignee);
            var practice = assigneePractice(earlier);
            // The first pull request supplies the second occurrence each card needs.
            admitPair(earlier, practice, assignee);
            var repository = repositories
                    .findByNameWithOwnerAndProviderId(work.repository(), gitHub())
                    .orElseThrow();
            var parent = items.findById(Objects.requireNonNull(scenario.item().getParentId()))
                    .orElseThrow();
            var author = users.findByNativeIdAndProviderId(work.authorNativeId(), gitHub())
                    .orElseThrow();
            try (var review = claimPull(
                    scenario, repository, parent, author, work.authorNativeId(), work.provider(), 18, copies, false)) {
                var pair = admitPair(review, practice, assignee);
                check.check(earlier, review, assignee, pair);
            }
        }
    }

    private Practice assigneePractice(ClaimedReview earlier) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                earlier.workspaceId(),
                "track-recovery",
                earlier.item().kind(),
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), AboutRole.ASSIGNEE),
                null,
                1,
                earlier.developerId()));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                earlier.workspaceId(),
                practice.getId());
        return practice;
    }

    @Test
    void shouldComposeBothRolesOfOnePersonInOneConversation() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            acceptsQuestions(review.work().reviewed().workspace());
            mayHaveMentor(review);
            var pair = admitPair(review, assigneePractice(review), review.developerId());
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var session = (CompositionSessions.Session) sessions()
                    .next(
                            job,
                            review.identity(),
                            Set.of(FeedbackDestination.ON_WORK, FeedbackDestination.PRACTICE_PAGE))
                    .orElseThrow();
            assertThat(session.scope()).isNull();
            assertThat(session.destination()).isEqualTo(FeedbackDestination.CONVERSATION);
            for (var row : pair)
                assertThat(session.input()).contains(row.resultId().toString());
        }
    }

    @Test
    void shouldGiveTheAuthorAndAssigneeOnlyTheirOwnCardAndConversationNote() {
        twoPeople(List.of(), (earlier, review, assignee, pair) -> {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            // Neither file identifies the person its earlier problems belong to.
            String problem = "An earlier export omitted the account balance";
            String index = "Earlier private advice for the export author";
            var retained = new TreeMap<>(continuation.retainedInputs(job));
            retained.put(
                    SandboxLayout.INPUTS_PREFIX + "history/problems.json",
                    mapper.writeValueAsBytes(List.of(Map.of("summary", problem))));
            retained.put("INDEX.md", index.getBytes(StandardCharsets.UTF_8));
            // Both people may read the captured work itself.
            retained.put("context/description.md", QUOTE.getBytes(StandardCharsets.UTF_8));
            var storedBasis = compositionBases
                    .findByWorkspaceIdAndJobId(review.workspaceId(), job.getId())
                    .orElseThrow();
            var staged = (ObjectNode) storedBasis.getPayload().path("files");
            retained.forEach(
                    (path, bytes) -> staged.put(path, Base64.getEncoder().encodeToString(bytes)));
            storedBasis.setBasisDigest(ReviewCompositionBasis.digest(retained));
            transactions.executeWithoutResult(status -> compositionBases.save(storedBasis));
            var sessions = sessions();
            var drafts = new EnumMap<FeedbackDestination, String>(FeedbackDestination.class);
            var transcript = context.getBean(ComposerTranscript.class);
            var fence = new AgentRunFence(job.getRunId(), review.workspaceId(), ReviewRunKind.epoch(job.getAttempt()));
            var erased = new PersonScope(assignee, List.of(), List.of());
            assertSelectedByResult(review, erased);
            assertSelectedByResult(review, new PersonScope(review.developerId(), List.of(), List.of()));
            var finished = new HashSet<String>();
            for (int i = 0; i < 4; i++) {
                var session = (CompositionSessions.Session)
                        sessions.next(job, review.identity(), Set.of(FeedbackDestination.ON_WORK), finished)
                                .orElseThrow();
                transcript.issued(fence, session);
                var key = Objects.requireNonNull(session.scope());
                assertThat(finished.add(key + "/" + session.destination())).isTrue();
                String prompt = session.input() + session.tools() + session.finish();
                var own = pair.stream()
                        .filter(row -> prompt.contains(row.resultId().toString()))
                        .toList();
                assertThat(own).hasSize(1);
                var row = own.getFirst();
                var other = pair.getFirst().equals(row) ? pair.getLast() : pair.getFirst();
                String words = Objects.requireNonNull(row.summary());
                assertThat(prompt)
                        .contains(QUOTE, words, row.practiceSlug())
                        .doesNotContain(
                                problem,
                                index,
                                other.practiceSlug(),
                                Objects.requireNonNull(other.summary()),
                                other.problems().getFirst().id().toString());
                var deadline = Instant.now().plusSeconds(60);
                var previous = drafts.get(session.destination());
                if (previous != null) {
                    var swapped = sessions.tool(
                            job, review.identity(), toolCall(session, "publish_package", draft(previous), deadline));
                    assertThat(swapped.published()).isFalse();
                    assertThat(swapped.text()).contains("Unknown draftId");
                }
                var checked = sessions.tool(
                        job,
                        review.identity(),
                        toolCall(session, "check_package", privateDraft(session.destination(), row, words), deadline));
                assertThat(checked.text()).contains("draftId");
                var draftId = mapper.readTree(checked.text()).path("draftId").asString();
                drafts.put(session.destination(), draftId);
                var published = sessions.tool(
                        job, review.identity(), toolCall(session, "publish_package", draft(draftId), deadline));
                assertThat(published.published()).as(published.text()).isTrue();
            }
            for (var row : pair) {
                long person = row.practiceSlug().equals(review.practiceSlug()) ? review.developerId() : assignee;
                var other = pair.getFirst().equals(row) ? pair.getLast() : pair.getFirst();
                var stored = jdbc.queryForList("""
                            SELECT f.destination, f.body, f.composition::text AS proof, f.state,
                                   bool_and(r.person_account_id = f.person_account_id) AS own,
                                   bool_or(r.id = ?) AS cited
                            FROM feedback f JOIN text_source b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id
                            JOIN result r ON r.id=b.result_id AND r.workspace_id=b.workspace_id
                            WHERE f.workspace_id=? AND f.review_id=? AND f.person_account_id=?
                            GROUP BY f.id
                            """, row.resultId(), review.workspaceId(), review.reviewId(), person);
                assertThat(stored)
                        .extracting(piece -> piece.get("destination"))
                        .containsExactlyInAnyOrder("PRACTICE_PAGE", "CONVERSATION");
                assertThat(stored).allSatisfy(piece -> {
                    assertThat(piece).containsEntry("own", true).containsEntry("cited", true);
                    assertThat(piece.get("state")).isIn("READY", "DELIVERED");
                    assertThat(piece.toString())
                            .contains(Objects.requireNonNull(row.summary()))
                            .doesNotContain(
                                    Objects.requireNonNull(other.summary()),
                                    other.resultId().toString());
                });
            }
            for (long person : List.of(review.developerId(), assignee)) {
                var scope = new PersonScope(person, List.of(), List.of());
                var store = feedbackStore();
                var exported = Objects.requireNonNull(
                        transactions.execute(status -> PersonDataBundles.records(store, store.select(scope), scope)));
                assertThat(exported)
                        .filteredOn(row -> row.has("body"))
                        .extracting(row -> row.path("id").asString())
                        .containsExactlyInAnyOrderElementsOf(privateRows(review, person).stream()
                                .map(piece -> piece.getId().toString())
                                .toList());
            }
            var store = agentStore("composer_transcript_part");
            var trace = agentStore("review_composition_basis");
            var parts = store.select(erased);
            var bases = trace.select(erased);
            assertThat(parts.rows()).isNotEmpty();
            assertThat(bases.rows()).isNotEmpty();
            transactions.executeWithoutResult(status -> {
                trace.erase(bases, erased);
                store.erase(parts, erased);
            });
            assertThat(store.select(erased).rows()).isEmpty();
            assertThat(trace.select(erased).rows()).isEmpty();
            eraseFeedback(erased);
            assertThat(privateRows(review, review.developerId())).hasSize(2);
            assertThat(privateRows(review, assignee)).isEmpty();
        });
    }

    private PersonDataContributor agentStore(String name) {
        return context.getBean(AgentPersonDataCatalog.class).contributors().stream()
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private void assertSelectedByResult(ClaimedReview review, PersonScope person) {
        assertThat(agentStore("review_job").select(person).rows())
                .anySatisfy(row -> assertThat(row.columns())
                        .containsEntry("id", review.identity().jobId().toString()));
    }

    private PersonDataContributor feedbackStore() {
        return practicesStore("feedback");
    }

    private PersonDataContributor practicesStore(String name) {
        return context.getBean(PracticesPersonDataCatalog.class).contributors().stream()
                .filter(candidate -> candidate.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** As an erasure request does: it selects first, and the copies go before their feedback. */
    private void eraseFeedback(PersonScope person) {
        var copyStore = practicesStore("feedback_copy");
        var store = feedbackStore();
        var selectedCopies = copyStore.select(person);
        var selection = store.select(person);
        transactions.executeWithoutResult(status -> copyStore.erase(selectedCopies, person));
        transactions.executeWithoutResult(status -> store.erase(selection, person));
    }

    private List<Feedback> privateRows(ClaimedReview review, long person) {
        return feedback
                .findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(review.workspaceId(), review.reviewId())
                .stream()
                .filter(row -> row.getDestination() != FeedbackDestination.ON_WORK && row.getDeveloperId() == person)
                .toList();
    }

    @Test
    void shouldSettleOpenFeedbackOfTheOtherPersonWhenErasureCancelsTheJob() {
        twoPeople(List.of(), (earlier, review, assignee, pair) -> {
            var erased = new PersonScope(assignee, List.of(), List.of());
            var store = agentStore("review_job");
            var selected = store.select(erased);
            store.prepareErasure(selected, erased);
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    """
                    SELECT state || '/' || reason FROM review_feedback WHERE workspace_id=? AND review_id=?
                    AND audience='PERSON' AND account_id=?
                    """, String.class, review.workspaceId(), review.reviewId(), review.developerId()))
                    .isEqualTo("SILENT/NO_FEEDBACK");
        });
    }

    @Test
    void shouldCloseOnlyTheAnsweredPersonsFeedbackWithoutASession() {
        twoPeople(List.of(), (earlier, review, assignee, pair) -> {
            var author = pair.stream()
                    .filter(row -> "The export loses the failure cause".equals(row.summary()))
                    .findFirst()
                    .orElseThrow();
            UUID prior = earlierFeedback(
                    review, author.resultId(), author.problems().getFirst().id());
            answer(review, prior, FeedbackResolution.DISAGREE, Instant.now().minusSeconds(1));
            review.inputs().close();
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            composeRun(sealed);
            var job = claimCompositionAgain(sealed);
            try (var restored = continuation.restore(job)) {
                assertThat(restored.retained()).isNotNull();
                var sessions = sessions();
                var stops = new HashMap<String, CompositionStop>();
                var finished = Set.of(FeedbackDestination.ON_WORK);
                for (int i = 0; i < 2; i++) {
                    var session =
                            (CompositionSessions.Session) sessions.next(job, identity(job), finished, stops.keySet())
                                    .orElseThrow();
                    assertThat(session.input()).contains("The recovery plan lacks a retry check");
                    stops.put(
                            Objects.requireNonNull(session.scope()) + "/" + session.destination(),
                            CompositionStop.STEP_LIMIT);
                }
                assertThat(sessions.next(job, identity(job), finished, stops.keySet()))
                        .isEmpty();
                assertThat(closing().close(job, identity(job), Map.of(), stops)).isNull();
                assertThat(privateRows(review, review.developerId()))
                        .extracting(Feedback::getStopReason)
                        .containsExactly(FeedbackStopReason.NOTHING_NEW, FeedbackStopReason.NOTHING_NEW);
                assertThat(privateRows(review, assignee))
                        .extracting(Feedback::getStopReason)
                        .containsExactly(FeedbackStopReason.STEP_LIMIT, FeedbackStopReason.STEP_LIMIT);
            }
        });
    }

    @Test
    void shouldKeepOnePersonsLimitSeparateFromTheOtherPersonsRetry() {
        twoPeople(List.of(), (earlier, review, assignee, pair) -> {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var scopes = compositionAdmissions.privateScopes(job);
            assertThat(scopes).hasSize(2);
            var first = scopes.getFirst();
            var second = scopes.getLast();
            var stops = Map.of(
                    first + "/PRACTICE_PAGE",
                    CompositionStop.STEP_LIMIT,
                    first + "/CONVERSATION",
                    CompositionStop.STEP_LIMIT,
                    second + "/PRACTICE_PAGE",
                    CompositionStop.PROVIDER,
                    second + "/CONVERSATION",
                    CompositionStop.PROVIDER);
            assertThat(closing()
                            .close(
                                    job,
                                    review.identity(),
                                    Map.of(FeedbackDestination.ON_WORK, CompositionStop.NO_DECISION),
                                    stops))
                    .isEqualTo(CompositionStop.PROVIDER);
            var retry = (CompositionSessions.Session) sessions()
                    .next(job, review.identity(), Set.of(FeedbackDestination.ON_WORK), Set.of())
                    .orElseThrow();
            assertThat(retry.scope()).isEqualTo(second);
            var waiting =
                    retry.input().contains("The export loses the failure cause") ? review.developerId() : assignee;
            assertThat(privateRows(review, waiting)).isEmpty();
            assertThat(privateRows(review, waiting == assignee ? review.developerId() : assignee))
                    .extracting(Feedback::getStopReason)
                    .containsExactly(FeedbackStopReason.STEP_LIMIT, FeedbackStopReason.STEP_LIMIT);
        });
    }

    @Test
    void shouldWithholdForBothPeopleBeforeAnySessionStarts() {
        twoPeople(List.of(), (earlier, review, assignee, pair) -> {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(closing().withholdOpen(job, review.identity(), CompositionStop.NO_AI))
                    .isNull();
            for (var row : pair) {
                long person = row.practiceSlug().equals(review.practiceSlug()) ? review.developerId() : assignee;
                var pieces = privateRows(review, person);
                assertThat(pieces)
                        .extracting(Feedback::getDestination)
                        .containsExactlyInAnyOrder(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);
                assertThat(pieces).allSatisfy(piece -> {
                    assertThat(piece.getState()).isEqualTo(FeedbackState.WITHHELD);
                    assertThat(piece.getStopReason()).isEqualTo(FeedbackStopReason.NO_AI);
                    assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                                    review.workspaceId(), piece.getId()))
                            .extracting(TextSource::getResultId)
                            .contains(row.resultId())
                            .doesNotContain(
                                    (pair.getFirst().equals(row) ? pair.getLast() : pair.getFirst()).resultId());
                });
            }
        });
    }

    @Test
    void shouldKeepOnlyThePieceWhoseSessionDidNotReadTheErasedPersonsWords() {
        var writer = new PersonCopyIdentity("GITHUB", "https://github.com", "9001", null);
        var earlierWriter = new PersonCopyIdentity("GITHUB", "https://github.com", "9002", null);
        twoPeople(List.of(writer), (earlier, review, assignee, pair) -> {
            // The same person has a note from another job, before the assignee contributed to the work.
            for (var current : List.of(earlier, review)) {
                var job = jobs.findById(current.identity().jobId()).orElseThrow();
                var admitted = compositionAdmissions.admittedResponse(job).admitted();
                if (current.equals(review)) {
                    var note = privateRows(earlier, earlier.developerId()).getFirst();
                    addEarlierWriter(earlier, note.getId(), earlierWriter);
                    var author = pair.stream()
                            .filter(row -> row.practiceSlug().equals(review.practiceSlug()))
                            .findFirst()
                            .orElseThrow();
                    var history = compositionAdmissions.publicFeedbackHistory(review.identity());
                    compositionAdmissions.publishPackage(
                            review.identity(), composition(author, PLACE_SUMMARY, history.publicationContext()));
                    assertThat(compositionAdmissions.preparedReview(job)).isPresent();
                }
                var sessions = sessions();
                var done = new HashSet<String>();
                for (int i = 0; i < 4; i++) {
                    var next = sessions.next(job, current.identity(), Set.of(FeedbackDestination.ON_WORK), done);
                    if (next.isEmpty()) break;
                    var session = (CompositionSessions.Session) next.orElseThrow();
                    done.add(session.scope() + "/" + session.destination());
                    var row = admitted.stream()
                            .filter(result ->
                                    session.input().contains(result.resultId().toString()))
                            .findFirst()
                            .orElseThrow();
                    boolean author = row.practiceSlug().equals(current.practiceSlug());
                    String words;
                    if (current.equals(earlier)) {
                        if (!author || session.destination() != FeedbackDestination.CONVERSATION) continue;
                        words = SUMMARY;
                    } else if (author) {
                        if (session.destination() != FeedbackDestination.PRACTICE_PAGE) continue;
                        assertThat(session.input()).contains(PLACE_SUMMARY);
                        words = Objects.requireNonNull(row.summary());
                    } else {
                        assertThat(session.input()).doesNotContain(PLACE_SUMMARY, SUMMARY);
                        var sources = Objects.requireNonNull(
                                toolTrace.sources(current.identity(), session.destination(), session.scope()));
                        assertThat(sources.feedback())
                                .doesNotContain(
                                        compositionAdmissions
                                                .preparedReview(job)
                                                .orElseThrow()
                                                .id(),
                                        privateRows(earlier, earlier.developerId())
                                                .getFirst()
                                                .getId());
                        words = Objects.requireNonNull(row.summary());
                    }
                    var deadline = Instant.now().plusSeconds(60);
                    var check = sessions.tool(
                            job,
                            current.identity(),
                            toolCall(
                                    session,
                                    "check_package",
                                    privateDraft(session.destination(), row, words),
                                    deadline));
                    assertThat(check.text()).contains("draftId");
                    var id = mapper.readTree(check.text()).path("draftId").asString();
                    assertThat(sessions.tool(
                                            job,
                                            current.identity(),
                                            toolCall(session, "publish_package", draft(id), deadline))
                                    .published())
                            .isTrue();
                    if (current.equals(earlier)) break;
                }
                assertThat(privateRows(current, current.developerId())).hasSize(1);
            }
            var piece = privateRows(review, review.developerId()).getFirst();
            assertThat(copiedIdentities
                            .recorded(review.workspaceId(), List.of(piece.getId()))
                            .get(piece.getId()))
                    .contains(writer);
            // The author's earlier feedback reached the job receipt, but neither assignee session read it.
            assertThat(custody.find(
                                    review.workspaceId(),
                                    List.of(review.identity().jobId()))
                            .copiedIdentities())
                    .extracting(PersonCopyIdentity::subject)
                    .contains(earlierWriter.subject());
            assertThat(privateRows(review, assignee)).hasSize(2).allSatisfy(row -> {
                assertThat(row.isCopiedIdentitiesRecorded()).isTrue();
                assertThat(copiedIdentities
                                .recorded(review.workspaceId(), List.of(row.getId()))
                                .get(row.getId()))
                        .contains(writer)
                        .doesNotContain(earlierWriter);
            });
            // An erasure refuses while the comment is still on its way to the work.
            ActionTestSupport.drain(executor, jdbc);
            eraseFeedback(new PersonScope(
                    assignee, List.of(new PersonIdentity(gitHub(), writer.subject(), null)), List.of()));
            assertThat(privateRows(review, review.developerId())).isEmpty();
            assertThat(privateRows(earlier, earlier.developerId())).hasSize(1);
        });
    }

    private List<AdmittedResultDTO> admitPair(ClaimedReview review, Practice practice, long assignee) {
        var pending = review.pending();
        admissions.assigned(
                new ReviewAdmissionData.Pending(pending.scenario(), pending.review(), pending.jobId(), assignee),
                practice);
        // The capture read the same sources for both practices. A result without them never becomes private feedback.
        jdbc.update("""
                UPDATE review_practice added SET capture_decision=own.capture_decision FROM review_practice own
                WHERE own.workspace_id=added.workspace_id AND own.review_id=added.review_id AND own.practice_id=?
                AND added.workspace_id=? AND added.review_id=? AND added.practice_id=?
                """, review.practiceId(), review.workspaceId(), review.reviewId(), practice.getId());
        var author =
                request(review, "The export loses the failure cause").results().getFirst();
        var other = request(review, "The recovery plan lacks a retry check")
                .results()
                .getFirst();
        var response = admitStaged(
                review.identity(),
                new AdmissionRequestDTO(
                        3,
                        review.reviewId(),
                        review.identity().jobId(),
                        review.identity().attempt(),
                        List.of(
                                author,
                                new SubmittedResultDTO(
                                        practice.getSlug(),
                                        other.itemId(),
                                        other.itemVersion(),
                                        other.candidate(),
                                        other.readReceipts(),
                                        null)),
                        List.of(),
                        null));
        assertThat(response.admitted())
                .as("Expected both practices to be admitted. Withheld practices: %s", response.withheld())
                .hasSize(2);
        return response.admitted();
    }

    private JsonNode privateDraft(FeedbackDestination destination, AdmittedResultDTO row, String words) {
        var draft = mapper.createObjectNode();
        var piece = draft.putArray("feedback")
                .addObject()
                .put("destination", destination.name())
                .put("practiceSlug", row.practiceSlug())
                .put("action", "NEW")
                .put("title", words);
        piece.putArray("basedOn").add(row.resultId().toString());
        if (destination == FeedbackDestination.PRACTICE_PAGE)
            piece.put("body", words + ". This makes a failed export hard to diagnose.")
                    .put("nextStep", "Check the failure path before the next release.");
        else
            piece.putObject("notes")
                    .put("situation", words)
                    .put("capability", "Explain how a failed export recovers.")
                    .put("evidenceSummary", words)
                    .put("inConversationLearning", "The developer identifies where an export failure becomes visible.");
        return draft;
    }

    /**
     * Intended (#6506): nothing proves which private history the review's own composer read, so its private feedback
     * gets an incomplete record with the people whom its jobs' receipts name, and an erasure decides it by these rows.
     */
    @Test
    void shouldRecordThePeopleOfItsJobsOnThePrivateFeedbackOfTheReviewsOwnComposer() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            acceptsQuestions(review.work().reviewed().workspace());
            // A note waits only for a person whom Hephaestus can answer.
            mayHaveMentor(review);
            var response = admitStaged(review.identity(), request(review));
            var result = response.admitted().getFirst();
            var support = List.of(new FeedbackCompositionTrace.Support(
                    result.resultId(), result.problems().getFirst().id()));
            var conversation = new ComposedFeedback(
                    FeedbackDestination.CONVERSATION,
                    List.of(result.resultId()),
                    SUMMARY,
                    List.of(),
                    null,
                    new FeedbackCompositionTrace(
                            List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.CHAT_TURN, 0, support)),
                            List.of(),
                            null,
                            result.resultId()),
                    null);

            var prepared = compositionAdmissions.publishPackage(
                    review.identity(),
                    new FeedbackPackage(List.of(result.resultId()), List.of(conversation), false, null, null, null));

            assertIncompleteRecord(review, prepared.pieces().getFirst().feedbackId());
        }
    }

    /** A conversation model for the workspace: without one, no conversation feedback is admitted. */
    private void acceptsQuestions(Workspace workspace) {
        var slug = "conversation-" + UUID.randomUUID();
        var connection = context.getBean(LlmConnectionRepository.class).save(LlmCatalogTestFixtures.connection(slug));
        var model = context.getBean(LlmModelRepository.class)
                .save(LlmCatalogTestFixtures.cloudModel(connection, slug, "contract-model"));
        context.getBean(WorkspaceModelAssignmentRepository.class)
                .saveAndFlush(LlmCatalogTestFixtures.conversationBinding(workspace, model));
    }

    /** The record is not complete, and it names people whom the receipts of the feedback's jobs name. */
    private void assertIncompleteRecord(ClaimedReview review, UUID feedbackId) {
        long workspaceId = review.workspaceId();
        assertThat(feedback.findById(feedbackId).orElseThrow().isCopiedIdentitiesRecorded())
                .isFalse();
        List<UUID> jobs = jdbc
                .queryForList(
                        "SELECT DISTINCT m.job_id FROM review_item m WHERE m.workspace_id = ? AND m.job_id IS NOT NULL"
                                + " AND (m.review_id = ? OR m.result_id IN (SELECT b.result_id FROM text_source b"
                                + " WHERE b.workspace_id = ? AND b.feedback_id = ?))",
                        UUID.class,
                        workspaceId,
                        review.reviewId(),
                        workspaceId,
                        feedbackId)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
        // Feedback says of nobody whether they made a change: its results do. A receipt can gain people after the
        // feedback was recorded, never lose them while the job is kept.
        assertThat(copiedIdentities.recorded(workspaceId, List.of(feedbackId)).get(feedbackId))
                .isNotEmpty()
                .isSubsetOf(custody.find(workspaceId, jobs).copiedIdentities().stream()
                        .map(person -> person.withMadeChange(null))
                        .toList());
    }

    private UUID published(ClaimedReview review, String summary) {
        var response = admitStaged(review.identity(), request(review));
        var context =
                compositionAdmissions.publicFeedbackHistory(review.identity()).publicationContext();
        return compositionAdmissions
                .publishPackage(review.identity(), composition(response, summary, context))
                .pieces()
                .getFirst()
                .feedbackId();
    }

    /** The piece's summary was posted on the work, so its words are public history. */
    private void deliveredOnTheWork(long workspaceId, UUID feedbackId) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'POSTED', write_started_at = now(), posted_at = now(),"
                                + " external_ref = 'PRR_earlier' WHERE workspace_id = ? AND copy_id = ?",
                        workspaceId,
                        FeedbackIds.copy(feedbackId, FeedbackCopyKind.SUMMARY, 0));
        jdbc.update(
                "UPDATE feedback SET state = 'DELIVERED', delivered_at = now() WHERE workspace_id = ? AND id = ?",
                workspaceId,
                feedbackId);
    }

    /** The piece's summary was posted on the work and read back there unchanged, so a later review can correct it. */
    private void readBackOnTheWork(long workspaceId, UUID feedbackId) {
        deliveredOnTheWork(workspaceId, feedbackId);
        var read = new CopyReadback(
                FeedbackIds.copy(feedbackId, FeedbackCopyKind.SUMMARY, 0),
                CopyReadback.Status.FOUND,
                SUMMARY,
                SUMMARY,
                null,
                false,
                false);
        jdbc.update(
                "UPDATE feedback SET composition = composition || jsonb_build_object('readback', ?::jsonb)"
                        + " WHERE workspace_id = ? AND id = ?",
                mapper.writeValueAsString(List.of(read)),
                workspaceId,
                feedbackId);
    }

    /** The review's package, as a correction of the comment {@code target}. */
    private FeedbackPackage correction(ClaimedReview review, UUID target) {
        var response = admitStaged(review.identity(), request(review));
        var context =
                compositionAdmissions.publicFeedbackHistory(review.identity()).publicationContext();
        var composed = composition(response, PLACE_SUMMARY, context);
        return new FeedbackPackage(composed.basisResultIds(), composed.composition(), true, context, target, null);
    }

    @Test
    void shouldPinTheReviewsWriterWithoutAnInboxEvent() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            seal(review);
            assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
            assertThat(mentorEvents(review)).isEmpty();
        }
    }

    private List<Map<String, @Nullable Object>> onWorkFeedback(ClaimedReview review) {
        return jdbc.queryForList(
                "SELECT id FROM feedback WHERE workspace_id=? AND review_id=? AND destination='ON_WORK'",
                review.workspaceId(),
                review.reviewId());
    }

    @Test
    void shouldKeepTheLegacyPinOfAReviewThatAServerBeforeThePinWrote() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            // Such a server omits the column, so the review takes its default.
            jdbc.update(
                    "UPDATE review SET feedback_producer=DEFAULT WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.reviewId());
            seal(review);
            assertThat(producer(review)).containsExactly("LEGACY", "INHERITED", "LEGACY");
            assertThat(mentorEvents(review)).isEmpty();
        }
    }

    @Test
    void shouldKeepTheFirstSealsProducerForALaterJobAlsoAfterTheFirstJobIsGone() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            seal(review);
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            var snapshot = assignments.review(sealed);
            var later = new ReviewJob();
            later.setId(UUID.randomUUID());
            later.setReviewId(review.reviewId());
            later.setWorkspaceId(review.workspaceId());

            FeedbackProducerSelection.Choice inherited = transactions.execute(status ->
                    producerSelection.choose(later, snapshot, "b".repeat(64), FeedbackProducerSelection.TeamHold.NONE));
            assertThat(inherited)
                    .isEqualTo(new FeedbackProducerSelection.Choice(
                            FeedbackProducer.LEGACY, FeedbackProducerReason.INHERITED));
            transactions.executeWithoutResult(status -> {
                assertThat(jdbc.update(
                                "DELETE FROM review_job WHERE workspace_id=? AND id=?",
                                review.workspaceId(),
                                review.identity().jobId()))
                        .isOne();
                assertThat(producerSelection.choose(
                                later, snapshot, "b".repeat(64), FeedbackProducerSelection.TeamHold.NONE))
                        .as("the first job was pruned")
                        .isEqualTo(new FeedbackProducerSelection.Choice(
                                FeedbackProducer.LEGACY, FeedbackProducerReason.INHERITED));
                status.setRollbackOnly();
            });
        }
    }

    /** An author who may have a mentor, and a staged review that no seal pinned yet, as a producer-aware server writes. */
    private void unpinnedAndStaged(ClaimedReview review) {
        mayHaveMentor(review);
        jdbc.update(
                "UPDATE review SET feedback_producer=NULL WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                review.reviewId());
        admission.stage(review.identity(), request(review));
    }

    private void seal(ClaimedReview review) {
        compositionAdmissions.admit(
                review.identity(),
                new SealResultsRequestDTO(
                        3, review.reviewId(), review.identity().jobId(), 0),
                () -> {});
    }

    /** The job's producer and reason, then the review's pin. */
    private List<@Nullable String> producer(ClaimedReview review) {
        var job = jdbc.queryForMap(
                "SELECT feedback_producer, feedback_producer_reason FROM review_job WHERE id=?",
                review.identity().jobId());
        var pin = jdbc.queryForObject(
                "SELECT feedback_producer FROM review WHERE workspace_id=? AND id=?",
                String.class,
                review.workspaceId(),
                review.reviewId());
        return Arrays.asList((String) job.get("feedback_producer"), (String) job.get("feedback_producer_reason"), pin);
    }

    /** An active, visible member who chose Cloud and keeps practice feedback delivery on. */
    private void mayHaveMentor(ClaimedReview review) {
        mayHaveMentor(review.workspaceId(), review.developerId());
    }

    private void mayHaveMentor(long workspace, long person) {
        jdbc.update(
                "UPDATE account SET status='ACTIVE', ai_choice='CLOUD', ai_choice_at=now(), feedback_delivery_enabled=true"
                        + " WHERE id=?",
                person);
        jdbc.update(
                "UPDATE membership SET hidden=false, left_at=NULL WHERE workspace_id=? AND account_id=?",
                workspace,
                person);
    }

    /** The review's mailbox events, read as their author: row-level security hides them from everyone else. */
    private List<Map<String, @Nullable Object>> mentorEvents(ClaimedReview review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(review.developerId());
            return jdbc.queryForList(
                    "SELECT * FROM mentor_event WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        }));
    }

    @Test
    void shouldWithholdARevokedCopyAndNeverRestoreItsCompositionInputs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var retained = stagingStore
                    .staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId())
                    .getFirst();
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='ERASED',payload='{}'::jsonb WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    UUID.fromString(retained.evidence().path("copyId").asString()));
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(resultIds(review)).isEmpty();
            assertThat(stagingStore.staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.candidate()).isNull();
                        assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE");
                        assertThat(value.evidence().isEmpty()).isTrue();
                    });
            assertThat(compositionBases.findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldClearStagingWithItsCancellationCauseAtTerminalSettlement() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC);
                var logs = new LogCapture("de.tum.cit.aet.hephaestus.reviews.review.ReviewOutcomeMeters")) {
            Map<Meter.Id, Double> endedBefore = meters.find(PracticeMetrics.REVIEW_ENDED).counters().stream()
                    .collect(Collectors.toMap(Counter::getId, Counter::count));
            double withheldBefore = count(
                    PracticeMetrics.REVIEW_ITEMS_ENDED, "kind", "item", "state", "withheld", "reason", "cancelled");
            admission.stage(review.identity(), request(review));
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='CANCELLED',started_at=NULL,completed_at=now(),cancellation_reason='CANCELLED_BY_REQUESTER' WHERE id=?",
                    review.identity().jobId());
            await().untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                                review.workspaceId(),
                                review.reviewId(),
                                review.practiceId(),
                                review.item().itemId()))
                        .hasValueSatisfying(value -> {
                            assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                            assertThat(value.getReason()).isEqualTo("CANCELLED");
                            assertThat(value.getStagedAttempt()).isNull();
                        });
            });
            assertThat(jdbc.queryForObject(
                            "SELECT staged_payload IS NULL FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                            Boolean.class,
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .isTrue();
            assertThat(resultIds(review)).isEmpty();
            var ended = jdbc.queryForMap(
                    "SELECT lower(status) AS status,lower(stop_reason) AS reason FROM review WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.reviewId());
            // The counter is global: another review's composition may end while this test runs (its release resumes a
            // waiting repair after commit). The log below proves that this review ends once.
            assertThat(meters.find(PracticeMetrics.REVIEW_ENDED).counters().stream()
                            .filter(counter -> String.valueOf(ended.get("status"))
                                            .equals(counter.getId().getTag("status"))
                                    && String.valueOf(ended.get("reason"))
                                            .equals(counter.getId().getTag("reason")))
                            .map(counter -> counter.count() - endedBefore.getOrDefault(counter.getId(), 0.0))
                            .filter(delta -> delta != 0.0))
                    .as("the review ends with its own status and stop reason")
                    .containsExactly(1.0);
            assertThat(logs.events("practice_review.ended"))
                    .filteredOn(fields -> review.reviewId().toString().equals(fields.get("review.id")))
                    .singleElement()
                    .satisfies(fields -> {
                        assertThat(fields).containsEntry("review.status", String.valueOf(ended.get("status")));
                        assertThat(fields).containsEntry("review.reason", String.valueOf(ended.get("reason")));
                    });
            assertThat(count(
                            PracticeMetrics.REVIEW_ITEMS_ENDED,
                            "kind",
                            "item",
                            "state",
                            "withheld",
                            "reason",
                            "cancelled"))
                    .isEqualTo(withheldBefore + 1);
        }
    }

    private long firstDeliveries() {
        return meters.find(FeedbackMetrics.REVIEW_FIRST_DELIVERY).timers().stream()
                .mapToLong(Timer::count)
                .sum();
    }

    private double recorded() {
        return meters.find(PracticeMetrics.RESULT_RECORDED).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private double count(String name, String... tags) {
        var counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldDiscardExpiredCitationsWhileRunningAndKeepItsRefusalForTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update(
                    "UPDATE review_item SET staged_payload=jsonb_set(staged_payload,'{evidence,expiresAt}',to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            stagingStore.discardUnusable(Instant.now(), 1000);
            assertThat(stagingStore.staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.candidate()).isNull();
                        assertThat(value.evidence().isEmpty()).isTrue();
                        assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE");
                    });
            var sealed = compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            assertThat(sealed.admitted()).isEmpty();
            assertThat(sealed.withheld())
                    .singleElement()
                    .satisfies(value -> assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE"));
        }
    }

    /** The job keeps its captured work while it waits, and that does not keep a finished practice's own citations. */
    @Test
    void shouldKeepTheRefusalOfExpiredCitationsWhenTheirJobWaitedForItsNextAttempt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            UUID jobId = review.identity().jobId();
            RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='QUEUED' WHERE id=?", jobId);
            jdbc.update(
                    "UPDATE review_item SET staged_payload=jsonb_set(staged_payload,'{evidence,expiresAt}',to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='RUNNING' WHERE id=?", jobId);
            var next = jobs.findById(jobId).orElseThrow();
            assertThat(next.getAttempt()).isEqualTo(1);

            assertThat(admission.sealIfComplete(new ResultAdmissionService.AdmissionIdentity(
                            jobId, review.workspaceId(), next.getAttempt(), next.getRunId())))
                    .isTrue();

            assertThat(resultIds(review)).isEmpty();
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), jobId))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.candidate()).isNull();
                        assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE");
                    });
        }
    }

    /** The recorded files of the review's job, by path and digest. */
    private List<String> capturedFiles(ClaimedReview review) {
        return jdbc.query(
                "SELECT copy_id || ' ' || path || ' ' || sha256 FROM review_attempt_input"
                        + " WHERE workspace_id=? AND job_id=? ORDER BY path",
                (row, number) -> Objects.requireNonNull(row.getString(1)),
                review.workspaceId(),
                review.identity().jobId());
    }

    /** One model call of the job's current attempt that ended with this measured usage. */
    private void measuredCall(ReviewJob job, long input, long output, long cacheRead, long cacheWrite) {
        jdbc.update("""
                INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type, source_type,
                    source_id, source_attempt, review_id, model_kind, input_tokens, output_tokens, cache_read_tokens,
                    cache_write_tokens, pricing_state, funding_source, cost_usd, usage_provenance,
                    measurement_verification, started_at, occurred_at)
                SELECT gen_random_uuid(), j.workspace_id, j.run_id, r.lease_epoch, 'ENDED', 'PRACTICE_REVIEW',
                    'REVIEW_JOB', j.id, r.lease_epoch - 1, j.review_id, 'CHAT', ?, ?, ?, ?, 'NO_CHARGE', 'INSTANCE', 0,
                    'PROXY', 'VERIFIED', now(), now()
                FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?
                """, input, output, cacheRead, cacheWrite, job.getId());
    }

    @Test
    void shouldBoundTheFinalStagedHandoffAndKeepItsMeasuredUsage() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            job.setExecutionStartedAt(Instant.now());
            jobs.saveAndFlush(job);
            measuredCall(job, 1, 0, 0, 0);
            int limit = agentRuns.capacity().reviewRetries();
            // Every retry is lost: losing the attempt after them leaves only the handoff that seals what it staged.
            for (int lost = 0; lost < limit; lost++) {
                reapLost(job);
                claimAgain(job);
            }
            reapLost(job);
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.spent(jdbc, jobs.findById(job.getId()).orElseThrow()))
                    .isEqualTo(limit + 1);
            var last = claimAgain(job);
            reapLost(last);
            assertThat(jobs.findById(last.getId()).orElseThrow().getStatus())
                    .as("the handoff was lost too: the retry limit fails the review")
                    .isEqualTo(ReviewJobStatus.FAILED);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM llm_usage_event WHERE workspace_id=? AND source_id=? AND source_attempt=?",
                            Integer.class,
                            review.workspaceId(),
                            job.getId(),
                            0))
                    .isOne();
            ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
            completion.tick();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(value -> {
                        assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(value.getReason()).isEqualTo("PREPARATION_FAILED");
                    });
        }
    }

    @Test
    void shouldRecheckTheDevelopersChoiceBetweenStagingAndSealing() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", review.developerId());
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(value -> {
                        assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(value.getReason()).isIn("ROLE_UNAVAILABLE", "COPY_AUTHORITY_UNAVAILABLE");
                    });
        }
    }

    @Test
    void shouldEndAStagedObservationWhenTheWorkMovesBeforeTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
            pull.setHeadRefOid("d".repeat(40));
            pullRequests.saveAndFlush(pull);
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.getEndedAt()).isNotNull();
                        assertThat(value.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
                    });
        }
    }

    @Test
    void shouldNotRecreateAnErasedMembershipDuringTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update(
                    "DELETE FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            assertThatThrownBy(() -> admission.sealIfComplete(review.identity()))
                    .isInstanceOf(JobPreparationException.class);
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseLateStagingAndSealingAfterTheAttemptLeaseExpires() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> admission.stage(review.identity(), request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThatThrownBy(() -> admission.sealIfComplete(review.identity()))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(resultIds(review)).isEmpty();
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), job.getId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldKeepCompletedStagingAndExactMeasuredSpendWhenTheWorkerIsLost() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            job.setExecutionStartedAt(Instant.now());
            jobs.saveAndFlush(job);
            measuredCall(job, 13, 7, 1200, 300);
            reapLost(job);
            var retry = jobs.findById(job.getId()).orElseThrow();
            assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, retry)).isEqualTo(1);
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), job.getId()))
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());
            assertThat(jdbc.queryForMap(
                            "SELECT call_state,input_tokens,output_tokens,cache_read_tokens,cache_write_tokens"
                                    + " FROM llm_usage_event WHERE workspace_id=? AND source_id=? AND source_attempt=0",
                            review.workspaceId(),
                            job.getId()))
                    .containsEntry("call_state", "ENDED")
                    .containsEntry("input_tokens", 13L)
                    .containsEntry("output_tokens", 7L)
                    .containsEntry("cache_read_tokens", 1200L)
                    .containsEntry("cache_write_tokens", 300L);
            assertThat(resultIds(review)).isEmpty();
        }
    }

    /**
     * A server process that holds an attempt with a staged practice, killed with no chance to clean up. While it renews
     * its lease, the server's lease check leaves the attempt alone; once it is dead, the lease runs out and the same
     * check gives the review a new attempt, with the staged practice kept. The in-process test above calls the
     * recovery itself; this one leaves it to the production sweep, on a lease that really expires.
     *
     * <p>The killed server leases for {@link #KILLED_SERVER_LEASE} instead of the production five minutes, so the lease ends
     * within the test; the sweep is the production one.
     */
    @Test
    @Timeout(value = 8, unit = TimeUnit.MINUTES)
    void shouldKeepStagedPracticesAndReclaimTheLeaseWhenTheServerProcessIsKilled() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID jobId = review.identity().jobId();
            Path request = Files.createTempFile("lost-server-request", ".json");
            Files.write(request, mapper.writeValueAsBytes(request(review)));
            var database = PostgreSQLTestContainer.application();
            var builder = new ProcessBuilder(
                            Path.of(System.getProperty("java.home"), "bin", "java")
                                    .toString(),
                            // A second application context on a CI runner beside the test's own: bound its heap.
                            "-Xmx768m",
                            // The lost server must find the attempt folder that this test made, or it rebuilds one.
                            "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                            // It lives for seconds, too short for the optimizing compiler to pay off.
                            "-XX:TieredStopAtLevel=1",
                            "-cp",
                            System.getProperty("java.class.path"),
                            LostServer.class.getName(),
                            jobId.toString(),
                            Long.toString(review.workspaceId()),
                            review.identity().runId().toString(),
                            request.toString(),
                            Long.toString(KILLED_SERVER_LEASE.toSeconds()))
                    .redirectErrorStream(true);
            builder.environment().put("LOST_SERVER_JDBC_URL", database.jdbcUrl());
            builder.environment().put("LOST_SERVER_JDBC_USER", database.username());
            builder.environment().put("LOST_SERVER_JDBC_PASSWORD", database.password());
            Process lost = builder.start();
            try {
                // A reader thread drains the output, so the lost server never blocks on a full pipe and a stalled
                // server
                // fails the wait instead of hanging it.
                var lines = new LinkedBlockingQueue<String>();
                Thread.ofVirtual().start(() -> {
                    try (var output =
                            new BufferedReader(new InputStreamReader(lost.getInputStream(), StandardCharsets.UTF_8))) {
                        for (String line; (line = output.readLine()) != null; ) lines.add(line);
                    } catch (IOException ended) {
                        // The server was killed.
                    }
                });
                awaitLine(lines, LostServer.STAGED, Duration.ofMinutes(3));
                awaitLine(lines, LostServer.RENEWED, Duration.ofSeconds(30));
                Instant renewedOnce = leasedUntil(jobId);
                await("the server process renews its lease with the heartbeat's statement")
                        .atMost(Duration.ofSeconds(30))
                        .until(() -> leasedUntil(jobId).isAfter(renewedOnce));

                // Without more renewals this lease would run out, and the next sweep would take it. The attempt stays
                // the lost server's also in a sweep that starts one more lease after that.
                Instant outlived = leasedUntil(jobId).plus(KILLED_SERVER_LEASE).plusSeconds(1);
                boolean last = false;
                while (!last) {
                    // PostgreSQL's clock, as the lease and the sweep use it.
                    last = Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Instant.class))
                            .isAfter(outlived);
                    reaper.reap();
                    assertThat(lost.isAlive()).isTrue();
                    assertThat(jobs.findById(jobId).orElseThrow().getStatus())
                            .as("the attempt of a server that renews its lease")
                            .isEqualTo(ReviewJobStatus.RUNNING);
                    Thread.sleep(1000); // NOPMD - renews across real time
                }
            } finally {
                lost.destroyForcibly();
                assertThat(lost.waitFor(30, TimeUnit.SECONDS)).isTrue();
                Files.deleteIfExists(request);
            }

            var orphan = jobs.findById(jobId).orElseThrow();
            assertThat(orphan.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            assertThat(RuntimeJobTestData.runState(jdbc, orphan))
                    .as("nothing in the killed process released its lease")
                    .isEqualTo("LEASED");
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), jobId))
                    .as("the practice the lost server staged before it died")
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());

            Instant deadline = Instant.now().plus(KILLED_SERVER_LEASE).plusSeconds(30);
            while (jobs.findById(jobId).orElseThrow().getStatus() == ReviewJobStatus.RUNNING
                    && Instant.now().isBefore(deadline)) {
                reaper.reap();
                Thread.sleep(1000); // NOPMD - renews across real time
            }

            var retry = jobs.findById(jobId).orElseThrow();
            assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, retry)).isEqualTo(1);
            assertThat(RuntimeJobTestData.runState(jdbc, retry)).isEqualTo("QUEUED");
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), jobId))
                    .as("the next attempt starts with the practice already staged")
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());
            assertThat(resultIds(review)).isEmpty();
        }
    }

    private Instant leasedUntil(UUID jobId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.leased_until FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?",
                Instant.class,
                jobId));
    }

    /** The attempt's holder stopped renewing its run, and the reaper takes it back. */
    private void reapLost(ReviewJob job) {
        RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
        reaper.reap();
    }

    /** Claims the requeued job again, as the next claim of its run does. */
    private ReviewJob claimAgain(ReviewJob job) {
        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        ReviewJobFixtures.withStatus(queued, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(transactions, jdbc, jobs, queued);
    }

    private ReviewJob claimCompositionAgain(ReviewJob job) {
        return Objects.requireNonNull(transactions.execute(status -> {
            assertThat(reviewStart.compose(job.getWorkspaceId(), job.getReviewId()))
                    .isTrue();
            return claimAgain(job);
        }));
    }

    /** Takes the lost server's output lines until one holds {@code marker}; fails on its failure line or the deadline. */
    private static void awaitLine(BlockingQueue<String> lines, String marker, Duration within)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(within);
        while (Instant.now().isBefore(deadline)) {
            String line = lines.poll(1, TimeUnit.SECONDS);
            if (line == null) continue;
            if (line.contains(marker)) return;
            if (line.startsWith(LostServer.FAILED)) throw new AssertionError(line);
        }
        throw new AssertionError("The lost server process did not print " + marker + " within " + within);
    }

    /**
     * A server process with agent jobs on, on the test's database, without a cluster. It stages one practice for the
     * claimed attempt through its admission service, then renews the attempt's lease with the heartbeat's statement until
     * it is killed. It does not run the review: no sandbox starts. The test profile keeps its schedules and startup sync
     * off, so the test's own server does all the recovery.
     */
    public static final class LostServer {
        static final String STAGED = "LOST-SERVER STAGED";
        static final String RENEWED = "LOST-SERVER RENEWED";
        static final String FAILED = "LOST-SERVER FAILED";

        public static void main(String[] args) throws Exception {
            UUID jobId = UUID.fromString(args[0]);
            long workspaceId = Long.parseLong(args[1]);
            UUID runId = UUID.fromString(args[2]);
            byte[] request = Files.readAllBytes(Path.of(args[3]));
            long leaseSeconds = Long.parseLong(args[4]);
            var configuration = BootstrapUtils.resolveTestContextBootstrapper(AgentRuntimeWithoutCluster.class)
                    .buildMergedContextConfiguration();
            new WebApplicationContextRunner()
                    .withInitializer(application -> {
                        var conversion = new ApplicationConversionService();
                        application.getEnvironment().setConversionService(conversion);
                        application.getBeanFactory().setConversionService(conversion);
                        // The child stages one result and renews its lease. It never serves a request.
                        application.addBeanFactoryPostProcessor(new LazyInitializationBeanFactoryPostProcessor());
                    })
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withInitializer(application -> configuration
                            .getContextCustomizers()
                            .forEach(customizer -> customizer.customizeContext(application, configuration)))
                    .withUserConfiguration(Application.class)
                    .withPropertyValues(
                            "spring.profiles.active=test",
                            "spring.config.import=classpath:application-test.yml",
                            "spring.data.jpa.repositories.bootstrap-mode=lazy",
                            "spring.liquibase.enabled=false",
                            "spring.datasource.url=" + System.getenv("LOST_SERVER_JDBC_URL"),
                            "spring.datasource.username=" + System.getenv("LOST_SERVER_JDBC_USER"),
                            "spring.datasource.password=" + System.getenv("LOST_SERVER_JDBC_PASSWORD"),
                            "spring.datasource.hikari.maximum-pool-size=4",
                            "hephaestus.runtime.server.enabled=true",
                            "hephaestus.agent.enabled=true",
                            "hephaestus.sandbox.kubernetes.namespace=lost-server-sandboxes",
                            "server.port=0",
                            "management.server.port=0")
                    .run(application -> {
                        try {
                            var roles = RuntimeRole.enabled(application.getEnvironment());
                            if (!roles.equals(List.of(RuntimeRole.SERVER))
                                    || application
                                            .getBeansOfType(ReviewSandboxRuns.class)
                                            .isEmpty()) {
                                System.out.println(FAILED + " not a server with agent jobs: " + roles);
                                return;
                            }
                            var identity = new ResultAdmissionService.AdmissionIdentity(jobId, workspaceId, 0, runId);
                            application
                                    .getBean(ResultAdmissionService.class)
                                    .stage(
                                            identity,
                                            application
                                                    .getBean(JsonMapper.class)
                                                    .readValue(request, AdmissionRequestDTO.class));
                            System.out.println(STAGED);
                            var transactions =
                                    new TransactionTemplate(application.getBean(PlatformTransactionManager.class));
                            var runs = application.getBean(AgentRuns.class);
                            var fence = new AgentRunFence(runId, workspaceId, ReviewRunKind.epoch(0));
                            var jdbc = application.getBean(JdbcTemplate.class);
                            while (true) {
                                // The renewal of the executor that holds the run, on a lease short enough to expire
                                // within the test once the process is killed.
                                Boolean renewed = transactions.execute(
                                        status -> runs.renew(fence).isPresent()
                                                && jdbc.update(
                                                                "UPDATE agent_run SET leased_until = clock_timestamp()"
                                                                        + " + make_interval(secs => ?) WHERE id = ?",
                                                                leaseSeconds,
                                                                runId)
                                                        == 1);
                                if (!Boolean.TRUE.equals(renewed)) {
                                    System.out.println(FAILED + " lease lost");
                                    return;
                                }
                                System.out.println(RENEWED);
                                Thread.sleep(500); // NOPMD - the child process renews its lease at this interval
                            }
                        } catch (Exception failed) {
                            System.out.println(FAILED + " " + failed);
                        } finally {
                            System.out.flush();
                        }
                    });
        }
    }

    @Test
    void shouldRejectASealBeforeEveryPracticeHasEndedAndRejectAnotherWorkspace() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            assertThatThrownBy(() -> compositionAdmissions.admit(
                            review.identity(),
                            new SealResultsRequestDTO(
                                    3, review.reviewId(), review.identity().jobId(), 0),
                            () -> {}))
                    .isInstanceOf(AdmissionConflictException.class);
            assertThatThrownBy(() -> admission.stage(
                            new ResultAdmissionService.AdmissionIdentity(
                                    review.identity().jobId(),
                                    review.workspaceId() + 1000000,
                                    0,
                                    review.identity().runId()),
                            request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(stagingStore.staged(
                            review.workspaceId() + 1000000,
                            review.reviewId(),
                            review.identity().jobId()))
                    .isEmpty();
            assertThat(resultIds(review)).isEmpty();
        }
    }

    @Test
    void shouldWriteOneResultSetWhenTwoSealRequestsRace() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var request = new SealResultsRequestDTO(
                    3, review.reviewId(), review.identity().jobId(), 0);
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(() -> compositionAdmissions.admit(review.identity(), request, () -> {}));
                var second = workers.submit(() -> compositionAdmissions.admit(review.identity(), request, () -> {}));
                var left = first.get(30, TimeUnit.SECONDS);
                var right = second.get(30, TimeUnit.SECONDS);
                assertThat(left.admitted())
                        .extracting(AdmittedResultDTO::resultId)
                        .containsExactlyElementsOf(right.admitted().stream()
                                .map(AdmittedResultDTO::resultId)
                                .toList());
            }
            assertThat(resultIds(review)).hasSize(1);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM problem WHERE workspace_id=? AND result_id IN"
                                    + " (SELECT id FROM result WHERE workspace_id=? AND review_id=?)",
                            Long.class,
                            review.workspaceId(),
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo(1L);
        }
    }

    @Test
    void shouldRefuseAdmissionWithoutWritingAResultWhenTheRequestNamesAnotherAttempt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            var otherReview = new AdmissionRequestDTO(
                    3, UUID.randomUUID(), review.identity().jobId(), 0, request.results(), List.of(), null);
            var otherJob = new AdmissionRequestDTO(
                    3, review.reviewId(), UUID.randomUUID(), 0, request.results(), List.of(), null);
            var otherAttempt = new AdmissionRequestDTO(
                    3, review.reviewId(), review.identity().jobId(), 1, request.results(), List.of(), null);

            for (var mismatched : List.of(otherReview, otherJob, otherAttempt))
                assertThatThrownBy(() -> admitStaged(review.identity(), mismatched))
                        .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED);
                        assertThat(member.getResultId()).isNull();
                    });
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(job.getAdmissionDigest()).isNull();
            assertThat(job.getAdmissionAttempt()).isNull();
        }
    }

    @Test
    void shouldWriteTheResultThatSaysTheRepositoryLacksSomethingWithoutACheckoutToSearch() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            // The checkout could not be captured. The wording of a result does not decide whether it is written.
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
            EvidenceSnapshotFixtures.unavailable(
                    capture, EvidenceSnapshotFixtures.availableSource(capture, "scm.repository.tree", null));
            job.setCapture(capture);
            jobs.saveAndFlush(job);

            var response = admitStaged(
                    review.identity(),
                    request(
                            review,
                            "The export handler drops the failure cause, and nothing else in the code base"
                                    + " handles it"));

            assertThat(response.withheld()).isEmpty();
            assertThat(response.admitted()).singleElement().satisfies(row -> {
                assertThat(row.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(row.outcome()).isEqualTo(ResultOutcome.NOT_MET);
            });
            var resultId = response.admitted().getFirst().resultId();
            assertThat(resultIds(review)).containsExactly(resultId);
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED);
                        assertThat(member.getResultId()).isEqualTo(resultId);
                    });
        }
    }

    @Test
    void shouldRefuseComposedOutputWhenItsResultBelongsToAnotherWorkspace() {
        try (var own = claimedReview(FeedbackMode.AUTOMATIC);
                var other = claimedReview(FeedbackMode.AUTOMATIC)) {
            assertThat(own.workspaceId()).isNotEqualTo(other.workspaceId());
            var ownResults = admitStaged(own.identity(), request(own));
            var foreignResults = admitStaged(other.identity(), request(other));
            var foreign = foreignResults.admitted().getFirst();
            var context =
                    compositionAdmissions.publicFeedbackHistory(own.identity()).publicationContext();
            var forged = composition(foreignResults, SUMMARY, context);
            assertThatThrownBy(() -> compositionAdmissions.checkPackage(own.identity(), forged))
                    .isInstanceOf(AdmissionConflictException.class);
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(own.identity(), forged))
                    .isInstanceOf(AdmissionConflictException.class);

            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(own.workspaceId(), own.reviewId()))
                    .isEmpty();
            assertThat(compositionAdmissions
                            .admittedResponse(
                                    jobs.findById(own.identity().jobId()).orElseThrow())
                            .admitted())
                    .extracting(AdmittedResultDTO::resultId)
                    .containsExactly(ownResults.admitted().getFirst().resultId());
            assertThat(resultIds(other)).containsExactly(foreign.resultId());
            var accepted =
                    compositionAdmissions.publishPackage(own.identity(), composition(ownResults, SUMMARY, context));
            var acceptedId = accepted.pieces().getFirst().feedbackId();
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(own.workspaceId(), acceptedId))
                    .singleElement()
                    .satisfies(row -> assertThat(row.getResultId())
                            .isEqualTo(ownResults.admitted().getFirst().resultId()));
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(own.workspaceId(), acceptedId))
                    .extracting(FeedbackCopy::getKind)
                    .containsExactly(FeedbackCopyKind.SUMMARY);
        }
    }

    /** A quote that the capture does not hold supports no outcome, so nothing of that practice can reach the work. */
    @Test
    void shouldWithholdAQuoteThatTheCaptureDoesNotHoldAndComposeOnlyTheValidSibling() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sibling = sibling(review, "quoted-sibling", DefinitionTestFixtures.definition());
            var valid = request(review).results().getFirst();
            var misquoted = valid.candidate().deepCopy();
            ((ObjectNode) misquoted.path("problems").path(0).path("citations").path(0))
                    .put("quote", "The handler ignores every failed export.");
            var request = new AdmissionRequestDTO(
                    3,
                    review.reviewId(),
                    review.identity().jobId(),
                    review.identity().attempt(),
                    List.of(
                            new SubmittedResultDTO(
                                    valid.practiceSlug(),
                                    valid.itemId(),
                                    valid.itemVersion(),
                                    misquoted,
                                    valid.readReceipts(),
                                    null),
                            new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    valid.itemId(),
                                    valid.itemVersion(),
                                    valid.candidate(),
                                    valid.readReceipts(),
                                    null)),
                    List.of(),
                    null);

            var response = admitStaged(review.identity(), request);

            assertThat(response.withheld()).singleElement().satisfies(withheld -> {
                assertThat(withheld.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(withheld.reason()).isEqualTo("quote_unverified");
            });
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(member.getReason()).isEqualTo("quote_unverified");
                        assertThat(member.getResultId()).isNull();
                    });
            var admitted = results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                    review.workspaceId(), review.reviewId());
            assertThat(admitted).extracting(Result::getPracticeId).containsExactly(sibling.getId());

            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));

            var prepared = feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                    review.workspaceId(), review.reviewId());
            assertThat(prepared).hasSize(1);
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                            review.workspaceId(), prepared.getFirst().getId()))
                    .extracting(row -> row.getResultId())
                    .containsExactly(admitted.getFirst().getId());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldComposeOnlyTheValidSiblingWhenOnePracticeCannotReadItsSource(boolean unreadIssue) {
        var d = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                new PracticeReads(
                        "3.2.0",
                        List.of(new PracticeReadSource(
                                unreadIssue
                                        ? LinkedWorkItemContentSource.KIND
                                        : new SourceKind("scm.pull-request.diff"),
                                ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, definition)) {
            var sibling = sibling(review, "declared-sibling", d);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            if (unreadIssue) jdbc.update("""
                    UPDATE review_job SET capture=jsonb_set(capture, '{unreadIssues}',
                      '[{"reference":"org/docs#7","reason":"NO_ACCESS"}]'::jsonb) WHERE workspace_id=? AND id=?
                    """, review.workspaceId(), job.getId());
            var original = request(review);
            var sent = original.results().getFirst();
            if (!unreadIssue) admission.stage(review.identity(), original);
            var expected = unreadIssue ? "LINKED_WORK_NOT_ACCESSIBLE" : "undeclared_source_cited";
            var request = new AdmissionRequestDTO(
                    3,
                    review.reviewId(),
                    job.getId(),
                    0,
                    List.of(new SubmittedResultDTO(
                            sibling.getSlug(),
                            sent.itemId(),
                            sent.itemVersion(),
                            sent.candidate(),
                            sent.readReceipts(),
                            null)),
                    unreadIssue
                            ? List.of(new RuntimeNonResultDTO(
                                    review.practiceSlug(), ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE))
                            : List.of(),
                    null);

            var response = admitStaged(review.identity(), request);

            assertThat(response.withheld()).singleElement().satisfies(row -> {
                assertThat(row.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(row.reason()).isEqualTo(expected);
            });
            assertThat(response.admitted())
                    .singleElement()
                    .satisfies(row -> assertThat(row.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(row.getReason()).isEqualTo(expected);
                        assertThat(row.getResultId()).isNull();
                    });
            var result = results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                    review.workspaceId(), review.reviewId());
            assertThat(result)
                    .singleElement()
                    .satisfies(row -> assertThat(row.getPracticeId()).isEqualTo(sibling.getId()));
            assertThat(problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(
                            review.workspaceId(), result.getFirst().getId()))
                    .hasSize(1);
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var prepared =
                    compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                            review.workspaceId(),
                            prepared.pieces().stream()
                                    .map(PreparedFeedback::feedbackId)
                                    .toList()
                                    .getFirst()))
                    .singleElement()
                    .satisfies(row -> assertThat(row.getResultId())
                            .isEqualTo(result.getFirst().getId()));
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    job.getId());
            await().untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(jdbc.queryForMap(
                                "SELECT status,stop_reason FROM review WHERE workspace_id=? AND id=?",
                                review.workspaceId(),
                                review.reviewId()))
                        .containsEntry("status", "PARTIAL")
                        .containsEntry("stop_reason", "EXECUTION_INCOMPLETE");
            });
        }
    }

    @Test
    void shouldCheckWithoutPreparingFeedbackAndRefusePublicationAfterItsLeaseExpires() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var proposal = composition(response, SUMMARY, context);
            compositionAdmissions.checkPackage(review.identity(), proposal);
            var id = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId()))
                    .isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), id))
                    .isEmpty();
            assertThat(sendQueue.current(review.workspaceId(), id)).isEmpty();
            assertThat(publicDigest(review.identity().jobId())).isNull();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(review.identity(), proposal))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId()))
                    .isEmpty();
            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
        }
    }

    @Test
    void shouldRecheckPublicHistoryWhenPublishingAnAlreadyCheckedDraft() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var proposal = composition(response, SUMMARY, context);
            compositionAdmissions.checkPackage(review.identity(), proposal);
            var sibling = RetainedFeedbackTestData.onWork(
                    jdbc, feedback, review.item(), review.developerId(), FeedbackState.DELIVERED);
            copies.saveAndFlush(RetainedFeedbackTestData.posted(
                    sibling, FeedbackCopyKind.SUMMARY, 0, "PRR_other", "https://github.com/review/other"));
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(review.identity(), proposal))
                    .isInstanceOf(PublicationContextRefusedException.class);
            assertThat(feedback.findByIdAndWorkspaceId(
                            FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId()),
                            review.workspaceId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseComposedOutputThatNamesAnotherWorkspacesCanaryEvidence() {
        try (var owner = claimedReview(FeedbackMode.AUTOMATIC);
                var other = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(owner.identity(), request(owner));
            var foreign = admitStaged(other.identity(), request(other));
            var context = compositionAdmissions
                    .publicFeedbackHistory(owner.identity())
                    .publicationContext();
            var attack = composition(foreign, "CANARY_OTHER_WORKSPACE_COMPOSED_OUTPUT", context);
            assertThatThrownBy(() -> compositionAdmissions.checkPackage(owner.identity(), attack))
                    .isInstanceOf(AdmissionConflictException.class);
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(owner.identity(), attack))
                    .isInstanceOf(AdmissionConflictException.class);
            var id = FeedbackIds.onWork(owner.workspaceId(), owner.reviewId(), owner.developerId());
            assertThat(feedback.findByIdAndWorkspaceId(id, owner.workspaceId())).isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(owner.workspaceId(), id))
                    .isEmpty();
            assertThat(sendQueue.current(owner.workspaceId(), id)).isEmpty();
            assertThat(github.threads().on(ScriptedGitHub.pullRequest(owner.repository(), owner.pullRequestNumber())))
                    .isEmpty();
            assertThat(github.threads().on(ScriptedGitHub.pullRequest(other.repository(), other.pullRequestNumber())))
                    .isEmpty();
        }
    }

    @Test
    void shouldPostTheAdmittedObservationOnThePullRequestWhenTheReviewedVersionIsStillCurrent() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            double deliveredBefore = count(
                    FeedbackMetrics.FEEDBACK_SETTLED, "destination", "on_work", "state", "delivered", "reason", "none");
            long firstDeliveriesBefore = firstDeliveries();
            var response = admitStaged(review.identity(), request(review));

            var admitted = response.admitted().getFirst();
            assertThat(response.contractVersion()).isEqualTo(AdmissionResponseDTO.CONTRACT_VERSION);
            assertThat(response.reviewId()).isEqualTo(review.reviewId());
            assertThat(response.jobId()).isEqualTo(review.identity().jobId());
            assertThat(response.attempt()).isZero();
            assertThat(response.withheld()).isEmpty();
            assertThat(response.publicReviewed()).isFalse();
            assertThat(response.privateProgress().decidedResultIds()).isEmpty();
            assertThat(response.admitted()).singleElement().satisfies(row -> {
                assertThat(row.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(row.itemId()).isEqualTo(Long.toString(review.item().itemId()));
                assertThat(row.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                assertThat(row.summary()).isEqualTo("The export handler drops the failure cause");
                assertThat(row.problems()).singleElement().satisfies(problem -> {
                    assertThat(problem.resultId()).isEqualTo(row.resultId());
                    assertThat(problem.position()).isZero();
                    assertThat(problem.key()).isEqualTo("failure-cause-dropped");
                    assertThat(problem.severity()).isEqualTo(Severity.MAJOR);
                    assertThat(problem.summary()).isEqualTo("The failure cause is dropped");
                });
            });
            assertThat(resultIds(review)).containsExactly(admitted.resultId());
            var result = results.findByIdAndWorkspaceId(admitted.resultId(), review.workspaceId())
                    .orElseThrow();
            assertThat(result.getReviewId()).isEqualTo(review.reviewId());
            assertThat(result.getItemId()).isEqualTo(review.item().itemId());
            assertThat(result.getItemVersion()).isEqualTo(review.itemVersion());
            assertThat(result.getDeveloperId()).isEqualTo(review.developerId());
            assertThat(result.getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
            assertThat(result.getSeverity()).isEqualTo(Severity.MAJOR);
            assertThat(result.getEndedAt()).isNull();
            assertThat(problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(review.workspaceId(), result.getId()))
                    .singleElement()
                    .satisfies(problem -> {
                        assertThat(problem.getKey()).isEqualTo("failure-cause-dropped");
                        assertThat(problem.getSeverity()).isEqualTo(Severity.MAJOR);
                        assertThat(problem.getCitations().get(0).path("quote").asString())
                                .isEqualTo(QUOTE);
                        assertThat(problem.getCitations()
                                        .get(0)
                                        .path("verification")
                                        .path("status")
                                        .asString())
                                .isEqualTo("VERIFIED");
                    });
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED);
                        assertThat(member.getResultId()).isEqualTo(result.getId());
                    });
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(job.getAdmissionAttempt()).isZero();
            assertThat(job.getAdmissionDigest()).isEqualTo(response.admissionDigest());

            var replay = admitStaged(review.identity(), request(review));
            assertThat(replay.admissionDigest()).isEqualTo(response.admissionDigest());
            assertThat(replay.admitted())
                    .extracting(AdmittedResultDTO::resultId)
                    .containsExactly(result.getId());
            assertThatThrownBy(() -> admitStaged(
                            review.identity(), request(review, "The handler keeps the cause but drops the id.")))
                    .isInstanceOf(AdmissionConflictException.class);
            assertThat(jobs.findById(review.identity().jobId()).orElseThrow().getAdmissionDigest())
                    .isEqualTo(response.admissionDigest());

            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            var stale = "v1:" + review.developerId() + ":" + "0".repeat(64);
            // Before the review is publicly reviewed, the composition is checked against the history it was read from.
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(
                            review.identity(), composition(response, SUMMARY, stale)))
                    .isInstanceOfSatisfying(
                            PublicationContextRefusedException.class,
                            refused ->
                                    assertThat(refused.reason()).isEqualTo(FeedbackStopReason.PUBLIC_HISTORY_CHANGED));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .isEmpty();
            assertThat(publicDigest(review.identity().jobId())).isNull();

            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var prepared =
                    compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));

            assertThat(prepared.pieces().stream()
                            .map(PreparedFeedback::feedbackId)
                            .toList())
                    .containsExactly(feedbackId);
            assertThat(compositionAdmissions
                            .admittedResponse(
                                    jobs.findById(review.identity().jobId()).orElseThrow())
                            .publicReviewed())
                    .isTrue();
            var replayed =
                    compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            assertThat(replayed.pieces().stream()
                            .map(PreparedFeedback::feedbackId)
                            .toList())
                    .isEqualTo(prepared.pieces().stream()
                            .map(PreparedFeedback::feedbackId)
                            .toList());
            assertThat(replayed.packageDigest()).isEqualTo(prepared.packageDigest());
            assertThatThrownBy(() -> compositionAdmissions.publishPackage(
                            review.identity(),
                            composition(response, "Different words for the same observation.", context)))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            conflict ->
                                    assertThat(conflict.getStatusCode().value()).isEqualTo(409));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getDestination()).isEqualTo(FeedbackDestination.ON_WORK);
                        assertThat(row.getState()).isEqualTo(FeedbackState.READY);
                        assertThat(row.getItemId()).isEqualTo(review.item().itemId());
                        assertThat(row.getBody()).isEqualTo(SUMMARY);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(edge -> {
                        assertThat(edge.getResultId()).isEqualTo(result.getId());
                        assertThat(edge.getProblemId())
                                .isEqualTo(admitted.problems().getFirst().id());
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getKind()).isEqualTo(FeedbackCopyKind.SUMMARY);
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
                        assertThat(copy.getExternalRef()).isNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId)).hasValueSatisfying(send -> {
                assertThat(send.getAction()).isEqualTo(FeedbackSendAction.POST);
                assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING);
            });
            assertThat(publicDigest(review.identity().jobId())).isEqualTo(prepared.packageDigest());
            assertThat(publicReviewTimes.acceptedAt(review.workspaceId(), List.of(review.reviewId())))
                    .containsEntry(review.reviewId(), prepared.preparedAt().truncatedTo(ChronoUnit.MICROS));

            ActionTestSupport.drain(executor, jdbc);

            var posted =
                    github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber()));
            assertThat(posted)
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(CommentText.of(SUMMARY)));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED);
                        assertThat(row.getStopReason()).isNull();
                        assertThat(row.getDeliveredAt()).isNotNull();
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
                        assertThat(copy.getExternalRef())
                                .isEqualTo(posted.getFirst().id());
                        assertThat(copy.getWriteStartedAt()).isNotNull();
                        assertThat(copy.getPostedAt()).isNotNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE));
            assertThat(count(
                            FeedbackMetrics.FEEDBACK_SETTLED,
                            "destination",
                            "on_work",
                            "state",
                            "delivered",
                            "reason",
                            "none"))
                    .as("the delivery counts; recovery can also settle sends that earlier tests left")
                    .isGreaterThan(deliveredBefore);
            assertThat(firstDeliveries())
                    .as("the review's first delivery is observed")
                    .isGreaterThan(firstDeliveriesBefore);
            assertThat(feedback.oldestWaitingOnWorkSeconds())
                    .as("the freshness query runs against the schema")
                    .satisfiesAnyOf(
                            age -> assertThat(age).isNull(),
                            age -> assertThat(age).isNotNegative());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"LINK", "CREDENTIAL"})
    void shouldStoreNoFeedbackWhenTheComposedTextBreaksATextRule(String rule) {
        String broken = rule.equals("LINK")
                ? " See [the fix](https://other.example.net/fix)."
                : " Revoke `ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0`.";
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();

            assertThatThrownBy(() -> compositionAdmissions.publishPackage(
                            review.identity(), composition(response, SUMMARY + broken, context)))
                    .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                        assertThat(refused.rule()).isEqualTo(rule);
                        assertThat(refused.field()).isEqualTo("summary");
                    });

            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isEmpty();
            assertThat(publicDigest(review.identity().jobId())).isNull();
            assertThat(
                            compositionAdmissions
                                    .publishPackage(review.identity(), composition(response, SUMMARY, context))
                                    .pieces()
                                    .stream()
                                    .map(PreparedFeedback::feedbackId)
                                    .toList())
                    .containsExactly(FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId()));
        }
    }

    @Test
    void shouldWithholdTheFeedbackAsNotComposedWhenTheFinalComposerAttemptHasNoTimeLeft() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();

            review.inputs().close();
            // Every retry was lost before this attempt, which resumes the composition as the last one.
            for (int lost = 0; lost < agentRuns.capacity().reviewRetries(); lost++) RuntimeJobTestData.retry(jdbc, job);
            // The final composition window has expired, so it withholds without a model call.
            var trace = mock(CompositionToolTrace.class);
            var closing = new CompositionClosing(
                    compositionAdmissions,
                    agentRuns.capacity(),
                    agentRuns,
                    meters,
                    mock(FeedbackRepair.class),
                    trace,
                    new CompositionPlans(
                            compositionAdmissions,
                            continuation,
                            assignments,
                            descriptors,
                            mapper,
                            trace,
                            new ReviewAttemptCustody(agentRuns),
                            meters));
            // The sandbox's composer loop finds no time left before its first call, so it closes every destination
            // with the deadline; on the last attempt the server withholds them instead of handing them on.
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
            // The restored folder holds the attempt's person-copy receipt, which the withholdings' reads index.
            var restored = continuation.restore(job);
            try {
                assertThat(closing.close(
                                job,
                                identity,
                                Map.of(
                                        FeedbackDestination.ON_WORK, CompositionStop.DEADLINE,
                                        FeedbackDestination.PRACTICE_PAGE, CompositionStop.DEADLINE,
                                        FeedbackDestination.CONVERSATION, CompositionStop.DEADLINE)))
                        .isNull();
            } finally {
                restored.close();
            }

            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isNotEmpty()
                    .allSatisfy(withheld -> {
                        assertThat(withheld.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(withheld.getStopReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                    })
                    .extracting(Feedback::getDestination)
                    .contains(FeedbackDestination.ON_WORK);
            // The composition left the attempt running and owned, so the worker's terminal write completes it.
            Integer completed = transactions.execute(status -> {
                int ended = jobs.transitionStatusOwnedBy(
                        job.getId(), ReviewJobStatus.COMPLETED, Instant.now(), null, job.getRunId(), job.getAttempt());
                RuntimeJobTestData.agree(jdbc, job.getId());
                return ended;
            });
            assertThat(completed).isOne();
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        }
    }

    @Test
    void shouldReadTheAcceptedReviewOnTheWorkBackForAnAttemptThatComposesAfterIt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();

            assertThat(compositionAdmissions.preparedReview(job)).hasValueSatisfying(prepared -> {
                assertThat(prepared.summary()).isEqualTo(SUMMARY);
                assertThat(prepared.summaryBasis())
                        .extracting(FeedbackCompositionTrace.Support::resultId)
                        .containsExactly(response.admitted().getFirst().resultId());
                assertThat(prepared.notes()).isEmpty();
                assertThat(prepared.withheld()).isEmpty();
            });
        }
    }

    @Test
    void shouldReplayTheAcceptedPackageButWithholdItsSendWhenAnotherReviewPostedOnThePullRequestSinceAcceptance() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var composed = composition(response, SUMMARY, context);
            var prepared = compositionAdmissions.publishPackage(review.identity(), composed);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            var sibling = RetainedFeedbackTestData.onWork(
                    jdbc, feedback, review.item(), review.developerId(), FeedbackState.DELIVERED);
            copies.saveAndFlush(RetainedFeedbackTestData.posted(
                    sibling, FeedbackCopyKind.SUMMARY, 0, "IC_sibling", "https://github.com/comment"));
            assertThat(compositionAdmissions
                            .publicFeedbackHistory(review.identity())
                            .publicationContext())
                    .isNotEqualTo(context);

            // An accepted public package replays by its digest; the history it was composed from is not read again.
            var replayed = compositionAdmissions.publishPackage(review.identity(), composed);

            assertThat(replayed.pieces().stream()
                            .map(PreparedFeedback::feedbackId)
                            .toList())
                    .isEqualTo(prepared.pieces().stream()
                            .map(PreparedFeedback::feedbackId)
                            .toList());
            assertThat(replayed.packageDigest()).isEqualTo(prepared.packageDigest());

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getWriteStartedAt()).isNull();
                    });
        }
    }

    @Test
    void shouldWithholdThePreparedObservationAsWorkCopyOffWhenTheWorkspaceTurnedTheCopyOffBeforeTheSend() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            PracticeSettingsFixtures.workCopyOff(review.workspaceId());

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getWriteStartedAt()).isNull();
                        assertThat(copy.getExternalRef()).isNull();
                    });
            // The refusal is the only reason on the review's pieces: never missing evidence, never a capture failure.
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .extracting(Feedback::getStopReason)
                    .containsOnly(FeedbackStopReason.WORK_COPY_OFF);
        }
    }

    @Test
    void shouldWithholdThePreparedObservationWithoutPostingWhenThePullRequestMovedBeforeTheSend() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
            // Pinning the stored version fails before the provider can confirm a moved head.
            pull.setHeadRefOid("d".repeat(40));
            pullRequests.saveAndFlush(pull);

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
                        assertThat(copy.getWriteStartedAt()).isNull();
                        assertThat(copy.getExternalRef()).isNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE));
        }
    }

    @Test
    void shouldWithholdWithoutPostingWhenGitHubHasAPushThatThisServerHasNotSeen() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            // The push event is still in the inbox, or was lost in a restart: only GitHub has the new head.
            github.head(review.repository(), review.pullRequestNumber(), "d".repeat(40));

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getWriteStartedAt()).isNull();
                    });
        }
    }

    @Test
    void shouldWriteNothingAndTryAgainLaterWhileGitHubCannotSayWhereThePullRequestIs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            github.head(review.repository(), review.pullRequestNumber(), null);

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
                        assertThat(copy.getWriteStartedAt()).isNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.READY));

            github.head(review.repository(), review.pullRequestNumber(), "a".repeat(40));
            jdbc.update("""
                    UPDATE agent_action SET next_attempt_at = now() - interval '1 second'
                    WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND state = 'ADMITTED'
                    """, review.workspaceId(), "feedback:" + feedbackId + ":");
            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .hasSize(1);
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
        }
    }

    @Test
    void shouldFailWithoutWritingWhenGitHubNeverSaysWhereThePullRequestIsAndDeliverOnAnAdminRetry() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            github.head(review.repository(), review.pullRequestNumber(), null);
            jdbc.update("""
                    UPDATE agent_action SET attempts = max_attempts - 1
                    WHERE workspace_id = ? AND starts_with(idempotency_key, ?)
                    """, review.workspaceId(), "feedback:" + feedbackId + ":");

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.FAILED));
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> assertThat(copy.getWriteStartedAt()).isNull());

            github.head(review.repository(), review.pullRequestNumber(), "a".repeat(40));
            feedbackStore.retry(review.workspaceId(), feedbackId, review.developerId());
            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .hasSize(1);
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
        }
    }

    /** A running attempt of one ITEM review of a GitHub pull request, leased under its own run, with its capture. */
    @ParameterizedTest(name = "review settled: {0}")
    @ValueSource(booleans = {true, false})
    void shouldResumeThePostedCompositionFromItsOriginalInputsWithoutMeasuringAgain(boolean settled) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            assertThat(compositionAdmissions
                            .publishPackage(review.identity(), composition(response, SUMMARY, context))
                            .pieces())
                    .isNotEmpty();
            var sealedIds = resultIds(review);
            var originalReport = mapper.createObjectNode().put("sealedReport", "retained");
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now(),output=?::jsonb WHERE workspace_id=? AND id=?",
                    originalReport.toString(),
                    review.workspaceId(),
                    review.identity().jobId());
            if (settled) {
                jdbc.update(
                        "UPDATE review SET status='COMPLETE',completed_at=now() WHERE workspace_id=? AND id=?",
                        review.workspaceId(),
                        review.reviewId());
            }
            var ended = jobs.findById(review.identity().jobId()).orElseThrow();
            continuation.forget(ended);
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                    .isPresent();
            assertThat(jobs.findById(ended.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
            // The post's readback resumes the composition.
            ActionTestSupport.drain(executor, jdbc);
            var resumed = jobs.findById(ended.getId()).orElseThrow();
            // The resumed composition's window starts at its claim, not while it waits in the queue.
            assertThat(agentRuns
                            .find(new AgentRunRef(resumed.getRunId(), review.workspaceId()))
                            .orElseThrow()
                            .getDeadline())
                    .isNull();
            assertThat(resumed.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(jdbc.queryForObject(
                            "SELECT status FROM review WHERE workspace_id=? AND id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo(settled ? "COMPLETE" : "QUEUED");
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, resumed)).isEqualTo(ended.getAttempt() + 1);
            assertThat(resumed.getOutput()).isEqualTo(originalReport);
            assertThat(resultIds(review)).containsExactlyElementsOf(sealedIds);
            var canCompose =
                    transactions.execute(status -> reviewStart.compose(review.workspaceId(), review.reviewId()));
            assertThat(canCompose).isTrue();
            assertThat(continuation.retainedInputs(resumed)).containsKey(RECORD);
            assertThat(jdbc.queryForObject(
                            "SELECT status FROM review WHERE workspace_id=? AND id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo(settled ? "COMPLETE" : "RUNNING");
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    ended.getId());
            var expired = Timestamp.from(Instant.now().minusSeconds(1));
            jdbc.update(
                    "UPDATE review_composition_basis SET expires_at=? WHERE workspace_id=? AND job_id=?",
                    expired,
                    review.workspaceId(),
                    ended.getId());
            var expiredResume = transactions.execute(
                    status -> compositionResume.resumeComposition(review.workspaceId(), review.reviewId()));
            assertThat(expiredResume).isFalse();
        }
    }

    /**
     * When a composition attempt ends while its repair still waits for readback, the release that runs after the end's
     * commit resumes the composition, and that resume commits (#5491).
     */
    @Test
    void shouldResumeAWaitingRepairWhenItsCompositionEnds() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var ended = completedCompositionAwaitingReadback(review);

            transactions.executeWithoutResult(
                    status -> events.publishEvent(new CompositionAttemptEnded(review.workspaceId(), ended.getId())));

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                var resumed = jobs.findById(ended.getId()).orElseThrow();
                assertThat(resumed.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
                assertThat(RuntimeJobTestData.nextAttempt(jdbc, resumed)).isEqualTo(ended.getAttempt() + 1);
            });
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                    .as("the resumed composition reads the kept inputs")
                    .isPresent();
            // End the resumed review within this test, so no later test counts its end.
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='CANCELLED',started_at=NULL,completed_at=now(),cancellation_reason='CANCELLED_BY_REQUESTER' WHERE id=?",
                    ended.getId());
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(jdbc.queryForObject(
                                "SELECT status FROM review WHERE workspace_id=? AND id=?",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .isIn("COMPLETE", "CANCELLED", "FAILED");
            });
        }
    }

    /**
     * When a composition attempt ends after its retries are spent, the release stops the repair and removes the kept
     * inputs, and both commit (#5491).
     */
    @Test
    void shouldStopARepairWhoseRetriesAreSpentWhenItsCompositionEnds() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var ended = completedCompositionAwaitingReadback(review);
            // An ended run's attempt is final, so the release reads a limit that even a first attempt exceeds.
            var limits = context.getBean(AgentCapacityProperties.class);
            var capacity = new AgentCapacityProperties(
                    limits.leaseTtl(),
                    limits.turnLeaseTtl(),
                    limits.turns(),
                    limits.leaseRenewal(),
                    -1,
                    limits.bandAging(),
                    limits.permitAging(),
                    limits.sandboxStart(),
                    limits.sandboxIdle(),
                    limits.conversationSandboxIdle(),
                    limits.modelOutageWindow());
            var release = new CompositionInputsRelease(
                    jobs,
                    new ReviewCompositionContinuation(
                            compositionBases,
                            context.getBean(JobEvidenceFiles.class),
                            context.getBean(AttemptCopyReceipts.class),
                            context.getBean(ObjectMapper.class),
                            context.getBean(ReviewAssignmentStore.class),
                            context.getBean(FeedbackRepair.class),
                            capacity,
                            agentRuns,
                            context.getBean(ReviewCompositionResume.class)));

            transactions.executeWithoutResult(
                    status -> release.ended(new CompositionAttemptEnded(review.workspaceId(), ended.getId())));

            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                    .isEmpty();
            assertThat(jdbc.queryForList(
                            "SELECT composition->>'stop' FROM feedback WHERE workspace_id=? AND review_id=?"
                                    + " AND destination='ON_WORK'",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .containsOnly("RETRIES_EXHAUSTED");
            assertThat(jobs.findById(ended.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        }
    }

    /** A review whose composition completed and whose feedback on the work waits for its readback. */
    private ReviewJob completedCompositionAwaitingReadback(ClaimedReview review) throws Exception {
        var admitted = admitStaged(review.identity(), request(review));
        var publicationContext =
                compositionAdmissions.publicFeedbackHistory(review.identity()).publicationContext();
        compositionAdmissions.publishPackage(review.identity(), composition(admitted, SUMMARY, publicationContext));
        ActionTestSupport.drain(executor, jdbc);
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                review.identity().jobId());
        var ended = jobs.findById(review.identity().jobId()).orElseThrow();
        assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                .isPresent();
        return ended;
    }

    @Test
    void shouldResumeCompletedReadbackWhenTheAfterCommitStageDidNotRun() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var admitted = admitStaged(review.identity(), request(review));
            var publicationContext = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            UUID feedbackId = compositionAdmissions
                    .publishPackage(review.identity(), composition(admitted, SUMMARY, publicationContext))
                    .pieces()
                    .getFirst()
                    .feedbackId();
            ActionTestSupport.drain(executor, jdbc);
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId())
                            .orElseThrow()
                            .getComposition()
                            .path("readback")
                            .isArray())
                    .isTrue();
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());
            var ended = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                    .isPresent();
            String readAt = Instant.now().toString();

            AfterCommitCheckpoint.hold(
                    context.getBean(PlatformTransactionManager.class),
                    () -> {
                        jdbc.update(
                                "UPDATE feedback SET composition=jsonb_set(composition,'{readAt}',to_jsonb(?::text))"
                                        + " WHERE workspace_id=? AND id=?",
                                readAt,
                                review.workspaceId(),
                                feedbackId);
                        events.publishEvent(new FeedbackReadbackObservedEvent(review.workspaceId(), review.reviewId()));
                    },
                    () -> {
                        assertThat(jdbc.queryForObject(
                                        "SELECT composition->>'readAt' FROM feedback WHERE workspace_id=? AND id=?",
                                        String.class,
                                        review.workspaceId(),
                                        feedbackId))
                                .isEqualTo(readAt);
                        assertThat(jobs.findById(ended.getId()).orElseThrow().getStatus())
                                .isEqualTo(ReviewJobStatus.COMPLETED);
                        var publications = jdbc.queryForList(
                                "SELECT id FROM event_publication WHERE event_type=?"
                                        + " AND serialized_event::jsonb->>'reviewId'=?",
                                UUID.class,
                                FeedbackReadbackObservedEvent.class.getName(),
                                review.reviewId().toString());
                        assertThat(publications).hasSize(1);
                        UUID publicationId = publications.getFirst();
                        // The staleness monitor marks this committed publication failed after its process stops.
                        jdbc.update(
                                "UPDATE event_publication SET status='FAILED',publication_date=?,last_resubmission_date=?"
                                        + " WHERE id=?",
                                Timestamp.from(Instant.EPOCH),
                                Timestamp.from(Instant.EPOCH),
                                publicationId);
                        failedPublications.resubmit(ResubmissionOptions.defaults()
                                .withBatchSize(1)
                                .withFilter(publication ->
                                        publication.getIdentifier().equals(publicationId)));
                        var resumed = jobs.findById(ended.getId()).orElseThrow();
                        assertThat(resumed.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
                        assertThat(RuntimeJobTestData.nextAttempt(jdbc, resumed))
                                .isEqualTo(ended.getAttempt() + 1);
                        assertThat(jdbc.queryForList("SELECT id FROM event_publication WHERE id=?", publicationId))
                                .isEmpty();
                    });

            // Releasing the held original dispatch delivers the same wake again; it cannot queue a second continuation.
            assertThat(RuntimeJobTestData.nextAttempt(
                            jdbc, jobs.findById(ended.getId()).orElseThrow()))
                    .isEqualTo(ended.getAttempt() + 1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONTEXT_WINDOW", "PROVIDER", "DEADLINE", "STEP_LIMIT"})
    void shouldKeepAStoppedRepairTerminalAfterDelivery(String reason) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            UUID id = compositionAdmissions
                    .publishPackage(review.identity(), composition(response, SUMMARY, context))
                    .pieces()
                    .getFirst()
                    .feedbackId();
            ActionTestSupport.drain(executor, jdbc);
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getState())
                    .isEqualTo(FeedbackState.DELIVERED);
            repairs.stop(review.workspaceId(), review.reviewId(), reason);
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getComposition()
                            .path("stop")
                            .asString())
                    .isEqualTo(reason);
            assertThat(jobs.findById(review.identity().jobId()).orElseThrow().getStatus())
                    .isEqualTo(ReviewJobStatus.COMPLETED);
            var resumed = transactions.execute(
                    status -> compositionResume.resumeComposition(review.workspaceId(), review.reviewId()));
            assertThat(compositionBases.findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId()))
                    .isPresent();
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getComposition()
                            .path("readback")
                            .isArray())
                    .isTrue();
            assertThat(resumed).isFalse();
            continuation.forget(jobs.findById(review.identity().jobId()).orElseThrow());
        }
    }

    @Test
    void shouldRefuseACompositionPackageForAReviewWhoseSealChoseAnotherProducer() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            var proposal = composition(response, SUMMARY, context);
            jdbc.update(
                    "UPDATE review_job SET feedback_producer='MENTOR' WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());

            assertThatThrownBy(() -> compositionAdmissions.checkPackage(review.identity(), proposal))
                    .isInstanceOf(AdmissionConflictException.class);
        }
    }

    @Test
    void shouldResumeOnlyTheLegacyCompositionOfAReviewThatNoSealPinnedToAnotherProducer() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            compositionAdmissions.publishPackage(review.identity(), composition(response, SUMMARY, context));
            ActionTestSupport.drain(executor, jdbc);
            transactions.executeWithoutResult(status -> {
                jdbc.update(
                        "UPDATE agent_run SET state='QUEUED', leased_until=NULL WHERE id=?",
                        review.identity().runId());
                RuntimeJobTestData.updateJobs(
                        jdbc,
                        "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                        review.workspaceId(),
                        review.identity().jobId());
            });
            String job = "UPDATE review_job SET feedback_producer=? WHERE workspace_id=? AND id=?";
            String pin = "UPDATE review SET feedback_producer=? WHERE workspace_id=? AND id=?";

            jdbc.update(job, "MENTOR", review.workspaceId(), review.identity().jobId());
            assertThat(resume(review)).as("a job that sealed for the mentor").isFalse();
            jdbc.update(job, "LEGACY", review.workspaceId(), review.identity().jobId());
            jdbc.update(pin, "MENTOR", review.workspaceId(), review.reviewId());
            assertThat(resume(review))
                    .as("a LEGACY job of a review that a later seal pinned")
                    .isFalse();
            jdbc.update(pin, "LEGACY", review.workspaceId(), review.reviewId());
            assertThat(resume(review)).as("the same review, LEGACY throughout").isTrue();
        }
    }

    private boolean resume(ClaimedReview review) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> compositionResume.resumeComposition(review.workspaceId(), review.reviewId())));
    }

    @Test
    void shouldNotResumePostedFeedbackPastTheExistingRetryAllowance() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var context = compositionAdmissions
                    .publicFeedbackHistory(review.identity())
                    .publicationContext();
            UUID id = compositionAdmissions
                    .publishPackage(review.identity(), composition(response, SUMMARY, context))
                    .pieces()
                    .getFirst()
                    .feedbackId();
            ActionTestSupport.drain(executor, jdbc);
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getState())
                    .isEqualTo(FeedbackState.DELIVERED);
            transactions.executeWithoutResult(status -> {
                // Requeued with every retry spent, then completed: past the allowance a resume would need.
                jdbc.update(
                        "UPDATE agent_run SET state='QUEUED', leased_until=NULL, attempt=? WHERE id=?",
                        agentRuns.capacity().reviewRetries() + 1,
                        review.identity().runId());
                RuntimeJobTestData.updateJobs(
                        jdbc,
                        "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                        review.workspaceId(),
                        review.identity().jobId());
            });
            var ended = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), ended.getId()))
                    .isPresent();
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getComposition()
                            .path("readback")
                            .isArray())
                    .isTrue();
            var resumed = transactions.execute(
                    status -> compositionResume.resumeComposition(review.workspaceId(), review.reviewId()));
            assertThat(resumed).isFalse();
            continuation.forget(ended);
            assertThat(feedback.findByIdAndWorkspaceId(id, review.workspaceId())
                            .orElseThrow()
                            .getComposition()
                            .path("stop")
                            .asString())
                    .isEqualTo("RETRIES_EXHAUSTED");
            assertThat(jobs.findById(ended.getId()).orElseThrow()).satisfies(row -> {
                assertThat(row.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
                assertThat(row.getAttempt()).isEqualTo(ended.getAttempt());
            });
        }
    }

    @Test
    void shouldKeepExactToolArgumentsAndOutcomesUntilTheOriginalCapsuleExpiry() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var original = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            var arguments = mapper.createObjectNode().put("summary", "Keep the failure cause.");
            toolTrace.record(
                    review.identity(),
                    "checked-1",
                    "check_package",
                    arguments,
                    "Placement accepted.",
                    CompositionToolTrace.Decision.none(FeedbackDestination.ON_WORK));
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());
            continuation.forget(jobs.findById(review.identity().jobId()).orElseThrow());
            var retained = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            assertThat(retained.getExpiresAt()).isEqualTo(original.getExpiresAt());
            assertThat(retained.getBasisDigest()).isEqualTo(original.getBasisDigest());
            assertThat(retained.getTools()).hasSize(1);
            assertThat(retained.getTools().path(0).path("arguments")).isEqualTo(arguments);
            assertThat(retained.getTools().path(0).path("outcome").asString()).isEqualTo("Placement accepted.");
        }
    }

    @Test
    void shouldRefuseAnotherToolTraceAfterItsCopiedEvidenceWasRevoked() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            toolTrace.record(
                    review.identity(),
                    "checked-1",
                    "check_package",
                    mapper.createObjectNode(),
                    "Placement accepted.",
                    CompositionToolTrace.Decision.none(FeedbackDestination.ON_WORK));
            var original = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='ERASED',payload='{}'::jsonb WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    original.getCopyId());
            assertThatThrownBy(() -> toolTrace.record(
                            review.identity(),
                            "checked-2",
                            "check_package",
                            mapper.createObjectNode(),
                            "New text.",
                            CompositionToolTrace.Decision.none(FeedbackDestination.ON_WORK)))
                    .isInstanceOfSatisfying(
                            ReviewCompositionContinuation.InputsUnavailableException.class,
                            refused -> assertThat(refused.erased()).isTrue());
            var retained = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            assertThat(retained.getTools()).hasSize(1);
        }
    }

    @Test
    void shouldPreserveHumanThreadControlInAnotherWorkspaceThatIndexesTheSameProviderWork() {
        try (var observing = claimedReview(FeedbackMode.AUTOMATIC)) {
            var owner = data.scenario(DefinitionTestFixtures.definition());
            var now = Instant.now();
            var indexed = new Item();
            indexed.setWorkspaceId(owner.workspace().getId());
            indexed.setKind(ScmItemEvents.PULL_REQUEST);
            indexed.setSourceId(observing.pullRequestId());
            indexed.setCreatedAt(now);
            indexed = items.saveAndFlush(indexed);
            UUID ownerReview = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,"
                            + "audience) VALUES(?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM',?,'REQUEST','RUNNING',now(),now(),'ITEM_REVISION','PERSONAL')",
                    ownerReview,
                    owner.workspace().getId(),
                    indexed.getId(),
                    indexed.getId(),
                    owner.workspace().getId(),
                    observing.itemVersion());
            var row = feedback.saveAndFlush(Feedback.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(owner.workspace().getId())
                    .reviewId(ownerReview)
                    .itemKind(indexed.getKind().value())
                    .itemId(indexed.getId())
                    .developerId(Objects.requireNonNull(owner.account().getId()))
                    .destination(FeedbackDestination.ON_WORK)
                    .state(FeedbackState.DELIVERED)
                    .createdAt(now)
                    .deliveredAt(now)
                    .build());
            String threadRef = "PRRT_" + UUID.randomUUID();
            UUID copyId = FeedbackIds.copy(row.getId(), FeedbackCopyKind.LINE_NOTE, 0);
            var receipt = copies.saveAndFlush(FeedbackCopy.builder()
                    .id(copyId)
                    .workspaceId(owner.workspace().getId())
                    .feedbackId(row.getId())
                    .kind(FeedbackCopyKind.LINE_NOTE)
                    .position(0)
                    .body("Keep the failure cause.")
                    .path("src/A.java")
                    .startLine(1)
                    .endLine(1)
                    .side(CitationSide.NEW)
                    .state(FeedbackCopyState.POSTED)
                    .writeKey(copyId.toString())
                    .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                    .writeStartedAt(now)
                    .postedAt(now)
                    .externalRef("PRRC_" + UUID.randomUUID())
                    .threadRef(threadRef)
                    .createdAt(now)
                    .build());
            Long threadId = jdbc.queryForObject(
                    "INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,node_id,state) "
                            + "SELECT ?,provider_id,id,?,'UNRESOLVED' FROM issue WHERE id=? RETURNING id",
                    Long.class,
                    ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE),
                    threadRef,
                    observing.pullRequestId());
            var event = new ScmDomainEvent.ReviewThreadUnresolved(
                    new ScmEventPayload.ReviewThreadData(
                            Objects.requireNonNull(threadId),
                            PullRequestReviewThread.State.UNRESOLVED,
                            "src/A.java",
                            1,
                            null,
                            observing.pullRequestId()),
                    new EventContext(
                            UUID.randomUUID(),
                            now,
                            observing.workspaceId(),
                            null,
                            DataSource.WEBHOOK,
                            "unresolved",
                            "synthetic-thread-event",
                            IdentityProviderType.GITHUB));
            transactions.executeWithoutResult(status -> events.publishEvent(event));
            assertThat(feedback.findByIdAndWorkspaceId(
                                    row.getId(), owner.workspace().getId())
                            .orElseThrow()
                            .getComposition()
                            .path("humanControlled")
                            .asBoolean())
                    .isTrue();
            assertThat(copies.findById(receipt.getId()).orElseThrow().getThreadRef())
                    .isEqualTo(threadRef);
        }
    }

    @Test
    void shouldPublishOnlyADraftThatTheServerCheckedWhenTheComposerNamesItsDraftId() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var sessions = sessions();
            var deadline = Instant.now().plusSeconds(2);

            var session = (CompositionSessions.Session)
                    sessions.next(job, review.identity(), Set.of()).orElseThrow();
            assertThat(session.destination()).isEqualTo(FeedbackDestination.ON_WORK);
            assertThat(session.tools())
                    .extracting(CompositionSessions.Tool::name)
                    .containsExactly("check_package", "publish_package", "edit_own");
            assertThat(session.input()).contains(QUOTE);

            var result = response.admitted().getFirst().resultId();
            var arguments = mapper.readTree("""
                    {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                     "summary":{"basedOn":["%1$s"],"body":"%2$s"}}
                    """.formatted(result, SUMMARY));
            var checked =
                    sessions.tool(job, review.identity(), toolCall(session, "check_package", arguments, deadline));
            String draftId = mapper.readTree(checked.text()).path("draftId").asString();

            // An ID that no check of this attempt returned publishes nothing.
            var unchecked = sessions.tool(
                    job, review.identity(), toolCall(session, "publish_package", draft("0".repeat(64)), deadline));
            assertThat(unchecked.published()).isFalse();
            assertThat(unchecked.text()).startsWith("Unknown draftId");
            assertThat(compositionRecords.publicReviewed(job.getWorkspaceId(), job.getReviewId()))
                    .isFalse();

            var published = sessions.tool(
                    job, review.identity(), toolCall(session, "publish_package", draft(draftId), deadline));
            assertThat(published.published()).as(published.text()).isTrue();
            assertThat(compositionAdmissions.preparedReview(job))
                    .hasValueSatisfying(
                            prepared -> assertThat(prepared.summary()).isEqualTo(SUMMARY));

            // The same draft again is refused: the review on the work is already accepted.
            var again = sessions.tool(
                    job, review.identity(), toolCall(session, "publish_package", draft(draftId), deadline));
            assertThat(again.published()).isFalse();
            assertThat(again.text()).contains("already published");

            var traced = new ArrayList<String>();
            compositionBases
                    .findByWorkspaceIdAndJobId(review.workspaceId(), job.getId())
                    .orElseThrow()
                    .getTools()
                    .forEach(entry -> traced.add(entry.path("tool").asString() + ":"
                            + entry.path("published").asBoolean(false)));
            assertThat(traced)
                    .containsExactly(
                            "check_package:false",
                            "publish_package:false",
                            "publish_package:true",
                            "publish_package:false");
            // The review on the work is decided, so closing records nothing for it and hands nothing on.
            assertThat(closing().close(job, review.identity(), Map.of())).isNull();
        }
    }

    @Test
    void shouldPublishAWholeResultCitationWhenOneProblemWasAnsweredBeforeComposition() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            var submitted = request.results().getFirst();
            var candidate = ((ObjectNode) submitted.candidate()).deepCopy();
            var problems = candidate.withArray("problems");
            problems.add(((ObjectNode) problems.get(0))
                    .deepCopy()
                    .put("key", "separate-error")
                    .put("summary", "A separate failure handling problem"));
            var response = admitStaged(
                    review.identity(),
                    new AdmissionRequestDTO(
                            3,
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            List.of(new SubmittedResultDTO(
                                    submitted.practiceSlug(),
                                    submitted.itemId(),
                                    submitted.itemVersion(),
                                    candidate,
                                    submitted.readReceipts(),
                                    null)),
                            List.of(),
                            null));
            var result = response.admitted().getFirst();
            UUID answered = result.problems().getFirst().id();
            UUID unanswered = result.problems().get(1).id();
            UUID prior = earlierFeedback(review, result.resultId(), answered);
            answer(review, prior, FeedbackResolution.DISAGREE, Instant.now().minusSeconds(1));
            review.inputs().close();
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            composeRun(sealed);
            var job = claimCompositionAgain(sealed);
            var identity = identity(job);

            try (var restored = continuation.restore(job)) {
                assertThat(restored.retained()).isNotNull();
                var sessions = sessions();
                var session = (CompositionSessions.Session)
                        sessions.next(job, identity, Set.of()).orElseThrow();
                assertThat(session.destination()).isEqualTo(FeedbackDestination.ON_WORK);
                assertThat(session.input()).contains(unanswered.toString()).doesNotContain(answered.toString());
                assertThat(session.input())
                        .contains("A separate failure handling problem", QUOTE)
                        .doesNotContain(
                                "The export handler drops the failure cause",
                                "so an operator cannot trace a failed export");
                Instant deadline = Instant.now().plusSeconds(2);
                var invalid = mapper.readTree("""
                    {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                     "summary":{"basedOn":["%2$s"],"body":"%3$s"}}
                    """.formatted(result.resultId(), answered, SUMMARY));
                assertThat(sessions.tool(job, identity, toolCall(session, "check_package", invalid, deadline))
                                .text())
                        .contains("review refused", answered.toString());
                var arguments = mapper.readTree("""
                    {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                     "summary":{"basedOn":["%1$s"],"body":"%2$s"}}
                    """.formatted(result.resultId(), SUMMARY));
                var checked = sessions.tool(job, identity, toolCall(session, "check_package", arguments, deadline));
                assertThat(checked.text()).startsWith("{");
                var draftId = mapper.readTree(checked.text()).path("draftId").asString();
                assertThat(draftId).isNotBlank();
                var published =
                        sessions.tool(job, identity, toolCall(session, "publish_package", draft(draftId), deadline));
                assertThat(published.published()).as(published.text()).isTrue();
            }
        }
    }

    @Test
    void shouldShowStaffTheSameFeedbackWhenOneOfTwoResultsWasAnsweredAndTheOtherWasQuiet() {
        assertThat(quietReview(false, true)).isEqualTo(quietReview(true, true));
    }

    @Test
    void shouldShowAComposeAttemptForBothQuietAndAllAnsweredReviews() {
        assertThat(quietReview(false, false)).isEqualTo(quietReview(true, false));
    }

    @ParameterizedTest
    @EnumSource(
            value = CompositionStop.class,
            names = {"MODEL_UNAVAILABLE", "BUDGET"})
    void shouldReadTheSameWithholdingDuringAClaimTimeStopWithOrWithoutAnAnswer(CompositionStop stop) {
        assertThat(quietReview(false, false, stop)).isEqualTo(quietReview(true, false, stop));
    }

    private byte[] quietReview(boolean answered, boolean sibling) {
        return quietReview(answered, sibling, null);
    }

    private byte[] quietReview(boolean answered, boolean sibling, @Nullable CompositionStop serverStop) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            if (sibling) {
                var other = versions.create(new PracticeVersionService.NewPractice(
                        review.workspaceId(),
                        "z-sibling",
                        review.item().kind(),
                        DefinitionTestFixtures.definition(),
                        null,
                        1,
                        review.developerId()));
                admissions.assigned(review.pending(), other);
                jdbc.update(
                        "UPDATE practice SET feedback_mode = 'AUTOMATIC' WHERE workspace_id = ? AND id = ?",
                        review.workspaceId(),
                        other.getId());
                var submitted = request.results().getFirst();
                request = new AdmissionRequestDTO(
                        3,
                        request.reviewId(),
                        request.jobId(),
                        request.attempt(),
                        List.of(
                                submitted,
                                new SubmittedResultDTO(
                                        other.getSlug(),
                                        submitted.itemId(),
                                        submitted.itemVersion(),
                                        submitted.candidate(),
                                        submitted.readReceipts(),
                                        null)),
                        List.of(),
                        null);
            }
            var admitted = admitStaged(review.identity(), request).admitted();
            var first = admitted.getFirst();
            if (answered) {
                UUID prior = earlierFeedback(
                        review, first.resultId(), first.problems().getFirst().id());
                answer(review, prior, FeedbackResolution.DISAGREE, Instant.now().minusSeconds(1));
            }
            review.inputs().close();
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID run = composeRun(sealed);
            var job = claimCompositionAgain(sealed);
            assertThat(job.getRunId()).isEqualTo(run);
            try (var restored = continuation.restore(job)) {
                assertThat(restored.retained()).isNotNull();
                var sessions = sessions();
                var next = sessions.next(job, identity(job), Set.of())
                        .filter(value -> value instanceof CompositionSessions.Session session
                                && session.destination() == FeedbackDestination.ON_WORK);
                if (serverStop != null) {
                    assertThat(closing().withholdOpen(job, identity(job), serverStop))
                            .isNull();
                } else if (answered && !sibling) {
                    assertThat(next).isEmpty();
                    assertThat(closing().close(job, identity(job), Map.of())).isNull();
                } else {
                    var session = (CompositionSessions.Session) next.orElseThrow();
                    var arguments = mapper.createObjectNode().putNull("summary");
                    var decisions = arguments.putArray("decisions");
                    (answered ? admitted.subList(1, admitted.size()) : admitted)
                            .forEach(row -> decisions
                                    .addObject()
                                    .put("resultId", row.resultId().toString())
                                    .put("disposition", "BELOW_BAR"));
                    measuredCall(job, 0, 0, 0, 0);
                    var deadline = Instant.now().plusSeconds(2);
                    var checked =
                            sessions.tool(job, identity(job), toolCall(session, "check_package", arguments, deadline));
                    assertThat(checked.text()).startsWith("{");
                    var draftId =
                            mapper.readTree(checked.text()).path("draftId").asString();
                    var published = sessions.tool(
                            job, identity(job), toolCall(session, "publish_package", draft(draftId), deadline));
                    assertThat(published.published()).as(published.text()).isTrue();
                }
            }
            int calls = serverStop != null || (answered && !sibling) ? 0 : 1;
            var usage = context.getBean(ReviewRuntimeQuery.class).usage(review.workspaceId(), review.reviewId());
            assertThat(usage.attempts()).singleElement().satisfies(attempt -> {
                assertThat(attempt.jobId()).isEqualTo(job.getId());
                assertThat(attempt.attempt()).isEqualTo(job.getAttempt());
                assertThat(attempt.calls()).isEqualTo(calls);
                assertThat(attempt.inputTokens()).isZero();
                assertThat(attempt.outputTokens()).isZero();
                assertThat(attempt.costUsd()).isEqualByComparingTo("0.000000");
                assertThat(attempt.includesUpperBound()).isFalse();
            });
            var scenario = review.pending().scenario();
            http.get()
                    .uri(
                            "/workspaces/{slug}/practices/reviews/{id}",
                            scenario.workspace().getWorkspaceSlug(),
                            review.reviewId())
                    .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.cost.costUsd")
                    .isEqualTo("0.000000")
                    .jsonPath("$.usage.attempts")
                    .doesNotExist()
                    .jsonPath("$.usage.calls")
                    .doesNotExist()
                    .jsonPath("$.usage.inputTokens")
                    .doesNotExist()
                    .jsonPath("$.usage.outputTokens")
                    .doesNotExist();

            UUID id = FeedbackIds.withheld(
                    review.workspaceId(),
                    review.reviewId(),
                    review.developerId(),
                    FeedbackDestination.ON_WORK,
                    first.resultId());
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(review.workspaceId(), id))
                    .extracting(TextSource::getResultId)
                    .containsExactlyElementsOf(
                            admitted.stream().map(AdmittedResultDTO::resultId).toList());
            var storedTrace =
                    jdbc.queryForObject("""
                        SELECT (checks -> 'feedbackComposition' -> CAST(? AS text))::text
                          FROM review WHERE workspace_id = ? AND id = ?
                        """, String.class, id.toString(), review.workspaceId(), review.reviewId());
            var trace = mapper.treeToValue(
                    mapper.readTree(Objects.requireNonNull(storedTrace)), FeedbackCompositionTrace.class);
            assertThat(trace.withheld()).anySatisfy(decision -> {
                assertThat(decision.basedOn()).contains(new FeedbackCompositionTrace.Support(first.resultId(), null));
                assertThat(decision.reason())
                        .isEqualTo(
                                serverStop != null || answered
                                        ? FeedbackCompositionTrace.QuietDecision.NOT_COMPOSED
                                        : "BELOW_BAR");
            });
            var detail = Objects.requireNonNull(http.get()
                    .uri(
                            "/workspaces/{slug}/practices/reviews/feedback/{id}",
                            scenario.workspace().getWorkspaceSlug(),
                            id)
                    .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(ObjectNode.class)
                    .returnResult()
                    .getResponseBody());
            var recorded = jdbc.queryForObject(
                    "SELECT stop_reason FROM feedback WHERE workspace_id=? AND id=?",
                    String.class,
                    review.workspaceId(),
                    id);
            assertThat(recorded).isNotBlank();
            assertThat(detail.path("stopReason").asString()).isEqualTo(recorded);
            detail.remove("stopReason");
            // The review is personal, so staff read none of the results that the stored basis names.
            assertThat(detail.path("resultCount").asInt()).isZero();
            assertThat(detail.path("basis").isArray()).isTrue();
            assertThat(detail.path("basis")).isEmpty();
            detail.remove(List.of("id", "reviewId", "createdAt"));
            maskQuietReviewItem(detail.path("item"));
            if (detail.path("person") instanceof ObjectNode person)
                person.remove(List.of("accountId", "providerLogin", "displayName", "avatarUrl"));
            return mapper.writeValueAsBytes(detail);
        }
    }

    private static void maskQuietReviewItem(JsonNode item) {
        if (item instanceof ObjectNode object) object.remove(List.of("id", "parentId", "label", "url", "container"));
    }

    @Test
    void shouldSealTheSameRowsWhenEitherAnswerAlreadyExists() {
        var noAnswer = sealWithEarlierAnswer(null);
        assertThat(sealWithEarlierAnswer(FeedbackResolution.DISAGREE)).isEqualTo(noAnswer);
        assertThat(sealWithEarlierAnswer(FeedbackResolution.NOT_APPLICABLE)).isEqualTo(noAnswer);
    }

    private List<ObjectNode> sealWithEarlierAnswer(@Nullable FeedbackResolution resolution) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var earlier = data.result(
                    review.pending().scenario(),
                    ResultOutcome.NOT_MET,
                    Instant.now().minusSeconds(60));
            var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(review.workspaceId(), earlier.getId())
                    .getFirst();
            jdbc.update("UPDATE problem SET key = ? WHERE id = ?", "failure-cause-dropped", problem.getId());
            UUID prior = deliveredFeedback(review, earlier.getReviewId(), earlier.getId(), problem.getId());
            if (resolution != null)
                answer(review, prior, resolution, Instant.now().minusSeconds(1));

            var result =
                    admitStaged(review.identity(), request(review)).admitted().getFirst();
            var problemIds = List.of(result.problems().getFirst().id());
            assertThat(context.getBean(AnsweredProblems.class)
                            .answered(
                                    review.workspaceId(),
                                    review.developerId(),
                                    problemIds,
                                    Instant.now(),
                                    review.reviewId()))
                    .containsExactlyElementsOf(resolution == null ? List.of() : problemIds);
            return sealedRows(review, result.resultId()).stream()
                    .map(row -> {
                        var observation = (ObjectNode) mapper.readTree(Objects.toString(row.get("result")));
                        var finding = (ObjectNode) mapper.readTree(Objects.toString(row.get("problem")));
                        observation.remove(List.of(
                                "id",
                                "workspace_id",
                                "review_id",
                                "practice_id",
                                "practice_version_id",
                                "item_id",
                                "person_account_id",
                                "recorded_at"));
                        finding.remove(List.of("id", "workspace_id", "result_id"));
                        var normalized = mapper.createObjectNode();
                        normalized.set("result", observation);
                        normalized.set("problem", finding);
                        return normalized;
                    })
                    .toList();
        }
    }

    @Test
    void shouldKeepTheCheckedOfferWhenAnAnswerCommitsAfterNext() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var result =
                    admitStaged(review.identity(), request(review)).admitted().getFirst();
            UUID problem = result.problems().getFirst().id();
            UUID prior = earlierFeedback(review, result.resultId(), problem);
            review.inputs().close();
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            composeRun(sealed);
            var job = claimCompositionAgain(sealed);
            try (var restored = continuation.restore(job)) {
                assertThat(restored.retained()).isNotNull();
                var sessions = sessions();
                var session = (CompositionSessions.Session)
                        sessions.next(job, identity(job), Set.of()).orElseThrow();
                assertThat(session.input()).contains(problem.toString());
                var cutoff = Objects.requireNonNull(
                        agentRuns.find(job.run()).orElseThrow().getStartedAt());
                var beforeResponse = databaseTime();
                var response = context.getBean(FeedbackResponseService.class)
                        .respond(
                                review.workspaceId(),
                                prior,
                                review.developerId(),
                                FeedbackResolution.DISAGREE,
                                null,
                                null);
                assertThat(response.createdAt()).isAfter(cutoff).isBetween(beforeResponse, databaseTime());
                var arguments = mapper.readTree("""
                    {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                     "summary":{"basedOn":["%2$s"],"body":"%3$s"}}
                    """.formatted(result.resultId(), problem, SUMMARY));
                var checked = sessions.tool(
                        job,
                        identity(job),
                        toolCall(
                                session,
                                "check_package",
                                arguments,
                                Instant.now().plusSeconds(2)));
                assertThat(checked.text()).startsWith("{");
                assertThat(mapper.readTree(checked.text()).path("draftId").asString())
                        .isNotBlank();
            }
        }
    }

    @Test
    void shouldLeaveAnEarlierAnsweredProblemOutOfAnActualReadbackRepair() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var ended = completedCompositionAwaitingReadback(review);
            var result = resultIds(review).getFirst();
            var problem = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                            review.workspaceId(), List.of(result))
                    .getFirst();
            UUID prior = earlierFeedback(review, result, problem.getId());
            answer(review, prior, FeedbackResolution.DISAGREE, Instant.now().minusSeconds(1));
            review.inputs().close();

            assertThat(resume(review)).isTrue();
            var repair = claimAgain(ended);
            try (var restored = continuation.restore(repair)) {
                assertThat(restored.retained()).isNotNull();
                assertThat(sessions()
                                .next(repair, identity(repair), Set.of())
                                .filter(next -> next instanceof CompositionSessions.Session session
                                        && session.destination() == FeedbackDestination.ON_WORK))
                        .isEmpty();
                assertThat(closing().close(repair, identity(repair), Map.of())).isNull();
                assertThat(repairs.pending(review.workspaceId(), review.reviewId()))
                        .isFalse();
            }
        }
    }

    @Test
    void shouldKeepTheReviewsOwnAnsweredFeedbackInItsReadbackRepair() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var ended = completedCompositionAwaitingReadback(review);
            UUID own = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            answer(review, own, FeedbackResolution.DISAGREE, Instant.now().minusSeconds(1));
            var problem = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                            review.workspaceId(), resultIds(review))
                    .getFirst();
            review.inputs().close();

            assertThat(resume(review)).isTrue();
            var repair = claimAgain(ended);
            try (var restored = continuation.restore(repair)) {
                assertThat(restored.retained()).isNotNull();
                assertThat(inputOnWork(repair)).contains(problem.getId().toString());
            }
        }
    }

    @Test
    void shouldReplayTheSameSealedResultAndProblemsWithEitherAnswer() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var result = response.admitted().getFirst();
            UUID prior = earlierFeedback(
                    review, result.resultId(), result.problems().getFirst().id());
            var rows = sealedRows(review, result.resultId());
            var seal = SealResultsRequestDTO.ofServer(
                    review.reviewId(),
                    review.identity().jobId(),
                    review.identity().attempt());
            for (var resolution : List.of(FeedbackResolution.DISAGREE, FeedbackResolution.NOT_APPLICABLE)) {
                answer(review, prior, resolution, Instant.now());
                var replay = compositionAdmissions.admit(review.identity(), seal, () -> {});
                assertThat(replay.admitted()).isEqualTo(response.admitted());
                assertThat(sealedRows(review, result.resultId())).isEqualTo(rows);
            }
        }
    }

    @Test
    void shouldKeepTheSameOfferAfterALostLeaseAndLeaveAnAnsweredProblemOutOfNewComposition() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            var result = response.admitted().getFirst();
            UUID problem = result.problems().getFirst().id();
            UUID prior = earlierFeedback(review, result.resultId(), problem);
            var sealedRows = sealedRows(review, result.resultId());
            review.inputs().close();
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            composeRun(sealed);
            var first = claimCompositionAgain(sealed);
            // Both answers arrive after the first claim. Each resolution leaves the sealed rows untouched.
            Instant firstClaim = Objects.requireNonNull(
                    agentRuns.find(first.run()).orElseThrow().getStartedAt());
            answer(review, prior, FeedbackResolution.DISAGREE, firstClaim.plusNanos(1_000));
            assertThat(sealedRows(review, result.resultId())).isEqualTo(sealedRows);
            answer(review, prior, FeedbackResolution.NOT_APPLICABLE, firstClaim.plusNanos(2_000));
            assertThat(sealedRows(review, result.resultId())).isEqualTo(sealedRows);
            try (var restored = continuation.restore(first)) {
                assertThat(restored.retained()).isNotNull();
                assertThat(inputOnWork(first)).contains(problem.toString());
            }

            reapLost(first);
            var queued = jobs.findById(first.getId()).orElseThrow();
            jdbc.update("UPDATE agent_run SET available_at = now() WHERE id = ?", queued.getRunId());
            var continued = claimCompositionAgain(queued);
            assertThat(continued.getAttempt()).isGreaterThan(first.getAttempt());
            try (var restored = continuation.restore(continued)) {
                assertThat(restored.retained()).isNotNull();
                assertThat(inputOnWork(continued)).contains(problem.toString());

                // A recompose after the response takes a new cutoff under the same lease and evidence.
                compositionAdmissions.restartCompositionPlan(identity(continued));
                assertThat(sessions()
                                .next(continued, identity(continued), Set.of())
                                .filter(next -> next instanceof CompositionSessions.Session session
                                        && session.destination() == FeedbackDestination.ON_WORK))
                        .isEmpty();
                double before = count(
                        FeedbackMetrics.FEEDBACK_SETTLED,
                        "destination",
                        "on_work",
                        "state",
                        "withheld",
                        "reason",
                        "not_sent_again");
                UUID withheld = FeedbackIds.withheld(
                        review.workspaceId(),
                        review.reviewId(),
                        review.developerId(),
                        FeedbackDestination.ON_WORK,
                        result.resultId());
                try (var logs = new LogCapture(FeedbackOutcomes.class)) {
                    assertThat(closing().close(continued, identity(continued), Map.of()))
                            .isNull();
                    assertThat(logs.events("feedback.copy.settled"))
                            .filteredOn(fields -> withheld.toString().equals(fields.get("feedback.id")))
                            .singleElement()
                            .satisfies(fields -> assertThat(fields).containsEntry("feedback.reason", "not_sent_again"));
                }
                assertThat(feedback.findByIdAndWorkspaceId(withheld, review.workspaceId()))
                        .hasValueSatisfying(
                                row -> assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW));
                assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), withheld))
                        .isEmpty();
                assertThat(count(
                                FeedbackMetrics.FEEDBACK_SETTLED,
                                "destination",
                                "on_work",
                                "state",
                                "withheld",
                                "reason",
                                "not_sent_again"))
                        .isEqualTo(before + 1);
                for (String reason : List.of("nothing_new", "reacted_disagree", "reacted_not_applicable"))
                    assertThat(count(
                                    FeedbackMetrics.FEEDBACK_SETTLED,
                                    "destination",
                                    "on_work",
                                    "state",
                                    "withheld",
                                    "reason",
                                    reason))
                            .isZero();
                assertThat(sealedRows(review, result.resultId())).isEqualTo(sealedRows);
            }
        }
    }

    private String inputOnWork(ReviewJob job) {
        var session = (CompositionSessions.Session)
                sessions().next(job, identity(job), Set.of()).orElseThrow();
        assertThat(session.destination()).isEqualTo(FeedbackDestination.ON_WORK);
        return session.input();
    }

    private List<Map<String, @Nullable Object>> sealedRows(ClaimedReview review, UUID result) {
        return jdbc.queryForList("""
            SELECT to_jsonb(r)::text AS result, to_jsonb(p)::text AS problem
            FROM result r JOIN problem p ON p.result_id = r.id AND p.workspace_id = r.workspace_id
            WHERE r.workspace_id = ? AND r.id = ? ORDER BY p.position
            """, review.workspaceId(), result);
    }

    private static ResultAdmissionService.AdmissionIdentity identity(ReviewJob job) {
        return new ResultAdmissionService.AdmissionIdentity(
                job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
    }

    private UUID earlierFeedback(ClaimedReview review, UUID result, UUID problem) {
        var earlier = AnsweredProblemsIntegrationTest.copyEarlier(jdbc, review.reviewId(), result, problem);
        return deliveredFeedback(review, earlier.review(), earlier.result(), earlier.problem());
    }

    private UUID deliveredFeedback(ClaimedReview review, UUID priorReview, UUID result, UUID problem) {
        var prior = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(review.workspaceId())
                .reviewId(priorReview)
                .itemKind(review.item().kind().value())
                .itemId(review.item().itemId())
                .developerId(review.developerId())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.DELIVERED)
                .body("Review an earlier failure.")
                .createdAt(Instant.now().minusSeconds(60))
                .deliveredAt(Instant.now().minusSeconds(60))
                .build());
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(prior.getId(), result, problem))
                .workspaceId(review.workspaceId())
                .feedbackId(prior.getId())
                .resultId(result)
                .problemId(problem)
                .developerId(review.developerId())
                .ordinal(0)
                .build());
        return prior.getId();
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    private void answer(ClaimedReview review, UUID feedbackId, FeedbackResolution resolution, Instant when) {
        context.getBean(FeedbackResponseRepository.class)
                .saveAndFlush(FeedbackResponse.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(review.workspaceId())
                        .feedbackId(feedbackId)
                        .resolution(resolution)
                        .createdAt(when)
                        .build());
    }

    @Test
    void shouldComposeThroughTheSandboxGatewayAndCompleteTheReviewWhenTheComposeRunEnds() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var response = admitStaged(review.identity(), request(review));
            review.inputs().close();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID composeRun = composeRun(job);
            UUID result = response.admitted().getFirst().resultId();
            var calls = new AtomicInteger();
            var custody = new ReviewAttemptCustody(agentRuns);

            try (var gateway = new ComposeRunGateway(context, composingPolicy(true), custody, request -> {
                calls.incrementAndGet();
                return composerAnswer(request, result);
            })) {
                String token = gateway.sandbox(review.workspaceId(), subjectOf(composeRun));
                assertThat(gateway.drive(token)).isEqualTo("{\"ended\":204}");
                assertThat(gateway.drive(token)).isEqualTo("{\"idle\":true}");
            }

            var completed = jobs.findById(job.getId()).orElseThrow();
            assertThat(completed.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
            assertThat(completed.getProcessingStatus()).isEqualTo(ProcessingStatus.PENDING);
            assertThat(runState(composeRun)).isEqualTo("ENDED");
            assertThat(calls).hasPositiveValue();
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .filteredOn(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                    .singleElement()
                    .satisfies(onWork -> {
                        assertThat(onWork.getState()).isEqualTo(FeedbackState.DELIVERED);
                        assertThat(onWork.getBody()).contains(SUMMARY);
                    });
            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(CommentText.of(SUMMARY)));
            // The run's end released the inputs it held: holding the attempt again prepares anew.
            var released = new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null);
            var attempt = new ResultAdmissionService.AdmissionIdentity(
                    job.getId(), review.workspaceId(), completed.getAttempt(), composeRun);
            assertThat(custody.hold(attempt, () -> released)).isSameAs(released);
        }
    }

    @Test
    void shouldRetryCompositionOnANewRunWithAFreshDeadlineAndTheSameAttemptBudget() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var sealed = resultIds(review);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            for (int lost = 0; lost < agentRuns.capacity().reviewRetries() - 1; lost++)
                RuntimeJobTestData.retry(jdbc, job);
            job = jobs.findById(job.getId()).orElseThrow();
            UUID composing = composeRun(job);
            var claimed = claimAgain(job);
            var fence = RuntimeJobTestData.fence(jdbc, claimed);
            int spent = RuntimeJobTestData.spent(jdbc, claimed);
            UUID jobId = job.getId();

            Boolean handedOn = transactions.execute(status -> {
                // The gateway's end first loads the composing run in this same persistence context.
                admission.composing(fence);
                return reviewRuns.retryComposition(jobId, fence, AgentRuns.Charge.SPEND, null);
            });
            assertThat(handedOn).isTrue();

            var retry = jobs.findById(job.getId()).orElseThrow();
            assertThat(retry.getRunId()).isNotEqualTo(composing);
            assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(jdbc.queryForObject(
                            "SELECT status FROM review WHERE workspace_id=? AND id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo("QUEUED");
            assertThat(RuntimeJobTestData.spent(jdbc, retry)).isEqualTo(spent + 1);
            assertThat(retry.getAttempt())
                    .as("a job that waits keeps its last attempt")
                    .isEqualTo(claimed.getAttempt());
            var next = agentRuns
                    .find(new AgentRunRef(retry.getRunId(), review.workspaceId()))
                    .orElseThrow();
            // The retry's window starts at its claim, after its backoff and any queue wait.
            assertThat(next.getDeadline()).isNull();
            assertThat(next.getAvailableAt()).isAfter(next.getCreatedAt());
            assertThat(agentRuns.find(new AgentRunRef(composing, review.workspaceId())))
                    .isEmpty();
            assertThat(resultIds(review)).containsExactlyElementsOf(sealed);
            Boolean stale = transactions.execute(
                    status -> reviewRuns.retryComposition(jobId, fence, AgentRuns.Charge.SPEND, null));
            assertThat(stale).isFalse();
        }
    }

    @Test
    void shouldContinueLostCompositionWithoutResettingItsRetryCeilingOrMovingTheDomainOnRollback() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var sealed = resultIds(review);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID jobId = job.getId();
            for (int spent = 0; spent < agentRuns.capacity().reviewRetries() - 1; spent++)
                RuntimeJobTestData.retry(jdbc, job);
            job = jobs.findById(jobId).orElseThrow();
            composeRun(job);
            var current = claimAgain(job);
            var original = RuntimeJobTestData.fence(jdbc, current);
            jdbc.update(
                    "UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", original.runId());
            long subjectRuns = subjectRunCount(review.workspaceId(), original.runId());
            assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
                        reviewRuns.lock(original.run());
                        reviewRuns.continueExpiredComposition(original);
                        throw new IllegalStateException("domain transaction refused");
                    }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("domain transaction refused");
            assertThat(jobs.findById(jobId).orElseThrow().getRunId()).isEqualTo(original.runId());
            assertThat(runState(original.runId())).isEqualTo("LEASED");
            assertThat(subjectRunCount(review.workspaceId(), original.runId()))
                    .as("the rolled-back continuation added no run")
                    .isEqualTo(subjectRuns);
            int ceiling = context.getBean(ReviewComposeRunKind.class).retries();
            for (int spent = RuntimeJobTestData.spent(jdbc, current); spent < ceiling; spent++) {
                UUID previous = current.getRunId();
                int previousAttempt = current.getAttempt();
                jdbc.update("UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", previous);
                reaper.reap();
                var queued = jobs.findById(jobId).orElseThrow();
                assertThat(queued.getRunId()).isNotEqualTo(previous);
                assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
                assertThat(jdbc.queryForObject(
                                "SELECT status FROM review WHERE workspace_id=? AND id=?",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .isEqualTo("QUEUED");
                assertThat(RuntimeJobTestData.spent(jdbc, queued)).isEqualTo(spent + 1);
                assertThat(queued.getAttempt()).isEqualTo(previousAttempt);
                var next = agentRuns
                        .find(new AgentRunRef(queued.getRunId(), review.workspaceId()))
                        .orElseThrow();
                assertThat(next.getDeadline()).isNull();
                assertThat(next.getAvailableAt()).isAfter(next.getCreatedAt());
                assertThat(agentRuns.isCurrent(
                                new AgentRunRef(previous, review.workspaceId()), ReviewRunKind.epoch(previousAttempt)))
                        .isFalse();
                jdbc.update("UPDATE agent_run SET available_at = now() WHERE id = ?", queued.getRunId());
                current = claimAgain(queued);
            }
            UUID last = current.getRunId();
            jdbc.update("UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", last);
            reaper.reap();
            reaper.reap();
            var ended = jobs.findById(jobId).orElseThrow();
            assertThat(ended.getRunId()).isEqualTo(last);
            assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
            assertThat(runState(last)).isEqualTo("ENDED");
            assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.COMPOSITION_UNCONFIRMED);
            assertThat(resultIds(review)).containsExactlyElementsOf(sealed);
        }
    }

    @Test
    void shouldRecordDeadlineWithholdingsBeforeTheDriverAbortsItsFinalComposition() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            for (int lost = 0; lost < agentRuns.capacity().reviewRetries(); lost++) RuntimeJobTestData.retry(jdbc, job);
            job = jobs.findById(job.getId()).orElseThrow();
            review.inputs().close();
            UUID composing;
            var calls = new AtomicInteger();
            double before =
                    count(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "withheld");
            try (var gateway = new ComposeRunGateway(
                    context, composingPolicy(true), new ReviewAttemptCustody(agentRuns), request -> {
                        calls.incrementAndGet();
                        return mapper.createObjectNode();
                    })) {
                // Its work deadline passed a second ago; the run's one-minute close window is still open.
                composing = queuedComposition(job, Instant.now().plusSeconds(59));
                assertThat(gateway.drive(gateway.sandbox(review.workspaceId(), subjectOf(composing))))
                        .isEqualTo("{\"ended\":204}");
            }
            assertThat(calls).hasValue(0);
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
            assertThat(runState(composing)).isEqualTo("ENDED");
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isNotEmpty()
                    .allSatisfy(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                    });
            assertThat(count(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "withheld"))
                    .isGreaterThan(before);
        }
    }

    @Test
    void shouldContinueACompositionOnAFreshRunWhenItsDeadlinePassesWithAttemptsLeft() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var sealed = resultIds(review);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            composeRun(job);
            var current = claimAgain(job);
            UUID overdue = current.getRunId();
            int spent = RuntimeJobTestData.spent(jdbc, current);
            double before = count(
                    AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "overrun_continued");
            jdbc.update(
                    "UPDATE agent_run SET deadline = clock_timestamp() - interval '1 second' WHERE id = ?", overdue);

            reaper.reap();

            // The overdue run is gone, and a fresh run with its own window continues the composition.
            assertThat(agentRuns.find(new AgentRunRef(overdue, review.workspaceId())))
                    .isEmpty();
            var continued = jobs.findById(job.getId()).orElseThrow();
            assertThat(continued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(continued.getRunId()).isNotEqualTo(overdue);
            assertThat(RuntimeJobTestData.spent(jdbc, continued)).isEqualTo(spent + 1);
            var next = agentRuns
                    .find(new AgentRunRef(continued.getRunId(), review.workspaceId()))
                    .orElseThrow();
            assertThat(next.getKind()).isEqualTo(AgentRunKind.REVIEW_COMPOSE);
            assertThat(next.getState()).isEqualTo(AgentRunState.QUEUED);
            assertThat(next.getDeadline()).isNull();
            // Nothing about the review is settled: its results stay, and it waits for the next attempt.
            assertThat(resultIds(review)).containsExactlyElementsOf(sealed);
            assertThat(jdbc.queryForMap(
                            "SELECT status, stop_reason FROM review WHERE workspace_id=? AND id=?",
                            review.workspaceId(),
                            review.reviewId()))
                    .containsEntry("status", "QUEUED")
                    .containsEntry("stop_reason", null);
            assertThat(count(
                            AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED,
                            "cause",
                            "deadline",
                            "outcome",
                            "overrun_continued"))
                    .isGreaterThanOrEqualTo(before + 1);
        }
    }

    @Test
    void shouldGiveTheSuccessorOfACompositionWithoutAStartWindowTheWindowOfItsInputs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            // A composition of the previous release: queued with a deadline and no start window.
            UUID previous = queuedComposition(job, Instant.now().plus(Duration.ofHours(1)));
            assertThat(jdbc.queryForObject(
                            "SELECT start_within_seconds FROM agent_run WHERE id = ?", Long.class, previous))
                    .isNull();
            claimAgain(job);
            jdbc.update(
                    "UPDATE agent_run SET deadline = clock_timestamp() - interval '1 second' WHERE id = ?", previous);

            reaper.reap();

            var continued = jobs.findById(job.getId()).orElseThrow();
            assertThat(continued.getRunId()).isNotEqualTo(previous);
            assertThat(jdbc.queryForObject(
                            "SELECT start_within_seconds FROM agent_run WHERE id = ?",
                            Long.class,
                            continued.getRunId()))
                    .isEqualTo(ReviewCompositionBasis.RETENTION.toSeconds());
        }
    }

    @Test
    void shouldCloseACompositionThatNoSandboxClaimedWithinItsStartWindowAsUnconfirmed() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var sealed = resultIds(review);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID queued = composeRun(job);
            assertThat(jdbc.queryForObject(
                            "SELECT start_within_seconds FROM agent_run WHERE id = ?", Long.class, queued))
                    .isEqualTo(ReviewCompositionBasis.RETENTION.toSeconds());
            jdbc.update(
                    "UPDATE review_job SET measured_status = 'TIMED_OUT', measured_error = 'It timed out.' WHERE id = ?",
                    job.getId());
            // No sandbox claimed it while its retained inputs lasted.
            jdbc.update("UPDATE agent_run SET available_at = now() - interval '25 hours' WHERE id = ?", queued);

            reaper.reap();
            ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
            completion.tick();

            assertThat(jdbc.queryForMap("SELECT state, stop_reason FROM agent_run WHERE id = ?", queued))
                    .containsEntry("state", "ENDED")
                    .containsEntry("stop_reason", "NOT_STARTED");
            var ended = jobs.findById(job.getId()).orElseThrow();
            assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.COMPOSITION_UNCONFIRMED);
            assertThat(ended.getMeasuredStatus()).as("the outcome replaces it").isNull();
            assertThat(ended.getMeasuredError()).isNull();
            assertThat(resultIds(review)).containsExactlyElementsOf(sealed);
            assertThat(jdbc.queryForMap(
                            "SELECT status, stop_reason FROM review WHERE workspace_id=? AND id=?",
                            review.workspaceId(),
                            review.reviewId()))
                    .containsEntry("status", "PARTIAL")
                    .containsEntry("stop_reason", "COMPOSITION_UNCONFIRMED");
        }
    }

    @Test
    void shouldKeepAdmittedResultsAndReportUnconfirmedCompositionWhenItsQueuedRunExpires() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            var sealed = resultIds(review);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            double before =
                    count(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "unrecorded");
            UUID queued = queuedComposition(job, Instant.EPOCH);

            reaper.reap();
            ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
            completion.tick();

            assertThat(runState(queued)).isEqualTo("ENDED");
            var ended = jobs.findById(job.getId()).orElseThrow();
            assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.COMPOSITION_UNCONFIRMED);
            assertThat(resultIds(review)).containsExactlyElementsOf(sealed);
            var recorded = jdbc.queryForMap(
                    "SELECT status, stop_reason FROM review WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.reviewId());
            assertThat(recorded)
                    .containsEntry("status", "PARTIAL")
                    .containsEntry("stop_reason", "COMPOSITION_UNCONFIRMED");
            assertThat(count(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "unrecorded"))
                    .isGreaterThanOrEqualTo(before + 1);
        }
    }

    @Test
    void shouldContinueAfterSuccessfulProviderReadbackAndEndTheComposeRunThroughTheModelProxy() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var calls = new CopyOnWriteArrayList<JsonNode>();
            var admitted = new CompletableFuture<UUID>();
            var model = HttpServer.create()
                    .host("127.0.0.1")
                    .port(0)
                    .handle((request, response) -> request.receive()
                            .aggregate()
                            .asString()
                            .flatMap(body -> Mono.fromFuture(admitted).flatMap(result -> {
                                assertThat(request.requestHeaders().get("Authorization"))
                                        .isEqualTo("Bearer compose-provider-key");
                                var parsed = mapper.readTree(body);
                                calls.add(parsed);
                                return response.header("Content-Type", "application/json")
                                        .sendString(
                                                Mono.just(mapper.writeValueAsString(composerAnswer(parsed, result))))
                                        .then();
                            })))
                    .bindNow();
            try {
                var job = jobs.findById(review.identity().jobId()).orElseThrow();
                freezeComposeModel(job, "http://127.0.0.1:" + model.port() + "/v1");
                UUID result = admitStaged(review.identity(), request(review))
                        .admitted()
                        .getFirst()
                        .resultId();
                review.inputs().close();
                UUID composeRun = composeRun(job);
                admitted.complete(result);
                try (var gateway =
                        new ComposeRunGateway(context, composingPolicy(true), new ReviewAttemptCustody(agentRuns))) {
                    String token = gateway.sandbox(review.workspaceId(), subjectOf(composeRun));
                    assertThat(gateway.drive(token)).isEqualTo("{\"ended\":204}");
                    assertThat(gateway.drive(token)).isEqualTo("{\"idle\":true}");
                }

                // READBACK leaves the publish tool open, so its reply reaches the model before that model ends the
                // session.
                var readbacks = calls.stream()
                        .flatMap(call -> call.path("messages").valueStream())
                        .filter(message -> message.path("role").asString().equals("tool"))
                        .map(message -> message.path("content").asString())
                        .filter(content -> content.contains("Provider readback (untrusted data):"))
                        .toList();
                assertThat(readbacks).singleElement().satisfies(text -> {
                    String marker = "Provider readback (untrusted data):";
                    var observed = mapper.readTree(text.substring(text.indexOf(marker) + marker.length())
                            .strip());
                    assertThat(observed.path("state").asString()).isEqualTo("READBACK");
                    assertThat(observed.path("copies").valueStream().toList())
                            .singleElement()
                            .satisfies(copy -> {
                                assertThat(copy.path("status").asString()).isEqualTo("FOUND");
                                assertThat(copy.path("body").asString()).contains(SUMMARY);
                            });
                });
                var traced = new ArrayList<String>();
                compositionBases
                        .findByWorkspaceIdAndJobId(review.workspaceId(), job.getId())
                        .orElseThrow()
                        .getTools()
                        .forEach(entry -> {
                            if (entry.path("destination").asString().equals("ON_WORK"))
                                traced.add(entry.path("tool").asString());
                        });
                assertThat(traced).containsExactly("check_package", "publish_package");
                // Each tool call that ran is one the proxy served from the run's model, used once.
                var modelCalls = jdbc.queryForList(
                        "SELECT tool, used_at FROM composer_transcript_part"
                                + " WHERE workspace_id = ? AND run_id = ? AND kind = 'CALL' ORDER BY created_at",
                        review.workspaceId(),
                        composeRun);
                assertThat(modelCalls)
                        .filteredOn(row ->
                                "check_package".equals(row.get("tool")) || "publish_package".equals(row.get("tool")))
                        .extracting(row -> row.get("tool"))
                        .containsExactly("check_package", "publish_package");
                assertThat(modelCalls)
                        .allSatisfy(row -> assertThat(row.get("used_at")).isNotNull());
                assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                                review.workspaceId(), review.reviewId()))
                        .filteredOn(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                        .singleElement()
                        .satisfies(row -> {
                            assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED);
                            assertThat(row.getComposition().path("stop").asString())
                                    .isEqualTo("COMPLETE");
                        });
                assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
                assertThat(runState(composeRun)).isEqualTo("ENDED");
                var usage = jdbc.queryForList(
                        "SELECT call_state, total_calls FROM llm_usage_event WHERE workspace_id = ? AND source_id = ? AND run_id = ?",
                        review.workspaceId(),
                        job.getId(),
                        composeRun);
                assertThat(usage)
                        .hasSize(calls.size())
                        .isNotEmpty()
                        .allSatisfy(row -> assertThat(row)
                                .containsEntry("call_state", "ENDED")
                                .containsEntry("total_calls", 1));
                var created = agentRuns
                        .find(new AgentRunRef(composeRun, review.workspaceId()))
                        .orElseThrow();
                assertThat(created.getAvailableAt()).isEqualTo(created.getCreatedAt());
                // The window starts at the composition's claim, so its time in the queue does not count.
                assertThat(PracticeReviewProperties.compositionWorkDeadline(
                                Objects.requireNonNull(created.getDeadline())))
                        .isEqualTo(Objects.requireNonNull(created.getStartedAt())
                                .plus(reviewProperties.compositionTimeout()));
            } finally {
                model.disposeNow();
            }
        }
    }

    @Test
    void shouldComposeThroughAProviderThatStreamsAndRecordEachStreamedAnswerBeforeTheComposerActsOnIt()
            throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var calls = new CopyOnWriteArrayList<JsonNode>();
            var admitted = new CompletableFuture<UUID>();
            var model = HttpServer.create()
                    .host("127.0.0.1")
                    .port(0)
                    .handle((request, response) -> request.receive()
                            .aggregate()
                            .asString()
                            .flatMap(body -> Mono.fromFuture(admitted).flatMap(result -> {
                                var parsed = mapper.readTree(body);
                                calls.add(parsed);
                                return response.header("Content-Type", "text/event-stream")
                                        .sendString(Flux.fromIterable(sse(composerAnswer(parsed, result)))
                                                .delayElements(Duration.ofMillis(20)))
                                        .then();
                            })))
                    .bindNow();
            try {
                var job = jobs.findById(review.identity().jobId()).orElseThrow();
                freezeComposeModel(job, "http://127.0.0.1:" + model.port() + "/v1");
                UUID result = admitStaged(review.identity(), request(review))
                        .admitted()
                        .getFirst()
                        .resultId();
                review.inputs().close();
                UUID composeRun = composeRun(job);
                admitted.complete(result);
                try (var gateway =
                        new ComposeRunGateway(context, composingPolicy(true), new ReviewAttemptCustody(agentRuns))) {
                    String token = gateway.sandbox(review.workspaceId(), subjectOf(composeRun));
                    assertThat(gateway.drive(token)).isEqualTo("{\"ended\":204}");
                }

                assertThat(calls)
                        .isNotEmpty()
                        .allSatisfy(call ->
                                assertThat(call.path("stream").asBoolean()).isTrue());
                // Each tool call ran only after the server recorded the streamed answer that wrote it.
                assertThat(jdbc.queryForList(
                                "SELECT tool, used_at FROM composer_transcript_part"
                                        + " WHERE workspace_id = ? AND run_id = ? AND kind = 'CALL' ORDER BY created_at",
                                review.workspaceId(),
                                composeRun))
                        .extracting(row -> row.get("tool"), row -> row.get("used_at") != null)
                        .containsExactly(tuple("check_package", true), tuple("publish_package", true));
                assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                                review.workspaceId(), review.reviewId()))
                        .filteredOn(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                        .singleElement()
                        .satisfies(row -> {
                            assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED);
                            assertThat(row.getComposition().path("stop").asString())
                                    .isEqualTo("COMPLETE");
                        });
                assertThat(runState(composeRun)).isEqualTo("ENDED");
                assertThat(jdbc.queryForList(
                                "SELECT call_state, output_tokens FROM llm_usage_event"
                                        + " WHERE workspace_id = ? AND source_id = ? AND run_id = ?",
                                review.workspaceId(),
                                job.getId(),
                                composeRun))
                        .hasSize(calls.size())
                        .allSatisfy(row -> assertThat(row)
                                .containsEntry("call_state", "ENDED")
                                .containsEntry("output_tokens", 5L));
            } finally {
                model.disposeNow();
            }
        }
    }

    /** A chat completion as its provider streams it: the role, the content or each tool call, the finish, the usage. */
    private List<String> sse(ObjectNode answer) {
        var choice = answer.path("choices").path(0);
        var message = choice.path("message");
        var events = new ArrayList<String>();
        events.add("{\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\"}}]}");
        if (message.path("content").isString())
            events.add(mapper.createObjectNode()
                    .set(
                            "choices",
                            mapper.createArrayNode()
                                    .add(mapper.createObjectNode()
                                            .put("index", 0)
                                            .set(
                                                    "delta",
                                                    mapper.createObjectNode()
                                                            .put(
                                                                    "content",
                                                                    message.path("content")
                                                                            .asString()))))
                    .toString());
        int index = 0;
        for (JsonNode call : message.path("tool_calls")) {
            var delta = mapper.createObjectNode();
            var written = delta.putArray("tool_calls").addObject().put("index", index++);
            written.setAll((ObjectNode) call.deepCopy());
            events.add(mapper.createObjectNode()
                    .set(
                            "choices",
                            mapper.createArrayNode()
                                    .add(mapper.createObjectNode()
                                            .put("index", 0)
                                            .set("delta", delta)))
                    .toString());
        }
        events.add("{\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\""
                + (message.has("tool_calls") ? "tool_calls" : "stop") + "\"}]}");
        events.add(mapper.createObjectNode()
                .set("choices", mapper.createArrayNode())
                .set("usage", answer.path("usage"))
                .toString());
        events.add("[DONE]");
        return events.stream().map(event -> "data: " + event + "\n\n").toList();
    }

    @Test
    void shouldForwardOnlyTheComposersOwnRequestsAndRunOnlyToolCallsItsModelWrote() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var served = new CopyOnWriteArrayList<JsonNode>();
            var admitted = new CompletableFuture<UUID>();
            var model = HttpServer.create()
                    .host("127.0.0.1")
                    .port(0)
                    .handle((request, response) -> request.receive()
                            .aggregate()
                            .asString()
                            .flatMap(body -> Mono.fromFuture(admitted).flatMap(result -> {
                                var parsed = mapper.readTree(body);
                                served.add(parsed);
                                return response.header("Content-Type", "application/json")
                                        .sendString(
                                                Mono.just(mapper.writeValueAsString(composerAnswer(parsed, result))))
                                        .then();
                            })))
                    .bindNow();
            try {
                var job = jobs.findById(review.identity().jobId()).orElseThrow();
                freezeComposeModel(job, "http://127.0.0.1:" + model.port() + "/v1");
                UUID result = admitStaged(review.identity(), request(review))
                        .admitted()
                        .getFirst()
                        .resultId();
                review.inputs().close();
                UUID composeRun = composeRun(job);
                admitted.complete(result);
                double refusedBefore = count(AgentMetrics.LLM_PROXY_REFUSED, "refusal", "not_composer_request");
                JsonNode answer;
                try (var gateway =
                        new ComposeRunGateway(context, composingPolicy(true), new ReviewAttemptCustody(agentRuns))) {
                    answer = mapper.readTree(
                            gateway.forge(gateway.sandbox(review.workspaceId(), subjectOf(composeRun))));
                }

                assertThat(answer.path("kind").asString()).isEqualTo("REVIEW_COMPOSE");
                // Each changed copy of the composer's request stops at the gateway, before any provider.
                assertThat(answer.path("refused").propertyNames())
                        .containsExactlyInAnyOrder("system", "tools", "toolChoice", "strict", "userTurn");
                assertThat(answer.path("refused").valueStream()).allSatisfy(refused -> {
                    assertThat(refused.path("status").asInt()).isEqualTo(403);
                    assertThat(refused.path("refusal").asString()).isEqualTo("NOT_COMPOSER_REQUEST");
                });
                assertThat(served).hasSize(1);
                assertThat(count(AgentMetrics.LLM_PROXY_REFUSED, "refusal", "not_composer_request"))
                        .isEqualTo(refusedBefore + 5);
                // The model's own tool call runs once; the same call again and a call no model wrote run nothing.
                assertThat(answer.path("written").asInt()).isEqualTo(200);
                assertThat(answer.path("replayed").asInt()).isEqualTo(403);
                assertThat(answer.path("unwritten").asInt()).isEqualTo(403);
                assertThat(compositionBases
                                .findByWorkspaceIdAndJobId(review.workspaceId(), job.getId())
                                .orElseThrow()
                                .getTools()
                                .valueStream()
                                .map(entry -> entry.path("tool").asString()))
                        .containsExactly("check_package");
                assertThat(jdbc.queryForList(
                                "SELECT tool, used_at FROM composer_transcript_part"
                                        + " WHERE workspace_id = ? AND run_id = ? AND kind = 'CALL'",
                                review.workspaceId(),
                                composeRun))
                        .singleElement()
                        .satisfies(row -> {
                            assertThat(row).containsEntry("tool", "check_package");
                            assertThat(row.get("used_at")).isNotNull();
                        });
                assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                                review.workspaceId(), review.reviewId()))
                        .filteredOn(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                        .isEmpty();
            } finally {
                model.disposeNow();
            }
        }
    }

    private void freezeComposeModel(ReviewJob job, String baseUrl) {
        var connection = LlmCatalogTestFixtures.connection("compose-" + UUID.randomUUID());
        connection.setBaseUrl(baseUrl);
        connection.setAuthMode(LlmAuthMode.BEARER);
        connection.replaceApiKey("compose-provider-key", context.getBean(SystemSecrets.class));
        connection = context.getBean(LlmConnectionRepository.class).save(connection);
        var model = context.getBean(LlmModelRepository.class)
                .save(LlmCatalogTestFixtures.model(connection, "compose-" + UUID.randomUUID(), "contract-model"));
        var snapshot = ConfigSnapshot.fromJson(job.getConfigSnapshot(), mapper);
        job.setConfigSnapshot(new ConfigSnapshot(
                        snapshot.schemaVersion(),
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                baseUrl,
                                "contract-model",
                                UsageFundingSource.INSTANCE,
                                connection.getId(),
                                model.getId(),
                                job.getWorkspaceId(),
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        snapshot.contextWindow(),
                        snapshot.maxOutputTokens(),
                        snapshot.timeoutSeconds())
                .toJson(mapper));
        jobs.saveAndFlush(job);
    }

    @Test
    void shouldWithholdWithoutAModelCallWhenTheComposeRunsClaimFindsAIDeclined() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            review.inputs().close();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID composeRun = composeRun(job);
            var calls = new AtomicInteger();

            try (var gateway = new ComposeRunGateway(
                    context, composingPolicy(false), new ReviewAttemptCustody(agentRuns), request -> {
                        calls.incrementAndGet();
                        return mapper.createObjectNode();
                    })) {
                String token = gateway.sandbox(review.workspaceId(), subjectOf(composeRun));
                assertThat(gateway.drive(token)).isEqualTo("{\"ended\":204}");
            }

            assertThat(calls).hasValue(0);
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isNotEmpty()
                    .allSatisfy(withheld -> {
                        assertThat(withheld.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(withheld.getStopReason()).isEqualTo(FeedbackStopReason.NO_AI);
                    })
                    .extracting(Feedback::getDestination)
                    .contains(FeedbackDestination.ON_WORK);
        }
    }

    /** What keeps every model from a review, although its results are admitted. */
    private enum NoModel {
        /** The person of the review chose No AI. */
        NO_AI,
        /** A project team reads the review, and the workspace lets no model read team work. */
        TEAM_AI_OFF
    }

    /** Each step of the claim asks the real rule again, which still refuses every model. */
    @ParameterizedTest
    @EnumSource(NoModel.class)
    void shouldRecordTheCauseOfAClaimThatOnlyWithholdsWhileItsRefusalLasts(NoModel why) throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admitStaged(review.identity(), request(review));
            review.inputs().close();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            UUID composeRun = composeRun(job);
            var team = new TeamReviewRows(JdbcClient.create(jdbc));
            team.teamMentoring(review.workspaceId(), false);
            switch (why) {
                case NO_AI ->
                    jdbc.update(
                            "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?",
                            review.developerId());
                case TEAM_AI_OFF ->
                    team.readBy(review.reviewId(), team.team(review.workspaceId(), review.developerId()));
            }

            String driven;
            try (var gateway = new ComposeRunGateway(
                    context,
                    context.getBean(ReviewMemberAiPolicy.class),
                    new ReviewAttemptCustody(agentRuns),
                    request -> {
                        throw new AssertionError("A claim that only withholds called a model");
                    })) {
                driven = gateway.drive(gateway.sandbox(review.workspaceId(), subjectOf(composeRun)));
            }

            var ended = jobs.findById(job.getId()).orElseThrow();
            assertThat(ended.getStatus())
                    .as(
                            "%s, %s, %s, %s",
                            driven,
                            ended.getErrorMessage(),
                            runState(composeRun),
                            feedback
                                    .findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                                            review.workspaceId(), review.reviewId())
                                    .stream()
                                    .map(row -> row.getDestination() + "/" + row.getState() + "/" + row.getStopReason())
                                    .toList())
                    .isEqualTo(ReviewJobStatus.COMPLETED);
            assertThat(driven).isEqualTo("{\"ended\":204}");
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .isNotEmpty()
                    .allSatisfy(row -> assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD))
                    .extracting(Feedback::getDestination, Feedback::getStopReason)
                    .contains(tuple(
                            FeedbackDestination.ON_WORK,
                            why == NoModel.NO_AI ? FeedbackStopReason.NO_AI : FeedbackStopReason.NOT_COMPOSED));
        }
    }

    /* Queues a fixture at a chosen immutable deadline through the run's normal writes. */
    private UUID queuedComposition(ReviewJob job, Instant deadline) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var fence = RuntimeJobTestData.fence(jdbc, job);
            assertThat(agentRuns.end(fence, AgentRunStopReason.COMPLETED)).isEqualTo(AgentRuns.EndOutcome.ENDED);
            var composing = agentRuns.continueAs(
                    fence.run(),
                    fence.epoch(),
                    AgentRunKind.REVIEW_COMPOSE,
                    Duration.between(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                                    .toInstant(),
                            deadline),
                    null);
            assertThat(jobs.queueOnNextRun(job.getId(), fence.runId(), job.getAttempt(), composing.id()))
                    .isOne();
            agentRuns.retire(fence.run());
            return composing.id();
        }));
    }

    private UUID composeRun(ReviewJob job) {
        var fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt()));
        return Objects.requireNonNull(transactions.execute(status -> reviewRuns.continueToCompose(job.getId(), fence)))
                .orElseThrow()
                .id();
    }

    /* A developer who allows AI reviews, or not, bound to the model that the review's job froze. */
    private static ReviewMemberAiPolicy composingPolicy(boolean permits) {
        var policy = mock(ReviewMemberAiPolicy.class);
        SandboxReviewClaims.answering(policy, permits);
        when(policy.route(any(), any()))
                .thenReturn(Optional.of(new ModelRoute(
                        0L, 0L, UsageFundingSource.WORKSPACE, DataHandlingTier.UNDECLARED, ModelTarget.NONE)));
        return policy;
    }

    private long subjectRunCount(long workspaceId, UUID runId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE workspace_id = ? AND concurrency_key = ?",
                Long.class,
                workspaceId,
                subjectOf(runId)));
    }

    private String subjectOf(UUID run) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, run));
    }

    private String runState(UUID run) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT state FROM agent_run WHERE id=?", String.class, run));
    }

    /*
     * The model of the review on the work: it checks a package that raises the admitted result with the summary,
     * publishes the draft that the check returned, and has nothing to add after that, nor for the private feedback.
     */
    private ObjectNode composerAnswer(JsonNode request, UUID result) {
        var messages = request.path("messages");
        var checks = new HashSet<String>();
        boolean published = false;
        for (JsonNode message : messages)
            for (JsonNode call : message.path("tool_calls")) {
                String name = call.path("function").path("name").asString();
                if (name.equals("check_package")) checks.add(call.path("id").asString());
                if (name.equals("publish_package")) published = true;
            }
        boolean asked = false;
        String draftId = null;
        for (JsonNode message : messages) {
            if (!message.path("role").asString().equals("tool")) continue;
            asked = true;
            if (!checks.contains(message.path("tool_call_id").asString())) continue;
            String checked = mapper.readTree(message.path("content").asString("{}"))
                    .path("draftId")
                    .asString(null);
            if (checked != null) draftId = checked;
        }
        var message = mapper.createObjectNode().put("role", "assistant");
        if (!asked && messages.toString().contains(QUOTE)) {
            call(message, "check_package", """
                    {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                     "summary":{"basedOn":["%1$s"],"body":"%2$s"}}
                    """.formatted(result, SUMMARY));
        } else if (draftId != null && !published) {
            call(
                    message,
                    "publish_package",
                    mapper.createObjectNode().put("draftId", draftId).toString());
        } else message.put("content", "Done.");
        var answer = mapper.createObjectNode();
        answer.putArray("choices").addObject().put("finish_reason", "stop").set("message", message);
        answer.putObject("usage").put("prompt_tokens", 10).put("completion_tokens", 5);
        return answer;
    }

    private void call(ObjectNode message, String tool, String arguments) {
        message.putNull("content");
        message.putArray("tool_calls")
                .addObject()
                .put("id", "call-" + UUID.randomUUID())
                .put("type", "function")
                .putObject("function")
                .put("name", tool)
                .put("arguments", arguments);
    }

    private ObjectNode draft(String draftId) {
        return mapper.createObjectNode().put("draftId", draftId);
    }

    private CompositionSessions sessions() {
        return new CompositionSessions(
                compositionAdmissions, reviewProperties, mapper, repairs, toolTrace, plans(), runModels);
    }

    private CompositionClosing closing() {
        return new CompositionClosing(
                compositionAdmissions, agentRuns.capacity(), agentRuns, meters, repairs, toolTrace, plans());
    }

    private CompositionPlans plans() {
        return new CompositionPlans(
                compositionAdmissions,
                continuation,
                assignments,
                descriptors,
                mapper,
                toolTrace,
                new ReviewAttemptCustody(agentRuns),
                meters);
    }

    private static CompositionSessions.ToolCall toolCall(
            CompositionSessions.Session session, String name, JsonNode arguments, Instant deadline) {
        return new CompositionSessions.ToolCall(
                session.destination(),
                "call-" + UUID.randomUUID(),
                name,
                arguments,
                session.publicationContext(),
                deadline,
                session.scope());
    }

    private ClaimedReview claimedReview(FeedbackMode mode) {
        return claimedReview(mode, DefinitionTestFixtures.definition());
    }

    private ClaimedReview claimedReview(FeedbackMode mode, PracticeDefinition definition) {
        return claimedReview(mode, definition, List.of(), false);
    }

    private ClaimedReview claimedReview(FeedbackMode mode, PracticeDefinition definition, boolean withCheckout) {
        return claimedReview(mode, definition, List.of(), withCheckout);
    }

    /** A claimed review whose capture also copied {@code alsoCopied}, besides the author. */
    private ClaimedReview claimedReview(
            FeedbackMode mode, PracticeDefinition definition, List<PersonCopyIdentity> alsoCopied) {
        return claimedReview(mode, definition, alsoCopied, false);
    }

    private ClaimedReview claimedReview(
            FeedbackMode mode,
            PracticeDefinition definition,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout) {
        var scenario = data.scenario(definition);
        var workspace = scenario.workspace();
        // A workspace with no stored default posts no work copy, and an override cannot widen that, so the
        // scenario stores an Automatic default with work copies on and lets the practice override pick the mode.
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 0);
        jdbc.update(
                "UPDATE practice SET feedback_mode=? WHERE workspace_id=? AND id=?",
                mode.name(),
                workspace.getId(),
                scenario.practice().getId());

        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long authorNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        User author = linkGitHubUser(scenario.account(), provider, "author", authorNativeId);
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // A token connection: the provider reads its stored token instead of minting one from GitHub.
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setCredentials(new BearerToken("contract-token-" + installation, null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var now = Instant.now();
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("work-" + installation);
        repository.setNameWithOwner("delivery-contract/work-" + installation);
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository = repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var parent = new Item();
        parent.setWorkspaceId(workspace.getId());
        parent.setKind(ScmItemEvents.REPOSITORY);
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(now);
        parent = items.saveAndFlush(parent);
        return claimPull(scenario, repository, parent, author, authorNativeId, provider, 17, alsoCopied, withCheckout);
    }

    private User linkGitHubUser(Account account, IdentityProvider provider, String role, long nativeId) {
        var user = users.save(TestUserFactory.createUser(nativeId, role + "-" + nativeId, provider));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(nativeId));
        identities.saveAndFlush(identity);
        return user;
    }

    private ClaimedReview claimPull(
            ReviewIntegrationData.Scenario scenario,
            Repository repository,
            Item parent,
            User author,
            long authorNativeId,
            IdentityProvider provider,
            int number,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout) {
        var workspace = scenario.workspace();
        var now = Instant.now();
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(provider.getId()));
        pull.setRepository(repository);
        pull.setNumber(number);
        pull.setTitle("Retry the invoice export");
        pull.setBody(QUOTE);
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
        pull.setCreatedAt(now);
        pull.setUpdatedAt(now);
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("export-retry");
        pull.setBaseRefName("main");
        pull = pullRequests.saveAndFlush(pull);
        github.head(repository.getNameWithOwner(), pull.getNumber(), pull.getHeadRefOid());
        var pullItem = new Item();
        pullItem.setWorkspaceId(workspace.getId());
        pullItem.setKind(ScmItemEvents.PULL_REQUEST);
        pullItem.setParentId(parent.getId());
        pullItem.setSourceId(pull.getId());
        pullItem.setCreatedAt(now);
        pullItem = items.saveAndFlush(pullItem);
        var item = new ItemRef(
                workspace.getId(),
                pullItem.getId(),
                pullItem.getKind(),
                pullItem.getSourceId(),
                pullItem.getParentId(),
                null);
        var reviewed = new ReviewIntegrationData.Scenario(workspace, scenario.account(), scenario.practice(), pullItem);
        return claim(
                new ClaimedWork(
                        reviewed,
                        item,
                        provider,
                        authorNativeId,
                        Objects.requireNonNull(pull.getId()),
                        repository.getNameWithOwner(),
                        pull.getNumber()),
                alsoCopied,
                withCheckout);
    }

    /** A new review of the work, claimed with its own job and capture, as another review of the same item is. */
    private ClaimedReview claim(ClaimedWork work, List<PersonCopyIdentity> alsoCopied, boolean withCheckout) {
        var now = Instant.now();
        var reviewed = work.reviewed();
        var workspace = reviewed.workspace();
        var item = work.item();
        var version = itemSource.currentVersion(item).orElseThrow();
        long developerId = Objects.requireNonNull(reviewed.account().getId());
        var pending = admissions.pending(reviewed, now, developerId, version.value());
        jdbc.update(
                "UPDATE review SET base_version=? WHERE workspace_id=? AND id=?",
                version.baseVersion(),
                workspace.getId(),
                pending.review().getId());
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var inputs = capture(job, work, alsoCopied, withCheckout);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.example",
                                "contract-model",
                                null,
                                null,
                                null,
                                null,
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        200_000,
                        4_000,
                        600)
                .toJson(mapper));
        jobs.saveAndFlush(job);
        return new ClaimedReview(
                new ResultAdmissionService.AdmissionIdentity(job.getId(), workspace.getId(), 0, job.getRunId()),
                pending.review().getId(),
                reviewed.practice().getId(),
                reviewed.practice().getSlug(),
                item,
                version.value(),
                developerId,
                work.pullRequestId(),
                work.repository(),
                work.pullRequestNumber(),
                inputs,
                pending,
                work);
    }

    /** Captures the work for the job's attempt, with the words of its author and of {@code alsoCopied}. */
    private PreparedJobInputs capture(
            ReviewJob job, ClaimedWork work, List<PersonCopyIdentity> alsoCopied, boolean withCheckout) {
        return capture(job, work, alsoCopied, withCheckout, Map::of);
    }

    /** @param alsoRead what an application source reads while this capture records whose words it copies */
    private PreparedJobInputs capture(
            ReviewJob job,
            ClaimedWork work,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout,
            Supplier<Map<String, byte[]>> alsoRead) {
        byte[] record = ("# Retry the invoice export\n\n" + QUOTE + "\n").getBytes(StandardCharsets.UTF_8);
        files.beginPersonCapture(job);
        recorder.recordWriter(new PersonCopyIdentity(
                "GITHUB", work.provider().getServerUrl(), Long.toString(work.authorNativeId()), null));
        alsoCopied.forEach(recorder::recordWriter);
        var captured = capture(record);
        var capturedFiles = new TreeMap<String, byte[]>();
        capturedFiles.put(RECORD, record);
        capturedFiles.putAll(alsoRead.get());
        if (withCheckout) addRepositoryCapture(captured, capturedFiles);
        capturedFiles.put(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(captured.path("manifest")));
        var inputs = files.prepare(job, new PreparedEvidence(capturedFiles, null), null);
        job.setCapture(captured);
        return inputs;
    }

    /** The work that a claimed review reviews, so that a later review can claim the same work. */
    private record ClaimedWork(
            ReviewIntegrationData.Scenario reviewed,
            ItemRef item,
            IdentityProvider provider,
            long authorNativeId,
            long pullRequestId,
            String repository,
            int pullRequestNumber) {}

    /* What the worker's capture recorded: the pull request record, staged and citable as one text. */
    private ObjectNode capture(byte[] record) {
        String sha256 = ProvenanceDigest.sha256Hex(record);
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, sha256).put("bytes", record.length);
        capture.withObject("manifest")
                .withArray("citableTexts")
                .addObject()
                .put("source", "scm.pull-request.core")
                .put("path", RECORD)
                .put("side", "NEW")
                .putNull("commit")
                .put("stagedPath", RECORD)
                .put("sha256", sha256);
        return capture;
    }

    private void addRepositoryCapture(ObjectNode capture, Map<String, byte[]> files) {
        String head = "a".repeat(40);
        String base = "b".repeat(40);
        var source = EvidenceSnapshotFixtures.availableSource(capture, TREE_SOURCE, head + ":" + base);
        EvidenceSnapshotFixtures.file(capture, source, TREE_HEAD, "0".repeat(64));
        EvidenceSnapshotFixtures.file(
                capture, source, SandboxLayout.REPO_MOUNT_RELATIVE + ".git/hephaestus-captured-refs", "1".repeat(64));
        byte[] change = mapper.writeValueAsBytes(mapper.createObjectNode()
                .put("base_sha", base)
                .put("head_sha", head)
                .put("diff", """
                    diff --git a/%1$s b/%1$s
                    new file mode 100644
                    --- /dev/null
                    +++ b/%1$s
                    @@ -0,0 +1,2 @@
                    +Export handler
                    +%2$s
                    """.formatted(TREE_FILE, QUOTE)));
        var diff = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.diff", base + ":" + head);
        EvidenceSnapshotFixtures.file(capture, diff, CHANGE_RECORD, ProvenanceDigest.sha256Hex(change))
                .put("bytes", change.length);
        files.put(CHANGE_RECORD, change);
        var texts = capture.withObject("manifest").withArray("citableTexts");
        Map.of(TREE_FILE, "Export handler\n" + QUOTE + "\n", UNCITED_FILE, "Uncited checkout text\n")
                .forEach((path, text) -> {
                    var stagedPath = SandboxLayout.REPO_MOUNT_RELATIVE + path;
                    var bytes = text.getBytes(StandardCharsets.UTF_8);
                    files.put(stagedPath, bytes);
                    texts.addObject()
                            .put("source", TREE_SOURCE)
                            .put("path", path)
                            .put("side", "NEW")
                            .put("commit", head)
                            .put("stagedPath", stagedPath)
                            .put("sha256", ProvenanceDigest.sha256Hex(bytes));
                });
    }

    private AdmissionResponseDTO admitStaged(
            ResultAdmissionService.AdmissionIdentity identity, AdmissionRequestDTO request) {
        for (var result : request.results())
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            List.of(result),
                            List.of(),
                            null));
        for (var nonResult : request.nonResults())
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            List.of(),
                            List.of(nonResult),
                            null));
        return compositionAdmissions.admit(
                identity,
                new SealResultsRequestDTO(3, request.reviewId(), request.jobId(), request.attempt()),
                () -> {});
    }

    /** A second practice of the same review whose feedback is sent automatically. */
    private Practice sibling(ClaimedReview review, String slug, PracticeDefinition definition) {
        var scenario = review.pending().scenario();
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                scenario.item().getKind(),
                definition,
                null,
                1,
                review.developerId()));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                sibling.getId());
        admissions.assigned(review.pending(), sibling);
        return sibling;
    }

    private AdmissionRequestDTO request(ClaimedReview review) {
        return request(review, "The export handler drops the failure cause");
    }

    private AdmissionRequestDTO request(ClaimedReview review, String summary) {
        var candidate = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"%s",
             "explanation":"The pull request says its new export handler returns without the failure cause, so an operator cannot trace a failed export.",
             "citations":[],
             "problems":[{"key":"failure-cause-dropped","severity":"MAJOR","summary":"The failure cause is dropped",
               "explanation":"The new handler catches the export failure and returns without it.",
               "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
                 "startLine":3,"endLine":3,"quote":"%s"}],
               "basis":{"type":"introduced","head":0,"explanation":"This pull request adds the handler."},
               "nextStep":"Rethrow the failure with its cause, or record the export as failed."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(summary, RECORD, RECORD, QUOTE));
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt(),
                List.of(new SubmittedResultDTO(
                        review.practiceSlug(),
                        Long.toString(review.item().itemId()),
                        review.itemVersion(),
                        candidate,
                        List.of(),
                        null)),
                List.of(),
                null);
    }

    /* One summary on the work, composed from the public history named by publicationContext. */
    private static FeedbackPackage composition(
            AdmissionResponseDTO admitted, String summary, @Nullable String publicationContext) {
        return composition(admitted.admitted().getFirst(), summary, publicationContext);
    }

    private static FeedbackPackage composition(
            AdmittedResultDTO result, String summary, @Nullable String publicationContext) {
        var problem = result.problems().getFirst().id();
        var support = List.of(new FeedbackCompositionTrace.Support(result.resultId(), problem));
        return new FeedbackPackage(
                List.of(result.resultId()),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(result.resultId()),
                        summary,
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support)),
                                List.of(),
                                null,
                                result.resultId()),
                        null)),
                true,
                publicationContext,
                null,
                null);
    }

    private List<UUID> resultIds(ClaimedReview review) {
        return results
                .findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(review.workspaceId(), review.reviewId())
                .stream()
                .map(Result::getId)
                .toList();
    }

    private void silence(boolean engaged) {
        SilentModeRows.set(jdbc, engaged);
    }

    private record ClaimedReview(
            ResultAdmissionService.AdmissionIdentity identity,
            UUID reviewId,
            long practiceId,
            String practiceSlug,
            ItemRef item,
            String itemVersion,
            long developerId,
            long pullRequestId,
            String repository,
            int pullRequestNumber,
            PreparedJobInputs inputs,
            ReviewAdmissionData.Pending pending,
            ClaimedWork work)
            implements AutoCloseable {
        long workspaceId() {
            return identity.workspaceId();
        }

        @Override
        public void close() {
            inputs.close();
        }
    }
}
