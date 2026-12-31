package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.internal.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventClaimers;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventNotifications;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupMemberSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.GitLabRepositorySync;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.api.ConnectionHealth;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncJobDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncJobProgressDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class GitLabWorkspaceEventRoutingIntegrationTest extends BaseIntegrationTest {

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("gitlab.lrz.de", OfflineNetwork.PUBLIC_ADDRESS);
    }

    private static final String SERVER_URL = "https://gitlab.lrz.de";
    private static final String GROUP = "hephaestustest";
    private static final String REPOSITORY = "hephaestustest/demo-repository";
    private static final Long NATIVE_ISSUE_ID = 422296L;
    private static final Long NATIVE_NOTE_ID = 4406174L;
    private static final long GROUP_ID = 42L;
    private static final long OTHER_GROUP_ID = 777L;
    private static final long WEBHOOK_ID = 99L;
    private static final String NESTED_PROJECT = "hephaestustest/test-subgroup/nested-demo";
    private static final long NESTED_PROJECT_ID = 777L;
    private static final long SUBGROUP_ID = 319723L;
    private static final long MEMBER_USER_ID = 90001L;
    private static final long REPOSITORY_NATIVE_ID = 246765L;
    private static final int MERGE_REQUEST_IID = 2;
    private static final String HOOK_MERGE_COMMIT = "b186370e62e2ae348df64fb187c13aff4008457b";
    private static final Instant MERGED_AT = Instant.parse("2026-01-31T18:04:07Z");
    private static final int CLOSED_ISSUE_IID = 5;

    /** The test profile's executor drops connect-time initialization; these tests run it. */
    @TestBean(name = "monitoringExecutor")
    private @Nullable ThreadPoolTaskExecutor monitoringExecutor;

    static ThreadPoolTaskExecutor monitoringExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("test-monitoring-");
        executor.initialize();
        return executor;
    }

    // Discovery and group members are the only GitLab sync services that the scope sync uses here.
    @MockitoBean
    private GitLabGroupSyncService groupSync;

    // A plain mock: every other bean keeps the real service.
    private final GitLabGroupMemberSyncService groupMemberSync = mock(GitLabGroupMemberSyncService.class);

    @MockitoBean
    private GitLabWebhookClient gitLabWebhookClient;

    @MockitoBean
    private GitLabTokenRotationClient gitLabTokenRotationClient;

    @MockitoBean
    private GitLabDeletionSweepService deletionSweepService;

    @MockitoBean
    private GitLabMergeRequestReadinessReader readinessReader;

    @MockitoBean
    private GitLabClosingIssueClient closingIssueClient;

    @MockitoBean
    private GitLabDiscussionSyncService discussionSyncService;

    @MockitoSpyBean
    private GitLabProjectSyncService projectSyncService;

    @MockitoSpyBean
    private GitLabClient gitlab;

    @MockitoSpyBean
    private GitLabTeamSyncService teamSyncService;

    @MockitoSpyBean
    private GitLabUserService gitLabUserService;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private SyncStatusService syncStatusService;

    @Autowired
    private WebhookIngestPipeline webhookPipeline;

    @Autowired
    private ProviderEventConsumer eventConsumer;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private ProviderEventNotifications eventNotifications;

    /** The server's claimers handle what the receiver stores, as in production. */
    private @Nullable ProviderEventClaimers claimers;

    @Autowired
    private JdbcTemplate eventJdbc;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private ConnectionProblemRecorder connectionProblems;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IssueCommentRepository issueCommentRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private SharedEventRecorder scmEvents;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GitLabRepositoryMonitors repositoryMonitors;

    @MockitoSpyBean
    private GitLabInitializationService initializationService;

    @MockitoSpyBean
    private GitLabScopeSync scopeSync;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private GitLabProjectAdmission admission;

    /** Workspace creation reads selected projects through it; GitLab itself is not reachable here. */
    @MockitoSpyBean
    private GitLabTokenCheck tokenCheck;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private ReviewScopeRepositoryRepository practiceReviewRepositoryTargetRepository;

    @Autowired
    private WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;

    @Autowired
    private GitLabRepositorySelectionService gitLabRepositorySelectionService;

    @Autowired
    private PracticeReviewCoverageService practiceReviewCoverageService;

    @Autowired
    private GitLabWebhookSecretToken webhookSecretToken;

    @Autowired
    private GitLabSubjectKeyDeriver subjectKeyDeriver;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TeamMembershipRepository teamMembershipRepository;

    @Autowired
    private UserRepository userRepository;

    /** The group webhooks GitLab holds, as the stubbed webhook API reports them. */
    private final List<GitLabWebhookClient.WebhookInfo> hooks = new CopyOnWriteArrayList<>();

    private final List<GitLabWebhookClient.WebhookConfig> registeredHooks = new CopyOnWriteArrayList<>();
    private final AtomicLong nextHookId = new AtomicLong(WEBHOOK_ID);
    private final String deliveryPrefix = UUID.randomUUID().toString();

    private final CountDownLatch syncBlocked = new CountDownLatch(1);
    private final CountDownLatch releaseSync = new CountDownLatch(1);

    private @Nullable Workspace workspace;

    @Autowired
    private PublicApiUrls publicApiUrls;

    private static Answer confirmed(TokenCheck.Repository... chosen) {
        return new Answer.Confirmed(
                new GitLabConfig(SERVER_URL, GROUP_ID, null),
                new TokenCheck.Account(GROUP, AccountType.ORG),
                List.of(chosen));
    }

    @BeforeEach
    void setUp() throws Exception {
        databaseTestUtils.cleanDatabase();
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        startClaimers();
        doReturn(confirmed()).when(tokenCheck).check(any());

        // Initialization already ran discovery. A later manual sync must run it again.
        doAnswer(invocation -> scopeSyncWithoutRepositoryServices()
                        .afterDiscovery(invocation.getArgument(0), invocation.getArgument(1)))
                .when(scopeSync)
                .afterDiscovery(anyLong(), any());
        doAnswer(invocation -> {
                    scopeSyncWithoutRepositoryServices()
                            .syncWorkspaceNow(
                                    invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                    return null;
                })
                .when(scopeSync)
                .syncWorkspaceNow(anyLong(), any(), any());
        doAnswer(invocation -> {
                    scopeSyncWithoutRepositoryServices()
                            .readWaiting(
                                    invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
                    return null;
                })
                .when(scopeSync)
                .readWaiting(anyLong(), any(), any());
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(invocation -> GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0));
        doAnswer(invocation -> repositoryRepository
                        .findByNativeIdAndProviderId(REPOSITORY_NATIVE_ID, gitLabProviderId())
                        .map(repository -> reported(REPOSITORY_NATIVE_ID, repository.getNameWithOwner())))
                .when(projectSyncService)
                .fetchProjectById(anyLong(), eq(REPOSITORY_NATIVE_ID));
        // An explicit Add or a narrowing takes the access of its connection and asks GitLab with that. It gets what
        // each
        // test arranged for the project read of the workspace.
        var workspaceOf = new ConcurrentHashMap<GitLabCalls.Access, Long>();
        doAnswer(invocation -> {
                    var access = (GitLabCalls.Access) invocation.callRealMethod();
                    workspaceOf.put(access, invocation.getArgument(0));
                    return access;
                })
                .when(gitlab)
                .ofWorkspace(anyLong(), any(ConnectionFencingToken.class));
        doAnswer(invocation -> projectSyncService.fetchProject(
                        Objects.requireNonNull(workspaceOf.get(invocation.<GitLabCalls.Access>getArgument(0))),
                        invocation.<String>getArgument(1)))
                .when(projectSyncService)
                .fetchProject(any(GitLabCalls.Access.class), anyString());
        doReturn(reportedUsers()).when(gitLabUserService).fetchCanonicalUsers(anyLong(), anyCollection());
        when(gitLabTokenRotationClient.probe(any())).thenReturn(new GitLabTokenRotationClient.TokenInfo(1L, 93L, null));
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), anyLong(), eq(GROUP_ID), any()))
                .thenAnswer(invocation -> registerHook(invocation.getArgument(3)));
        when(gitLabWebhookClient.listGroupWebhooks(anyLong(), anyLong(), eq(GROUP_ID)))
                .thenAnswer(invocation -> List.copyOf(hooks));
        when(gitLabWebhookClient.getGroupWebhook(anyLong(), anyLong(), eq(GROUP_ID), anyLong()))
                .thenAnswer(invocation -> hooks.stream()
                        .filter(hook -> hook.id() == (long) invocation.getArgument(3))
                        .findFirst());
        when(gitLabWebhookClient.listGroupWebhooksWithCredentials(anyString(), anyString(), eq(GROUP_ID)))
                .thenAnswer(invocation -> List.copyOf(hooks));
        when(gitLabWebhookClient.deregisterGroupWebhookWithCredentials(
                        anyString(), anyString(), eq(GROUP_ID), anyLong(), any()))
                .thenAnswer(invocation -> {
                    invocation.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    hooks.removeIf(hook -> hook.id() == (long) invocation.getArgument(3));
                    return true;
                });
        when(deletionSweepService.sweepScope(anyLong(), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            releaseSync.countDown();
            awaitMonitoringIdle();
            awaitAcknowledged();
        } finally {
            if (claimers != null) claimers.stop();
        }
    }

    @Test
    void shouldRetainDiscoveryRateLimitInFinishedInitialJob() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenReturn(GitLabSyncResult.aborted(GitLabSyncResult.Status.ABORTED_RATE_LIMIT, List.of(), 0, 0));

        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        SyncJob job = finishedInitialJob(connected);

        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(syncStatusService
                        .getStatus(connected.getId(), job.getConnectionId())
                        .health())
                .isEqualTo(ConnectionHealth.DEGRADED);
        var progress = Objects.requireNonNull(SyncJobDTO.from(job).progress());
        assertThat(progress.phase()).isEqualTo("repositories");
        assertThat(progress.currentStep()).containsIgnoringCase("rate limit");
    }

    @Test
    void shouldRetainPartialDiscoveryWithoutClaimingARateLimit() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenReturn(GitLabSyncResult.withErrors(List.of(), 1, 1, 0, 0));

        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        SyncJob job = finishedInitialJob(connected);

        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(SyncJobDTO.from(job).progress())
                .isEqualTo(new SyncJobProgressDTO(
                        "repositories", "Project discovery completed with warnings.", GROUP, null, null));
    }

    @Test
    void shouldKeepCleanInitialJobSuccessful() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();

        SyncJob job = finishedInitialJob(connected);
        verify(groupSync).syncGroupProjects(eq(connected.getId()), eq(GROUP), eq(SERVER_URL));
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(job.getErrorSummary()).isNull();
    }

    private SyncJob finishedInitialJob(Workspace target) {
        Connection connection = connectionRepository
                .findActive(target.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        SyncJob job = syncJobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        target.getId(), Objects.requireNonNull(connection.getId()), SyncJobStatus.TERMINAL)
                .orElseThrow();
        assertThat(job.getType()).isEqualTo(SyncJobType.INITIAL);
        assertThat(job.getTrigger()).isEqualTo(SyncJobTrigger.LIFECYCLE);
        return job;
    }

    @Test
    void shouldPersistEventsDeliveredWhileTheFirstSyncOfAConnectedGroupRuns() throws Exception {
        holdFullSync();

        Workspace connected = connectGroup();

        assertThat(syncBlocked.await(30, SECONDS)).isTrue();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldStoreNothingFromAHookThatTheConnectionHasNotRecordedYet() throws Exception {
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), anyLong(), eq(GROUP_ID), any()))
                .thenAnswer(invocation -> {
                    GitLabWebhookClient.WebhookInfo hook = registerHook(invocation.getArgument(3));
                    deliver(Objects.requireNonNull(workspace), fixture("gitlab/issue.open.json"), "early");
                    return hook;
                });

        Workspace connected = connectGroup();
        awaitMonitoringIdle();

        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "early"))
                .isZero();
        deliver(connected, fixture("gitlab/issue.open.json"), "recorded");
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "recorded"))
                .isEqualTo(1);
    }

    @Test
    void shouldHandleAnEventOnceWhenItsHookIsReplacedWhileItWaits() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        // GitLab retries a delivery with the same idempotency key.
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertThat(storedDeliveries(connected, fixture("gitlab/note.issue.create.json"), "note"))
                .isEqualTo(1);

        replaceHook(connected);
        // The new webhook sends the same event under the same event id.
        deliverOnRoute(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertThat(storedDeliveries(connected, fixture("gitlab/note.issue.create.json"), "note"))
                .isEqualTo(1);
        startClaimers();

        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldStoreNothingFromAReplacedHook() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("gitlab/issue.open.json"), "before");
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "before"))
                .isEqualTo(1);

        replaceHook(connected);
        deliver(connected, fixture("gitlab/issue.open.json"), "after");

        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "after"))
                .isZero();
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "current");
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "current"))
                .isEqualTo(1);
    }

    @Test
    void shouldStoreNothingFromAnEarlierHookWhenTheSameGroupIsReconnected() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long connectionId = connectionId(connected);
        GitLabWebhookClient.WebhookConfig earlier = registeredHooks.getLast();

        reconnect(connected);
        awaitMonitoringIdle();

        assertThat(connectionId(connected)).isEqualTo(connectionId);
        assertThat(ingest(
                        connectionId,
                        routeOf(earlier),
                        earlier.token(),
                        SERVER_URL,
                        "earlier",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "earlier"))
                .isZero();
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "current");
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "current"))
                .isEqualTo(1);
    }

    @Test
    void shouldNotHandleAnEventThatWaitedWhileTheSameGroupWasReconnected() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("gitlab/issue.open.json"), "earlier");
        assertThat(storedDeliveries(connected, fixture("gitlab/issue.open.json"), "earlier"))
                .isEqualTo(1);

        reconnect(connected);
        awaitMonitoringIdle();
        startClaimers();

        awaitAcknowledged();
        assertEndedUnhandled(storedEvent(connected, fixture("gitlab/issue.open.json"), "earlier"));
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "issue");
        deliverOnRoute(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n", "[]", "null", "42"})
    void shouldHoldUnreadableGitLabContentOnReceiptAndReplay(String content) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        var issue = fixture("gitlab/issue.open.json");
        deliver(connected, issue, "unreadable");
        long event = storedEvent(connected, issue, "unreadable");
        eventJdbc.update(
                "UPDATE provider_event SET payload = ? WHERE workspace_id = ? AND id = ?",
                content.getBytes(StandardCharsets.UTF_8),
                connected.getId(),
                event);

        startClaimers();
        awaitHeldForReplay(event);
        assertThat(eventStore.replay(connected.getId(), event, 1L)).isPresent();
        awaitHeldForReplay(event);
        assertThat(issueRepository.findAll()).noneMatch(row -> NATIVE_ISSUE_ID.equals(row.getNativeId()));
    }

    private void awaitHeldForReplay(long event) {
        awaitAcknowledged();
        assertThat(eventJdbc.queryForMap("SELECT state, error_class FROM provider_event WHERE id = ?", event))
                .containsEntry("state", "DEAD")
                .containsEntry("error_class", PayloadParsingException.class.getName());
    }

    @Test
    void shouldHoldAnEventThatAnEarlierVersionQueuedAndHoldItAgainAfterAReplay() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("gitlab/issue.open.json"), "legacy");
        long event = storedEvent(connected, fixture("gitlab/issue.open.json"), "legacy");
        eventJdbc.update("UPDATE provider_event SET sender = NULL WHERE id = ?", event);

        startClaimers();
        awaitAcknowledged();
        assertHeldWithoutProof(event);

        assertThat(eventStore.replay(connected.getId(), event, 1L)).isPresent();
        awaitAcknowledged();
        assertHeldWithoutProof(event);

        // The held event does not stop the events after it.
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldWriteNothingWhenTheSameGroupIsReconnectedWhileGitLabIsRead() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        AtomicBoolean reconnected = new AtomicBoolean();
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    if (reconnected.compareAndSet(false, true)) reconnect(connected);
                    return reportedUsers();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());

        deliver(connected, fixture("gitlab/issue.open.json"), "earlier");

        awaitAcknowledged();
        assertThat(reconnected).isTrue();
        awaitMonitoringIdle();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "issue");
        deliverOnRoute(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldPersistQueuedEventsWhileAStoredJobReadsTheGroup() throws Exception {
        Workspace restarted = persistedWorkspace();
        repositoryToMonitorRepository.save(
                WorkspaceTestFixtures.repositoryMonitor(restarted, REPOSITORY, REPOSITORY_NATIVE_ID));
        discoveredRepository();
        deliverOnRoute(restarted, fixture("gitlab/issue.open.json"), "issue");
        deliverOnRoute(restarted, fixture("gitlab/note.issue.create.json"), "note");
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL))).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0);
        });

        Objects.requireNonNull(monitoringExecutor).execute(() -> reconcile(restarted));

        assertThat(syncBlocked.await(30, SECONDS)).isTrue();
        assertIssueAndNotePersistedOnce();
    }

    /** The webhook does not wait for the first discovery, so its first deliveries can name a project without a row. */
    @Test
    void shouldHandleEventsDeliveredBeforeTheFirstDiscoveryEnds() throws Exception {
        gitLabProvider();
        doReturn(Optional.of(reported(REPOSITORY_NATIVE_ID, REPOSITORY)))
                .when(projectSyncService)
                .fetchProject(anyLong(), eq(REPOSITORY));
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL))).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0);
        });

        Workspace connected = connectGroup();

        assertThat(syncBlocked.await(30, SECONDS)).isTrue();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(repositoryRepository.findByNameWithOwner(REPOSITORY)).isEmpty();
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isTrue();
    }

    /** Another run can check the token beside the registration, and its result changes the connection. */
    @Test
    void shouldHoldAWebhookWhenTheTokenCheckEndsDuringItsRegistration() throws Exception {
        AtomicBoolean checked = new AtomicBoolean();
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), anyLong(), eq(GROUP_ID), any()))
                .thenAnswer(invocation -> {
                    if (checked.compareAndSet(false, true)) {
                        connectionSettings.update(
                                invocation.<Long>getArgument(0),
                                IntegrationKind.GITLAB,
                                config -> ((GitLabConfig) config)
                                        .withTokenMetadata(
                                                new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null)));
                    }
                    return registerHook(invocation.getArgument(3));
                });

        Workspace connected = connectGroup();
        awaitMonitoringIdle();

        assertThat(registeredHooks).hasSize(2);
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID + 1);
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldLinkTheGroupOnTheNextSyncWhenTheFirstDiscoveryFailed() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenReturn(GitLabSyncResult.withErrors(List.of(), 1, 1, 0, 0));
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(WorkspaceTestFixtures.organizationOf(
                        workspaceRepository.findById(connected.getId()).orElseThrow()))
                .isNull();

        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(invocation -> GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0));
        reconcile(connected);

        assertThat(WorkspaceTestFixtures.organizationOf(
                        workspaceRepository.findById(connected.getId()).orElseThrow()))
                .isEqualTo(organizationRepository
                        .findByLoginIgnoreCaseAndProviderId(GROUP, gitLabProviderId())
                        .orElseThrow()
                        .getId());
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isTrue();
    }

    @Test
    void shouldHandleANestedProjectAndItsFirstWorkWhenTheyArriveThroughTheConnectionRoute() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Team subgroup = subgroupTeam();
        String subgroupPath = GROUP + "/test-subgroup";
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), NESTED_PROJECT_ID);
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID, subgroupPath, "test-subgroup", null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        doReturn(Optional.of(List.of(member("MAINTAINER", 40))))
                .when(teamSyncService)
                .fetchMembership(connected.getId(), subgroupPath, SUBGROUP_ID, MEMBER_USER_ID, false);

        deliver(connected, projectCreate(NESTED_PROJECT, NESTED_PROJECT_ID), "project");
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), NESTED_PROJECT, NESTED_PROJECT_ID), "issue");
        deliver(
                connected,
                onProject(fixture("gitlab/note.issue.create.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "note");
        // GitLab retries a delivery with the same idempotency key; it is published once.
        deliver(
                connected,
                onProject(fixture("gitlab/note.issue.create.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "note");
        deliver(connected, fixture("gitlab/member.add.json"), "member");

        assertIssueAndNotePersistedOnce();
        Repository nested =
                repositoryRepository.findByNameWithOwner(NESTED_PROJECT).orElseThrow();
        assertThat(nested.getNativeId()).isEqualTo(NESTED_PROJECT_ID);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), NESTED_PROJECT))
                .isTrue();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            Long userId = userRepository
                    .findByNativeIdAndProviderId(MEMBER_USER_ID, gitLabProviderId())
                    .orElseThrow()
                    .getId();
            assertThat(teamMembershipRepository.findById(new TeamMembership.Id(subgroup.getId(), userId)))
                    .hasValueSatisfying(
                            membership -> assertThat(membership.getRole()).isEqualTo(TeamMembership.Role.MAINTAINER));
        });
        Long userId = userRepository
                .findByNativeIdAndProviderId(MEMBER_USER_ID, gitLabProviderId())
                .orElseThrow()
                .getId();
        TeamMembership.Id membershipId = new TeamMembership.Id(subgroup.getId(), userId);
        assertThat(userRepository.findById(userId).orElseThrow().getName()).isEqualTo("Muster, Max (Erika)");

        // A removal GitLab contradicts keeps the access GitLab reports.
        ObjectNode removal = (ObjectNode) fixture("gitlab/member.add.json");
        removal.put("event_name", "user_remove_from_group");
        deliver(connected, removal, "member-removal");
        awaitAcknowledged();
        assertThat(teamMembershipRepository.findById(membershipId)).isPresent();

        // Once GitLab reports no membership, even an addition claiming access removes it.
        doReturn(Optional.of(List.of()))
                .when(teamSyncService)
                .fetchMembership(connected.getId(), subgroupPath, SUBGROUP_ID, MEMBER_USER_ID, false);
        ObjectNode addition = (ObjectNode) fixture("gitlab/member.add.json");
        addition.put("group_access", "Maintainer");
        deliver(connected, addition, "member-addition");
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(teamMembershipRepository.findById(membershipId))
                        .isEmpty());
    }

    @Test
    void shouldNotLetOneConnectionActForAnotherOrOutsideItsGroup() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        groupIsNowAt(connected, GROUP);
        Workspace other = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace("othergroup"),
                SERVER_URL);
        Repository otherRepository = foreignRepository("othergroup/secret-project", 555L);
        repositoryToMonitorRepository.save(WorkspaceTestFixtures.repositoryMonitor(
                other, otherRepository.getNameWithOwner(), otherRepository.getNativeId()));
        GitLabWebhookClient.WebhookConfig hook = registeredHooks.getLast();
        byte[] outside = bytes(onProject(fixture("gitlab/issue.open.json"), "othergroup/secret-project", 555L));

        assertThat(ingest(connectionId(other), routeOf(hook), hook.token(), SERVER_URL, "a-to-b", outside))
                .as("a credential replayed to another connection's endpoint")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ingest(
                        connectionId(connected),
                        routeOf(hook),
                        hook.token(),
                        "https://gitlab.example.com",
                        "forged",
                        outside))
                .as("an instance header that contradicts the signed origin")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ingest(connectionId(connected), routeOf(hook), hook.token(), SERVER_URL, "outside", outside))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(),
                        WorkspaceTestFixtures.sourceId(connected.getId()),
                        otherRepository.getNameWithOwner()))
                .isFalse();
    }

    @Test
    void shouldAskForTheGroupOnceWhenGitLabRefusesTheToken() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        // The client records the refusal before the read fails.
        doAnswer(invocation -> {
                    connectionProblems.observeCredential(
                            IntegrationKind.GITLAB, connected.getId(), tokenOf(connected), true);
                    throw new IllegalStateException("GitLab refused the token");
                })
                .when(teamSyncService)
                .fetchGroup(connected.getId(), GROUP_ID);

        deliver(connected, onProject(fixture("gitlab/issue.open.json"), "othergroup/project", 555L), "outside");

        // The event waits for a token that GitLab accepts.
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Objects.equals(
                        eventJdbc.queryForObject(
                                "SELECT count(*) FROM provider_event WHERE credential_wait_started_at IS NOT NULL",
                                Long.class),
                        1L));
        verify(teamSyncService, times(1)).fetchGroup(connected.getId(), GROUP_ID);
        assertThat(eventJdbc.queryForObject("SELECT count(*) FROM provider_event WHERE state = 'DEAD'", Long.class))
                .isZero();
        // It waits for longer than this test, and tearDown() waits until no event is open.
        eventJdbc.update("DELETE FROM provider_event WHERE credential_wait_started_at IS NOT NULL");
    }

    @Test
    void shouldStoreTheSubgroupReportedOnTheAdmittedConnection() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        // Stores the organization of the group too, without which no team is stored.
        discoveredRepository();
        String path = GROUP + "/confirmed";
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID,
                        path,
                        "Confirmed",
                        null,
                        SERVER_URL + "/" + path,
                        "private",
                        null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        deliver(connected, fixture("gitlab/subgroup.create.json"), "subgroup-created");
        awaitAcknowledged();

        var provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseThrow();
        var stored = teamRepository
                .findByNativeIdAndProviderId(SUBGROUP_ID, Objects.requireNonNull(provider.getId()))
                .orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(stored.getSlug()).isEqualTo("confirmed");
        assertThat(storedOrganizationIdOf(stored))
                .isEqualTo(organization(GROUP_ID, GROUP).getId());
    }

    /** GitLab leaves the parent out when the connection cannot see it, which does not make the subgroup a top level. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreTheReportedParentOfASubgroupAndKeepTheStoredOneWhenNoneIsReported(boolean reported)
            throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Team root = team(GROUP_ID, organization(GROUP_ID, GROUP), "root");
        Team former = team(888L, organization(GROUP_ID, GROUP), "former-parent");
        Team subgroup = subgroupTeam();
        subgroup.setParentId(former.getId());
        teamRepository.save(subgroup);
        String path = GROUP + "/test-subgroup";
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID,
                        path,
                        "Confirmed",
                        null,
                        SERVER_URL + "/" + path,
                        "private",
                        reported
                                ? new GitLabDescendantGroupResponse.ParentRef("gid://gitlab/Group/" + GROUP_ID, GROUP)
                                : null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);

        deliver(connected, fixture("gitlab/subgroup.create.json"), "subgroup-parent");
        awaitAcknowledged();

        Team stored = teamRepository.findById(subgroup.getId()).orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(stored.getParentId()).isEqualTo(reported ? root.getId() : former.getId());
    }

    @Test
    void shouldNotLetAConnectedPathCarryAnotherWorkspacesProjectId() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository victim = foreignRepository("othergroup/secret-project", 555L);
        String forgedPath = GROUP + "/renamed-secret";
        doReturn(Optional.of(reported(555L, victim.getNameWithOwner())))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), 555L);
        doReturn(Optional.of(reported(discoveredRepository().getNativeId(), REPOSITORY)))
                .when(projectSyncService)
                .fetchProject(connected.getId(), REPOSITORY);
        Team foreignTeam = team(888L, organization(OTHER_GROUP_ID, "othergroup"), "team");
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/888", "othergroup/team", "team", null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), 888L);

        ObjectNode rename = (ObjectNode) projectCreate(forgedPath, 555L);
        rename.put("event_name", "project_rename");
        rename.put("old_path_with_namespace", victim.getNameWithOwner());
        deliver(connected, rename, "forged-rename");
        ObjectNode transfer = rename.deepCopy();
        transfer.put("event_name", "project_transfer");
        deliver(connected, transfer, "forged-transfer");
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), REPOSITORY, 555L), "forged-issue");
        ObjectNode subgroup = JsonNodeFactory.instance.objectNode();
        subgroup.put("event_name", "subgroup_create");
        subgroup.put("group_id", 888L);
        subgroup.put("full_path", GROUP + "/forged");
        subgroup.put("name", "forged");
        deliver(connected, subgroup, "forged-subgroup");

        awaitAcknowledged();
        Team untouched = teamRepository.findById(foreignTeam.getId()).orElseThrow();
        assertThat(untouched.getName()).isEqualTo("team");
        assertThat(storedOrganizationIdOf(untouched))
                .isEqualTo(organization(OTHER_GROUP_ID, "othergroup").getId());
        Repository unchanged = repositoryRepository.findById(victim.getId()).orElseThrow();
        assertThat(unchanged.getNameWithOwner()).isEqualTo("othergroup/secret-project");
        assertThat(unchanged.getNativeId()).isEqualTo(555L);
        assertThat(repositoryRepository.findByNameWithOwner(forgedPath)).isEmpty();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    @Test
    void shouldStopMonitoringAProjectMovedOutAfterItsNewGroupRecordedTheMove() throws Exception {
        assertMoveOutStopsOnlyThisWorkspacesMonitor(true);
    }

    @Test
    void shouldStopMonitoringAProjectMovedOutBeforeItsNewGroupRecordsTheMove() throws Exception {
        assertMoveOutStopsOnlyThisWorkspacesMonitor(false);
    }

    @Test
    void shouldEraseAProjectMovedOutWhenNoOtherWorkspaceMonitorsIt() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        String moved = "othergroup/demo-repository";
        doReturn(Optional.of(reported(project.getNativeId(), moved)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), project.getNativeId());
        ObjectNode transfer = (ObjectNode) projectCreate(moved, project.getNativeId());
        transfer.put("event_name", "project_transfer");

        groupIsNowAt(connected, GROUP);
        deliver(connected, transfer, "moved-out-of-the-last-workspace");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), project.getNativeId()))
                .isEmpty();
        assertThat(repositoryRepository.findById(project.getId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved", "deleted", "deleted without the public check", "stopped and deleted"})
    void shouldRemoveTheWorkOfAProjectThatIsGoneWithTheWordsItRetained(String gone) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        long item = issueWithWords(connected, projectId);

        if (gone.startsWith("stopped"))
            workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                    connected.getWorkspaceSlug(), connectionId(connected), REPOSITORY);
        boolean moved = gone.equals("moved");
        String path = moved ? "othergroup/demo-repository" : REPOSITORY;
        doReturn(moved ? Optional.of(reported(projectId, path)) : Optional.empty())
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), projectId);
        if (gone.endsWith("check"))
            doThrow(new IllegalStateException("GitLab unavailable"))
                    .when(projectSyncService)
                    .isPublicProjectMissing(SERVER_URL, projectId);
        else doReturn(false).when(projectSyncService).isPublicProjectMissing(SERVER_URL, projectId);
        groupIsNowAt(connected, GROUP);
        ObjectNode event = (ObjectNode) projectCreate(path, projectId);
        event.put("event_name", moved ? "project_transfer" : "project_destroy");
        deliver(connected, event, gone);

        awaitAcknowledged();
        assertThat(retained(item)).as("retained words").isZero();
        assertThat(eventJdbc.queryForObject("SELECT removed_at IS NOT NULL FROM item WHERE id=?", Boolean.class, item))
                .as("removed")
                .isTrue();
        assertThat(repositoryRepository.findById(project.getId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved", "deleted"})
    void shouldKeepTheWorkThatAnotherConnectionAndAnotherWorkspaceHaveOfAProjectThatIsGone(String gone)
            throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        long item = issueWithWords(connected, projectId);
        long issue = Objects.requireNonNull(
                eventJdbc.queryForObject("SELECT source_id FROM item WHERE id=?", Long.class, item));
        long own = connectionId(connected);
        var hook = registeredHooks.getLast();
        var second = new Connection(
                connected.getId(), IntegrationKind.GITLAB, new GitLabConfig(SERVER_URL, OTHER_GROUP_ID, null));
        ConnectionFixtures.confirmRoot(
                second, new Connection.Root(OTHER_GROUP_ID, AccountType.ORG, "othergroup", null));
        ConnectionFixtures.reachState(second, ConnectionState.ACTIVE);
        long peer =
                Objects.requireNonNull(connectionRepository.saveAndFlush(second).getId());
        Workspace elsewhere = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace("elsewhere"),
                SERVER_URL);
        long peerItem = importedWithWords(connected, peer, project, issue);
        long otherItem =
                importedWithWords(elsewhere, WorkspaceTestFixtures.sourceId(elsewhere.getId()), project, issue);

        boolean moved = gone.equals("moved");
        String path = moved ? "othergroup/demo-repository" : REPOSITORY;
        doReturn(moved ? Optional.of(reported(projectId, path)) : Optional.empty())
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), projectId);
        doReturn(false).when(projectSyncService).isPublicProjectMissing(SERVER_URL, projectId);
        groupIsNowAt(connected, GROUP);
        ObjectNode event = (ObjectNode) projectCreate(path, projectId);
        event.put("event_name", moved ? "project_transfer" : "project_destroy");
        assertThat(ingest(own, routeOf(hook), hook.token(), SERVER_URL, "gone-here", bytes(event)))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(retained(item)).as("own words").isZero();
        assertThat(retained(peerItem)).as("words of the other connection").isOne();
        assertThat(retained(otherItem)).as("words of the other workspace").isOne();
        assertThat(repositoryRepository.findById(project.getId())).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"monitored", "stopped"})
    void shouldKeepTheHistoryOfAProjectThatGitLabDoesNotReturn(String before) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long projectId = discoveredRepository().getNativeId();
        long item = issueWithWords(connected, projectId);
        if (before.equals("stopped"))
            workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                    connected.getWorkspaceSlug(), connectionId(connected), REPOSITORY);
        doReturn(Optional.empty()).when(projectSyncService).fetchProjectById(connected.getId(), projectId);

        ObjectNode event = (ObjectNode) projectCreate(REPOSITORY, projectId);
        event.put("event_name", "project_update");
        deliver(connected, event, "out-of-sight");

        awaitAcknowledged();
        assertThat(retained(item)).isOne();
    }

    /** Also when GitLab's event says that the project is deleted: the read must confirm it. */
    @ParameterizedTest
    @ValueSource(strings = {"refused", "failed"})
    void shouldKeepTheHistoryOfAProjectWhoseReadGitLabDoesNotAnswer(String read) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long projectId = discoveredRepository().getNativeId();
        long item = issueWithWords(connected, projectId);
        AtomicLong reads = new AtomicLong();
        doAnswer(invocation -> {
                    if (read.equals("refused")) throw new RepositoryNotFoundOnGitProviderException(REPOSITORY);
                    if (reads.incrementAndGet() == 1) throw new IllegalStateException("GitLab unavailable");
                    return Optional.of(reported(projectId, REPOSITORY));
                })
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), projectId);
        doReturn(false).when(projectSyncService).isPublicProjectMissing(SERVER_URL, projectId);

        ObjectNode event = (ObjectNode) projectCreate(REPOSITORY, projectId);
        event.put("event_name", "project_destroy");
        deliver(connected, event, read);

        awaitAcknowledged();
        verify(projectSyncService, atLeastOnce()).fetchProjectById(connected.getId(), projectId);
        assertThat(retained(item)).isOne();
    }

    /** An issue that an event stored, with the words that a review keeps of such an event. */
    private long issueWithWords(Workspace connected, long projectId) throws Exception {
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), REPOSITORY, projectId), "work");
        awaitAcknowledged();
        long issue = issueRepository.findAll().stream()
                .filter(stored -> NATIVE_ISSUE_ID.equals(stored.getNativeId()))
                .findFirst()
                .orElseThrow()
                .getId();
        long item = Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id=? AND source_id=? AND kind='scm.issue'",
                Long.class,
                connected.getId(),
                issue));
        addWords(connected, item);
        return item;
    }

    /** The same issue as another connection imported it. */
    private long importedWithWords(Workspace target, long connection, Repository project, long issue) {
        repositoryToMonitorRepository.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                target, connection, project.getNameWithOwner(), project.getNativeId()));
        long root = itemWriter
                .importRoot(
                        new ItemRegistration(target.getId(), ScmItemEvents.REPOSITORY, project.getId(), null, null),
                        connection)
                .itemId();
        long item = itemWriter
                .upsert(new ItemRegistration(target.getId(), ScmItemEvents.ISSUE, issue, root, null))
                .itemId();
        addWords(target, item);
        return item;
    }

    private void addWords(Workspace target, long item) {
        eventJdbc.update("""
                INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,item_version,evidence,
                    evidence_expires_at)
                VALUES(gen_random_uuid(),?,?,'scm.issue.opened',now(),'WEBHOOK','v1','{"body":"The words"}'::jsonb,
                    now()+interval '1 day')
                """, target.getId(), item);
        assertThat(retained(item)).isOne();
    }

    private int retained(long item) {
        return Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT count(*) FROM item_event WHERE item_id=? AND evidence IS NOT NULL"
                        + " AND evidence->'unretained' IS NULL",
                Integer.class,
                item));
    }

    @Test
    void shouldFollowTheGroupToThePathThatItHasNow() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        String renamed = "renamed-group/demo-repository";
        Team team = subgroupTeam();
        Organization before = organization(GROUP_ID + 1, "renamed-group");
        Team teamBefore = team(SUBGROUP_ID + 1, before, "test-subgroup");
        doReturn(Optional.of(reported(project.getNativeId(), renamed)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), project.getNativeId());
        groupIsNowAt(connected, "renamed-group");
        ObjectNode update = (ObjectNode) projectCreate(renamed, project.getNativeId());
        update.put("event_name", "project_update");

        deliver(connected, update, "group-renamed");

        awaitAcknowledged();
        assertThat(workspaceRepository.findById(connected.getId()).orElseThrow().getAccountLogin())
                .isEqualTo("renamed-group");
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), project.getNativeId()))
                .hasSize(1);
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(renamed);
        assertThat(organizationRepository
                        .findByNativeIdAndProviderId(GROUP_ID, gitLabProviderId())
                        .orElseThrow()
                        .getLogin())
                .isEqualTo("renamed-group");
        Team kept = teamRepository.findById(team.getId()).orElseThrow();
        assertThat(kept.belongsTo(organization(GROUP_ID, "renamed-group").getId()))
                .isTrue();
        assertThat(kept.getSlug()).isEqualTo("test-subgroup");
        // The group that had the path before keeps its team.
        assertThat(organizationRepository.findById(before.getId()).orElseThrow().getLogin())
                .isEqualTo("RENAMED_" + before.getId());
        assertThat(teamRepository.findById(teamBefore.getId()).orElseThrow().belongsTo(before.getId()))
                .isTrue();

        // The hook from before the new path still delivers.
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), renamed, project.getNativeId()), "work");

        awaitAcknowledged();
        assertThat(issueRepository.findAll()).anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    private void groupIsNowAt(Workspace connected, String path) {
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + GROUP_ID, path, path, null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), GROUP_ID);
    }

    private void assertMoveOutStopsOnlyThisWorkspacesMonitor(boolean destinationFirst) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        String moved = "othergroup/demo-repository";
        Workspace destination = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace("othergroup"),
                SERVER_URL);
        RepositoryToMonitor destinationMonitor = WorkspaceTestFixtures.repositoryMonitor(destination, moved, projectId);
        repositoryToMonitorRepository.save(destinationMonitor);
        RepositoryToMonitor own = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .orElseThrow();
        assertThat(own.getNativeId()).isEqualTo(projectId);
        if (destinationFirst) {
            project.setNameWithOwner(moved);
            repositoryRepository.save(project);
        }
        doReturn(Optional.of(reported(projectId, moved)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), projectId);
        ObjectNode transfer = (ObjectNode) projectCreate(moved, projectId);
        transfer.put("event_name", "project_transfer");

        groupIsNowAt(connected, GROUP);
        deliver(connected, transfer, "moved-out");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), projectId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        destination.getId(), WorkspaceTestFixtures.sourceId(destination.getId()), moved))
                .isTrue();
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(destinationFirst ? moved : REPOSITORY);
    }

    @Test
    void shouldFollowARenameAnotherWorkspaceRecordedFirstWithASelectedMonitor() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        String renamed = GROUP + "/renamed-repository";
        project.setNameWithOwner(renamed);
        repositoryRepository.save(project);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);
        ObjectNode rename = (ObjectNode) projectCreate(renamed, projectId);
        rename.put("event_name", "project_rename");

        deliver(connected, rename, "renamed-elsewhere-first");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getNameWithOwner()).isEqualTo(renamed));
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY))
                .isFalse();
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(renamed);
    }

    @Test
    void shouldNotMonitorAnUnselectedSiblingWhenASelectedWorkspaceIsInitialized() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long selected = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        long siblingId = 2_216_001L;
        Repository sibling = foreignRepository(GROUP + "/unselected-sibling", siblingId);
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(
                        invocation -> GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0));

        initializationService.initialize(
                workspaceRepository.findById(workspaceId).orElseThrow());

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(selected));
    }

    @Test
    void shouldStoreNothingFromANewSubgroupProjectOutsideTheSelectionWhileTheSelectedProjectSyncs() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        long unselectedId = 2_216_002L;
        String unselected = GROUP + "/test-subgroup/unselected-project";
        // GitLab reports the project inside the connected group; only the selection keeps it out.
        doReturn(Optional.of(reported(unselectedId, unselected)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, unselectedId);
        doReturn(Optional.of(reported(unselectedId, unselected)))
                .when(projectSyncService)
                .fetchProject(workspaceId, unselected);

        deliver(connected, projectCreate(unselected, unselectedId), "unselected-created");
        long excludedIssueId = 2_216_003L;
        JsonNode excludedIssue = onProject(fixture("gitlab/issue.open.json"), unselected, unselectedId);
        ((ObjectNode) excludedIssue.get("object_attributes")).put("id", excludedIssueId);
        deliver(connected, excludedIssue, "unselected-issue");
        awaitAcknowledged();

        assertThat(repositoryRepository.findByNativeIdAndProviderId(unselectedId, gitLabProviderId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(unselected)).isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), unselectedId))
                .isEmpty();
        assertThat(issueRepository.findAll()).noneMatch(issue -> Objects.equals(excludedIssueId, issue.getNativeId()));

        deliver(connected, fixture("gitlab/issue.open.json"), "selected-issue");
        long selectedRepositoryId = discoveredRepository().getId();
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(issueRepository.findByRepositoryIdAndNumber(selectedRepositoryId, 5))
                        .hasValueSatisfying(
                                issue -> assertThat(issue.getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
    }

    @Test
    void shouldStoreNothingFromANewProjectAfterAnAdminNarrowsTheWorkspaceToItsMonitoredProjects() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();

        assertThat(selectProjects(connected, RepositorySelection.SELECTED)).isEqualTo(RepositorySelection.SELECTED);

        long createdId = 2_216_040L;
        String created = GROUP + "/created-after-narrowing";
        doReturn(Optional.of(reported(createdId, created)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, createdId);
        doReturn(Optional.of(reported(createdId, created)))
                .when(projectSyncService)
                .fetchProject(workspaceId, created);
        deliver(connected, projectCreate(created, createdId), "created-after-narrowing");
        long createdIssueId = 2_216_041L;
        JsonNode createdIssue = onProject(fixture("gitlab/issue.open.json"), created, createdId);
        ((ObjectNode) createdIssue.get("object_attributes")).put("id", createdIssueId);
        deliver(connected, createdIssue, "issue-after-narrowing");
        awaitAcknowledged();
        long siblingId = 2_216_042L;
        Repository sibling = foreignRepository(GROUP + "/discovered-after-narrowing", siblingId);
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(
                        invocation -> GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0));
        initializationService.initialize(
                workspaceRepository.findById(workspaceId).orElseThrow());

        assertThat(repositoryRepository.findByNativeIdAndProviderId(createdId, gitLabProviderId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), createdId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .isEmpty();
        assertThat(issueRepository.findAll()).noneMatch(issue -> Objects.equals(createdIssueId, issue.getNativeId()));
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(kept));

        deliver(connected, fixture("gitlab/issue.open.json"), "kept-issue-after-narrowing");
        long keptRepositoryId = discoveredRepository().getId();
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(issueRepository.findByRepositoryIdAndNumber(keptRepositoryId, 5))
                        .hasValueSatisfying(
                                issue -> assertThat(issue.getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
    }

    @Test
    void shouldAdmitANewSiblingButKeepAStoppedProjectOutWhenAnAdminWidensTheSelection() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        String stoppedPath = GROUP + "/stopped-before-widening";
        long stoppedId = 2_216_050L;
        Workspace holder = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace("selection-holder"),
                SERVER_URL,
                GROUP_ID + 1);
        RepositoryToMonitor held = new RepositoryToMonitor();
        held.setNameWithOwner(stoppedPath);
        held.setNativeId(stoppedId);
        held.setWorkspaceId(holder.getId());
        WorkspaceTestFixtures.bindMonitor(held, WorkspaceTestFixtures.sourceId(holder.getId()));
        held = repositoryToMonitorRepository.save(held);
        Repository stopped = foreignRepository(stoppedPath, stoppedId);
        RepositoryToMonitor stopping = new RepositoryToMonitor();
        stopping.setNameWithOwner(stoppedPath);
        stopping.setNativeId(stoppedId);
        stopping.setWorkspaceId(connected.getId());
        WorkspaceTestFixtures.bindMonitor(stopping, WorkspaceTestFixtures.sourceId(connected.getId()));
        repositoryToMonitorRepository.save(stopping);
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                connected.getWorkspaceSlug(), connectionId(connected), stoppedPath);

        assertThat(selectProjects(connected, RepositorySelection.SELECTED)).isEqualTo(RepositorySelection.SELECTED);
        assertThat(selectProjects(connected, RepositorySelection.ALL)).isEqualTo(RepositorySelection.ALL);

        long siblingId = 2_216_051L;
        Repository sibling = foreignRepository(GROUP + "/discovered-after-widening", siblingId);
        Repository rediscovered = repositoryRepository
                .findById(stopped.getId())
                .orElseGet(() -> foreignRepository(stoppedPath, stoppedId));
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(invocation ->
                        GitLabSyncResult.completed(List.of(discoveredRepository(), sibling, rediscovered), 1, 0, 0));
        initializationService.initialize(
                workspaceRepository.findById(workspaceId).orElseThrow());

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .singleElement()
                .satisfies(monitor ->
                        assertThat(monitor.getNameWithOwner()).isEqualTo(GROUP + "/discovered-after-widening"));
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), stoppedId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), stoppedPath))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(kept));
        assertThat(repositoryToMonitorRepository.findById(held.getId())).hasValueSatisfying(monitor -> {
            assertThat(monitor.getNativeId()).isEqualTo(stoppedId);
            assertThat(monitor.getNameWithOwner()).isEqualTo(stoppedPath);
        });
        assertThat(WorkspaceTestFixtures.selectionOf(holder.getId())).isNull();
        assertThat(selectionChanges(connected))
                .extracting(ConfigAuditRows.Row::before, ConfigAuditRows.Row::after)
                .containsExactly(
                        tuple("{\"projects\":\"ALL\"}", "{\"projects\":\"SELECTED\"}"),
                        tuple("{\"projects\":\"SELECTED\"}", "{\"projects\":\"ALL\"}"));
    }

    @Test
    void shouldRefuseAnAddThatReadAllProjectsWhenANarrowingCommitsWhileItWaitsForTheLock() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        String target = GROUP + "/added-during-narrowing";
        long mirroredId = 2_216_090L;
        // Another workspace recorded this path; GitLab confirms the project to this one before its Add waits.
        foreignRepository(target, mirroredId);
        doReturn(Optional.of(reported(mirroredId, target)))
                .when(projectSyncService)
                .fetchProject(workspaceId, target);
        CompletableFuture<Integer> lockedBy = new CompletableFuture<>();
        CountDownLatch narrow = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            var holder = threads.submit(() -> transactionTemplate.execute(status -> {
                // The workspace first, as the Add and the narrowing do; the other order deadlocks.
                assertThat(workspaceRepository.findByIdForUpdate(workspaceId)).isPresent();
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                lockedBy.complete(
                        Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                awaitUninterruptibly(narrow);
                // Joins this transaction, so the narrowing commits only when the lock is released.
                return selectProjects(connected, RepositorySelection.SELECTED);
            }));
            int holderPid = lockedBy.get(20, SECONDS);
            assertThat(holderPid).isPositive();
            Future<?> add = threads.submit(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                    connected.getWorkspaceSlug(), connectionId(connected), target));
            // The Add has read ALL and waits on the workspace that the holder locked.
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                    Long.class,
                                    holderPid))
                            > 0);
            assertThat(add.isDone()).isFalse();
            narrow.countDown();

            assertThat(holder.get(20, SECONDS)).isEqualTo(RepositorySelection.SELECTED);
            assertThat(WorkspaceTestFixtures.selectionOf(workspaceId)).isEqualTo(RepositorySelection.SELECTED);
            Throwable addOutcome = catchThrowable(() -> add.get(20, SECONDS));
            List<RepositoryToMonitor> addedAtTarget =
                    repositoryToMonitorRepository.findByWorkspaceId(workspaceId).stream()
                            .filter(monitor -> monitor.getNameWithOwner().equals(target))
                            .toList();
            String created = addedAtTarget.stream()
                    .map(monitor -> monitor.getId() + ":" + monitor.getNativeId())
                    .toList()
                    .toString();
            // The Add asked GitLab with this workspace's credential before it waited, not the shared mirror.
            verify(projectSyncService).fetchProject(workspaceId, target);

            assertThat(addOutcome)
                    .as("Add outcome; monitors created at %s as id:nativeId %s", target, created)
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("changed while we checked");
            assertThat(addedAtTarget).isEmpty();
            assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                            workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), mirroredId))
                    .isEmpty();
            assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                            workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                    .singleElement()
                    .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(kept));
        } finally {
            lockedBy.complete(-1);
            narrow.countDown();
            threads.shutdownNow();
        }
        awaitMonitoringIdle();
    }

    /** Changes the selection as the workspace admin's PATCH does. */
    private RepositorySelection selectProjects(Workspace target, RepositorySelection selection) {
        return gitLabRepositorySelectionService.updateGitLabRepositorySelection(
                WorkspaceContext.fromWorkspace(target, Set.of(), null), connectionId(target), selection);
    }

    private List<ConfigAuditRows.Row> selectionChanges(Workspace target) {
        return ConfigAuditRows.of(jdbc, target.getId(), "PROJECT_SELECTION");
    }

    @Test
    void shouldCommitTheSelectionWithTheActiveConnectionBeforeInitializationDiscoversProjects() throws Exception {
        Consumer<HttpHeaders> caller = gitLabCaller("selecting-owner");
        doReturn(confirmed(
                        new TokenCheck.Repository(NESTED_PROJECT_ID, NESTED_PROJECT),
                        new TokenCheck.Repository(REPOSITORY_NATIVE_ID, REPOSITORY)))
                .when(tokenCheck)
                .check(any());
        Repository sibling = foreignRepository(GROUP + "/unselected-at-creation", 2_216_006L);
        AtomicReference<@Nullable List<RepositoryToMonitor>> seededAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable RepositorySelection> modeAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable Boolean> activeAtDiscovery = new AtomicReference<>();
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL))).thenAnswer(invocation -> {
            long scopeId = invocation.getArgument(0);
            seededAtDiscovery.set(repositoryToMonitorRepository.findByWorkspaceId(scopeId));
            modeAtDiscovery.set(WorkspaceTestFixtures.selectionOf(scopeId));
            activeAtDiscovery.set(connectionRepository
                    .findActive(scopeId, IntegrationKind.GITLAB)
                    .isPresent());
            return GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0);
        });

        WorkspaceDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri("/workspaces")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        "selected-at-creation",
                        "Selected at creation",
                        GROUP,
                        null,
                        IntegrationKind.GITLAB,
                        "glpat-test",
                        SERVER_URL,
                        RepositorySelection.SELECTED,
                        List.of(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID, NESTED_PROJECT_ID)))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody());
        workspace = workspaceRepository.findById(created.id()).orElseThrow();
        awaitMonitoringIdle();

        ArgumentCaptor<Question> asked = ArgumentCaptor.captor();
        verify(tokenCheck).check(asked.capture());
        assertThat(asked.getValue().serverUrl()).isEqualTo(SERVER_URL);
        assertThat(asked.getValue().token()).isEqualTo("glpat-test");
        assertThat(asked.getValue().accountName()).isEqualTo(GROUP);
        assertThat(asked.getValue().chosen()).containsExactly(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID);
        // Initialization saw the committed selection, on an active connection, before it discovered anything.
        assertThat(modeAtDiscovery.get()).isEqualTo(RepositorySelection.SELECTED);
        assertThat(activeAtDiscovery.get()).isTrue();
        assertThat(seededAtDiscovery.get())
                .extracting(RepositoryToMonitor::getNativeId, RepositoryToMonitor::getNameWithOwner)
                .containsExactlyInAnyOrder(
                        tuple(NESTED_PROJECT_ID, NESTED_PROJECT), tuple(REPOSITORY_NATIVE_ID, REPOSITORY));
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(created.id()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrder(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID);
    }

    @Test
    void shouldCreateNothingWhenGitLabDoesNotConfirmASelectedProject() throws Exception {
        Consumer<HttpHeaders> caller = gitLabCaller("refused-owner");
        for (var refusal : Map.of(
                        HttpStatus.UNPROCESSABLE_CONTENT, new Answer.Refused("Project 2216007 is not in group team."),
                        HttpStatus.BAD_GATEWAY, new Answer.Unanswered("GitLab did not confirm this token"))
                .entrySet()) {
            String slug = "refused-" + refusal.getKey().value();
            doReturn(refusal.getValue()).when(tokenCheck).check(any());

            webTestClient
                    .post()
                    .uri("/workspaces")
                    .headers(caller)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(new CreateWorkspaceRequestDTO(
                            slug,
                            slug,
                            GROUP,
                            null,
                            IntegrationKind.GITLAB,
                            "glpat-test",
                            SERVER_URL,
                            RepositorySelection.SELECTED,
                            List.of(2_216_007L)))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(refusal.getKey().value())
                    .expectBody(Void.class);

            assertThat(workspaceRepository.findByWorkspaceSlug(slug)).isEmpty();
        }
        awaitMonitoringIdle();
        assertThat(repositoryToMonitorRepository.findAll())
                .noneMatch(monitor -> monitor.getNativeId() != null && monitor.getNativeId() == 2_216_007L);
        verify(groupSync, never()).syncGroupProjects(anyLong(), anyString(), any());
    }

    @Test
    void shouldNotLetAReadFromBeforeAnAddAdmitTheAddedProjectWhenTheWorkspaceSelectedItsProjects() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        GitLabProjectAdmission.ConnectionRead before =
                admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProject(workspaceId, NESTED_PROJECT);

        workspaceRepositoryMonitorService.addRepositoryToMonitor(
                connected.getWorkspaceSlug(), connectionId(connected), NESTED_PROJECT);

        // A selected workspace's Add keeps GitLab's id even with no stop or mirror to look it up.
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(NESTED_PROJECT_ID));
        assertThat(admission.discover(before, NESTED_PROJECT_ID, NESTED_PROJECT, SERVER_URL, () -> "written"))
                .isEmpty();
        GitLabProjectAdmission.ConnectionRead after =
                admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();
        assertThat(admission.discover(after, NESTED_PROJECT_ID, NESTED_PROJECT, SERVER_URL, () -> "written"))
                .contains("written");
    }

    @Test
    void shouldAdmitAProjectCreatedAfterTheReadWhenTheWorkspaceFollowsTheWholeGroup() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        GitLabProjectAdmission.ConnectionRead read = admission
                .captureConnection(connected.getId(), gitLabProviderId())
                .orElseThrow();

        assertThat(admission.discover(read, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written"))
                .contains("written");
    }

    @Test
    void shouldStoreNothingOfAReadThatBeganBeforeTheTokenWasReplaced() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        GitLabProjectAdmission.ConnectionRead before =
                admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();

        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRepository, workspaceId, IntegrationKind.GITLAB, "replaced");

        assertThat(admission.discover(before, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written"))
                .isEmpty();
        GitLabProjectAdmission.ConnectionRead after =
                admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();
        assertThat(admission.discover(after, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written"))
                .contains("written");
    }

    @Test
    void shouldNotLetAnotherWorkspacesSharedSourceAdmitAProjectOutsideTheSelection() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        Workspace holder = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(GROUP).withSlug("shared-source-holder"),
                SERVER_URL);
        long sharedId = 2_216_005L;
        String sharedPath = GROUP + "/shared-sibling";
        Repository shared = foreignRepository(sharedPath, sharedId);
        RepositoryToMonitor held = WorkspaceTestFixtures.repositoryMonitor(holder, sharedPath, sharedId);
        repositoryToMonitorRepository.save(held);
        GitLabProjectAdmission.ConnectionRead read =
                admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();

        assertThat(admission.discover(read, sharedId, sharedPath, SERVER_URL, () -> "written"))
                .isEmpty();

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), sharedId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findById(held.getId())).isPresent();
        assertThat(repositoryRepository.findById(shared.getId()))
                .hasValueSatisfying(
                        repository -> assertThat(repository.getNameWithOwner()).isEqualTo(sharedPath));
    }

    /** A caller whose one GitLab identity is on the connected instance, as workspace creation requires. */
    private Consumer<HttpHeaders> gitLabCaller(String login) {
        Account account = accountRepository.save(new Account(login));
        IdentityProvider gitlab = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseGet(() ->
                        identityProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER_URL)));
        long nativeId = 2_216_100L + Objects.requireNonNull(account.getId());
        TestUserFactory.ensureUser(userRepository, login, nativeId, gitlab);
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(gitlab.getId()));
        link.setProviderUserKey(String.valueOf(nativeId));
        identityRepository.save(link);
        String token = "mock-jwt-sub-" + account.getId();
        return headers -> headers.setBearerAuth(token);
    }

    @Test
    void shouldKeepOneMonitorWhenWorkAtTheNewPathArrivesBeforeTheRename() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        long original = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        ReviewSettingsFixtures.select(workspaceId, ReviewScopeMode.SELECTED, ReviewScopeMode.ALL);
        practiceReviewRepositoryTargetRepository.save(new ReviewScopeRepository(workspaceId, original, List.of()));
        String renamed = GROUP + "/renamed-repository";
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);

        deliver(connected, onProject(fixture("gitlab/issue.open.json"), renamed, projectId), "work-at-new-path");
        awaitAcknowledged();

        // Before the rename event: the work event alone must have moved the original monitor and
        // its review target.
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(renamed);
                });
        assertThat(issueRepository.findAll()).anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        Workspace reviewed = workspaceRepository.findById(workspaceId).orElseThrow();
        long repositoryItemId = itemWriter
                .importRoot(
                        new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, project.getId(), null, null),
                        WorkspaceTestFixtures.sourceId(workspaceId))
                .itemId();
        assertThat(practiceReviewCoverageService
                        .scope(WorkspacePortFixtures.reviewWorkspace(reviewed))
                        .repositories())
                .extracting(ReviewRepositoryTarget::repositoryItemId)
                .containsExactly(repositoryItemId);
        assertThat(practiceReviewCoverageService
                        .admission(WorkspacePortFixtures.reviewWorkspace(reviewed))
                        .admits(repositoryItemId, "main", null, true))
                .isTrue();
        assertThat(practiceReviewCoverageService
                        .admission(WorkspacePortFixtures.reviewWorkspace(reviewed))
                        .admits(Long.MAX_VALUE, "main", null, true))
                .isFalse();

        ObjectNode rename = (ObjectNode) projectCreate(renamed, projectId);
        rename.put("event_name", "project_rename");
        deliver(connected, rename, "rename-after-work");
        awaitAcknowledged();

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(renamed);
                });
    }

    @Test
    void shouldFollowARenameADiscoveryListsWithTheExistingMonitor() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Repository project = discoveredRepository();
        long original = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        String renamed = GROUP + "/renamed-repository";
        project.setNameWithOwner(renamed);
        Repository listed = repositoryRepository.save(project);

        assertThat(repositoryMonitors.monitorAllowed(
                        workspaceRepository.findById(workspaceId).orElseThrow(),
                        connectionId(connected),
                        List.of(listed)))
                .isZero();

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), project.getNativeId()))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(renamed);
                });
    }

    @Test
    void shouldWriteNoMonitorForAProjectTheCurrentConnectionDoesNotCover() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        IdentityProvider otherInstance = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.com")));
        Repository samePathElsewhere = foreignRepository(GROUP + "/on-another-instance", 901L);
        samePathElsewhere.setProviderId(Objects.requireNonNull(otherInstance.getId()));
        samePathElsewhere = repositoryRepository.save(samePathElsewhere);
        Repository outsideGroup = foreignRepository("othergroup/outside", 902L);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();

        assertThat(repositoryMonitors.monitorAllowed(loaded, connectionId, List.of(samePathElsewhere, outsideGroup)))
                .isZero();

        Repository project = foreignRepository(NESTED_PROJECT, NESTED_PROJECT_ID);
        ExecutorService committer = Executors.newSingleThreadExecutor();
        try {
            Integer created = transactionTemplate.execute(status -> {
                Workspace managed = workspaceRepository.findById(workspaceId).orElseThrow();
                CompletableFuture.runAsync(
                                () -> WorkspaceTestFixtures.selectRepositories(managed, RepositorySelection.SELECTED),
                                committer)
                        .orTimeout(20, SECONDS)
                        .join();
                return repositoryMonitors.monitorAllowed(managed, connectionId, List.of(project));
            });
            assertThat(created).isZero();
        } finally {
            committer.shutdownNow();
        }

        // A creator that saw the connection active waits for a disconnect holding the lock, then
        // writes nothing.
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> disconnect = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                Connection connection =
                        connectionRepository.findById(connectionId).orElseThrow();
                ReflectionTestUtils.setField(connection, "state", ConnectionState.DISCONNECTED);
                connectionRepository.save(connection);
                locked.countDown();
                awaitUninterruptibly(release);
            }));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<Integer> creator =
                    threads.submit(() -> repositoryMonitors.monitorAll(loaded, connectionId, List.of(project)));
            assertThatThrownBy(() -> creator.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            disconnect.get(20, SECONDS);

            assertThat(creator.get(20, SECONDS)).isZero();
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThatThrownBy(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        connected.getWorkspaceSlug(), connectionId(connected), NESTED_PROJECT))
                .isInstanceOf(RepositoryProviderNotConnectedException.class);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspaceId))
                .extracting(RepositoryToMonitor::getNativeId)
                .doesNotContain(901L, 902L, NESTED_PROJECT_ID);
    }

    @Test
    void shouldNotAddByHandAProjectTheWorkspaceMonitorsUnderAnotherPath() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Repository project = discoveredRepository();
        String renamed = GROUP + "/renamed-repository";
        project.setNameWithOwner(renamed);
        repositoryRepository.save(project);
        doReturn(Optional.of(reported(project.getNativeId(), renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProject(workspaceId, NESTED_PROJECT);

        assertThatThrownBy(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        connected.getWorkspaceSlug(), connectionId(connected), renamed))
                .isInstanceOf(RepositoryAlreadyMonitoredException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), project.getNativeId()))
                .hasSize(1);

        // Adding by hand waits on the same lifecycle lock as every automatic creator.
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                locked.countDown();
                awaitUninterruptibly(release);
            }));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<?> manual = threads.submit(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                    connected.getWorkspaceSlug(), connectionId(connected), NESTED_PROJECT));
            assertThatThrownBy(() -> manual.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(20, SECONDS);
            manual.get(20, SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .isTrue();
    }

    @Test
    void shouldCreateOneMonitorWhenCreatorsWaitOnTheConnectionLifecycleLock() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Repository project = foreignRepository(NESTED_PROJECT, NESTED_PROJECT_ID);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            Future<?> holder = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                locked.countDown();
                awaitUninterruptibly(release);
            }));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<Integer> first =
                    threads.submit(() -> repositoryMonitors.monitorAllowed(loaded, connectionId, List.of(project)));
            Future<Integer> second =
                    threads.submit(() -> repositoryMonitors.monitorAllowed(loaded, connectionId, List.of(project)));

            // Neither creator may decide while the lifecycle lock is held elsewhere.
            assertThatThrownBy(() -> first.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(20, SECONDS);

            assertThat(first.get(20, SECONDS) + second.get(20, SECONDS)).isEqualTo(1);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getNameWithOwner()).isEqualTo(NESTED_PROJECT));
    }

    @Test
    void shouldNotResumeMonitoringWhenTheMonitorIsRemovedWhileADeliveryIsPrepared() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isTrue();
        // The project is moved out of the group while GitLab is asked for the users of work on it.
        doAnswer(invocation -> {
                    repositoryToMonitorRepository
                            .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                                    connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                            .ifPresent(repositoryToMonitorRepository::delete);
                    return Map.of();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());

        deliver(connected, fixture("gitlab/issue.open.json"), "moved-while-prepared");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isFalse();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    @Test
    void shouldStoreWorkWhoseDeliveryReadGitLabWithATokenThatIsReplacedMeanwhile() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        AtomicLong reads = new AtomicLong();
        doAnswer(invocation -> {
                    if (reads.incrementAndGet() == 1) {
                        ConnectionFixtures.storeToken(
                                tokenReplacement,
                                connectionRepository,
                                connected.getId(),
                                IntegrationKind.GITLAB,
                                "replaced");
                    }
                    return reportedUsers();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());

        deliver(connected, fixture("gitlab/issue.open.json"), "token-replaced");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(issueRepository.findAll())
                        .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId())));
        assertThat(reads.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void shouldRedeliverWorkOnAProjectUntilGitLabCanReportIt() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        AtomicLong lookups = new AtomicLong();
        doAnswer(invocation -> {
                    if (lookups.incrementAndGet() == 1) {
                        throw new IllegalStateException("GitLab unavailable");
                    }
                    return Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT));
                })
                .when(projectSyncService)
                .fetchProject(connected.getId(), NESTED_PROJECT);

        deliver(connected, onProject(fixture("gitlab/issue.open.json"), NESTED_PROJECT, NESTED_PROJECT_ID), "retry");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(issueRepository.findAll())
                        .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId())));
        assertThat(lookups.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void shouldNotAdmitTheSameGroupPathOnAnotherInstance() throws Exception {
        Workspace elsewhere = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(GROUP).withSlug("same-path-elsewhere"),
                "https://gitlab.example.com");
        workspace = elsewhere;
        connectionSettings.update(
                elsewhere.getId(),
                IntegrationKind.GITLAB,
                config -> ((GitLabConfig) config).withGitlabGroupId(GROUP_ID));
        discoveredRepository();
        repositoryToMonitorRepository.save(
                WorkspaceTestFixtures.repositoryMonitor(elsewhere, REPOSITORY, REPOSITORY_NATIVE_ID));
        long connectionId = connectionId(elsewhere);
        GitLabWebhookSecretToken.Issued issued = issueForHeldHook(elsewhere, "https://gitlab.example.com");

        assertThat(ingest(
                        connectionId,
                        routeOf(issued),
                        issued.token(),
                        "https://gitlab.example.com",
                        "elsewhere",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedDeliveries(elsewhere, fixture("gitlab/issue.open.json"), "elsewhere"))
                .isEqualTo(1);
        awaitAcknowledged();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    @Test
    void shouldAcknowledgeWithoutHandlingWhenTheRouteIsNoLongerActive() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        GitLabWebhookClient.WebhookConfig hook = registeredHooks.getLast();
        Connection connection =
                connectionRepository.findById(connectionId(connected)).orElseThrow();
        ReflectionTestUtils.setField(connection, "state", ConnectionState.DISCONNECTED);
        connectionRepository.save(connection);

        assertThat(ingest(
                        connectionId(connected),
                        routeOf(hook),
                        hook.token(),
                        SERVER_URL,
                        "inactive",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        GitLabWebhookSecretToken.Issued unknownRoute = webhookSecretToken.issue(GitLabProofFixture.route(
                999_999L, connected.getId(), SERVER_URL, GROUP_ID, UUID.randomUUID(), UUID.randomUUID()));
        assertThat(ingest(
                        999_999L,
                        routeOf(unknownRoute),
                        unknownRoute.token(),
                        SERVER_URL,
                        "unknown",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    @Test
    void shouldRecordWhatGitLabReadForAMergeRequestOnAProjectStillMonitored() throws Exception {
        PullRequest mergeRequest = deliverMergeRequestUpdateWhileGitLabIsRead(connected -> {});

        assertThat(mergeRequest.getMergeable()).isTrue();
        assertThat(pullRequestRepository.countClosingIssuesById(mergeRequest.getId()))
                .isEqualTo(1);
    }

    @Test
    void shouldRecordNothingReadForAMergeRequestWhoseProjectStopsBeingMonitoredWhileGitLabIsRead() throws Exception {
        PullRequest mergeRequest = deliverMergeRequestUpdateWhileGitLabIsRead(connected -> repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .ifPresent(repositoryToMonitorRepository::delete));

        assertThat(mergeRequest.getMergeable()).isNull();
        assertThat(pullRequestRepository.countClosingIssuesById(mergeRequest.getId()))
                .isZero();
    }

    @Test
    void shouldRecordNothingReadForAMergeRequestWhoseProjectMovesOutOfTheGroupWhileGitLabIsRead() throws Exception {
        // Another workspace's connection records the move; this connection and its monitor are left
        // as they were.
        PullRequest mergeRequest = deliverMergeRequestUpdateWhileGitLabIsRead(
                connected -> transactionTemplate.executeWithoutResult(status -> repositoryRepository
                        .findByNameWithOwner(REPOSITORY)
                        .orElseThrow()
                        .setNameWithOwner("elsewhere/demo-repository")));

        assertThat(mergeRequest.getMergeable()).isNull();
        assertThat(pullRequestRepository.countClosingIssuesById(mergeRequest.getId()))
                .isZero();
    }

    private PullRequest deliverMergeRequestUpdateWhileGitLabIsRead(Consumer<Workspace> duringRead) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("gitlab/issue.open.json"), "closed-issue");
        await().atMost(Duration.ofSeconds(20))
                .until(() -> issueRepository.findAll().stream()
                        .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId())));
        when(readinessReader.read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID)))
                .thenAnswer(invocation -> {
                    PullRequest stored = storedMergeRequest();
                    duringRead.accept(connected);
                    return new GitLabMergeRequestReadinessReader.Facts(
                            REPOSITORY_NATIVE_ID,
                            Objects.requireNonNull(stored.getNativeId()),
                            "opened",
                            Objects.requireNonNull(stored.getUpdatedAt()),
                            Objects.requireNonNull(stored.getHeadRefOid()),
                            true,
                            "mergeable",
                            null,
                            GitLabHeadPipeline.NO_PIPELINE,
                            null,
                            null,
                            GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                            null);
                });
        when(closingIssueClient.closesIssues(eq(connected.getId()), anyLong(), eq(MERGE_REQUEST_IID)))
                .thenReturn(List.of(new GitLabClosingIssueClient.IssueRef(
                        NATIVE_ISSUE_ID, REPOSITORY_NATIVE_ID, CLOSED_ISSUE_IID)));

        deliver(connected, fixture("gitlab/merge_request.update.json"), "merge-request-update");

        awaitAcknowledged();
        verify(readinessReader).read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID));
        // The connection itself stays active throughout: only the project's admission changed.
        assertThat(connectionRepository
                        .findById(connectionId(connected))
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        return storedMergeRequest();
    }

    @Test
    void shouldRecordWhoMergedAndOfferTheMergeForReviewOnAProjectStillMonitored() throws Exception {
        PullRequest merged = deliverMergeWhileGitLabIsRead(connected -> {});

        assertThat(merged.getState()).isEqualTo(Issue.State.MERGED);
        assertThat(Objects.requireNonNull(merged.getMergedBy()).getId()).isEqualTo(userId(MEMBER_USER_ID));
        assertThat(merged.getMergedAt()).isEqualTo(MERGED_AT);
        assertThat(mergesOffered(merged)).isEqualTo(1);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectStopsBeingMonitoredWhileGitLabIsRead()
            throws Exception {
        PullRequest merged = deliverMergeWhileGitLabIsRead(connected -> repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .ifPresent(repositoryToMonitorRepository::delete));

        assertKeptOnlyWhatTheHookSaid(merged);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectMovesOutOfTheGroupWhileGitLabIsRead()
            throws Exception {
        // Another workspace's connection records the move; this connection and its monitor are left
        // as they were.
        PullRequest merged = deliverMergeWhileGitLabIsRead(
                connected -> transactionTemplate.executeWithoutResult(status -> repositoryRepository
                        .findByNameWithOwner(REPOSITORY)
                        .orElseThrow()
                        .setNameWithOwner("elsewhere/demo-repository")));

        assertKeptOnlyWhatTheHookSaid(merged);
    }

    private void assertKeptOnlyWhatTheHookSaid(PullRequest merged) {
        assertThat(merged.getState()).isEqualTo(Issue.State.MERGED);
        assertThat(merged.getMergeCommitSha()).isEqualTo(HOOK_MERGE_COMMIT);
        assertThat(merged.getMergedBy()).isNull();
        assertThat(merged.getMergedAt()).isNull();
        assertThat(scmEvents.of(
                        ScmDomainEvent.PullRequestClosed.class,
                        closed -> closed.pullRequest().id(),
                        merged.getId()))
                .anyMatch(ScmDomainEvent.PullRequestClosed::wasMerged);
        assertThat(mergesOffered(merged)).isZero();
    }

    private PullRequest deliverMergeWhileGitLabIsRead(Consumer<Workspace> duringRead) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("gitlab/merge_request.update.json"), "merge-request-opened");
        awaitAcknowledged();
        scmEvents.clear();
        when(readinessReader.read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID)))
                .thenAnswer(invocation -> {
                    PullRequest stored = storedMergeRequest();
                    duringRead.accept(connected);
                    return new GitLabMergeRequestReadinessReader.Facts(
                            REPOSITORY_NATIVE_ID,
                            Objects.requireNonNull(stored.getNativeId()),
                            "merged",
                            Objects.requireNonNull(stored.getUpdatedAt()),
                            Objects.requireNonNull(stored.getHeadRefOid()),
                            null,
                            null,
                            null,
                            GitLabHeadPipeline.NO_PIPELINE,
                            null,
                            null,
                            new GitLabMergeRequestReadinessReader.Merge(
                                    new GitLabUserLookup(
                                            "gid://gitlab/User/" + MEMBER_USER_ID,
                                            "ab12cde",
                                            "Muster, Max (Erika)",
                                            null,
                                            SERVER_URL + "/ab12cde",
                                            null,
                                            null),
                                    MERGED_AT,
                                    HOOK_MERGE_COMMIT),
                            null);
                });

        deliver(connected, fixture("gitlab/merge_request.merge.json"), "merge-request-merged");

        awaitAcknowledged();
        verify(readinessReader, times(2)).read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID));
        assertThat(connectionRepository
                        .findById(connectionId(connected))
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        return storedMergeRequest();
    }

    private long mergesOffered(PullRequest mergeRequest) {
        return scmEvents.stream(
                        ScmDomainEvent.PullRequestMerged.class,
                        offered -> offered.pullRequest().id(),
                        mergeRequest.getId())
                .count();
    }

    private Long userId(long nativeId) {
        return userRepository
                .findByNativeIdAndProviderId(nativeId, gitLabProviderId())
                .orElseThrow()
                .getId();
    }

    private PullRequest storedMergeRequest() {
        Repository repository = repositoryRepository
                .findByNativeIdAndProviderId(REPOSITORY_NATIVE_ID, gitLabProviderId())
                .orElseThrow();
        return pullRequestRepository
                .findByRepositoryIdAndNumber(repository.getId(), MERGE_REQUEST_IID)
                .orElseThrow();
    }

    private static Map<Long, GitLabUserLookup> reportedUsers() {
        return Map.of(
                MEMBER_USER_ID,
                new GitLabUserLookup(
                        "gid://gitlab/User/" + MEMBER_USER_ID,
                        "ab12cde",
                        "Muster, Max (Erika)",
                        null,
                        SERVER_URL + "/ab12cde",
                        null,
                        null));
    }

    private GitLabWebhookClient.WebhookInfo registerHook(GitLabWebhookClient.WebhookConfig config) throws Exception {
        registeredHooks.add(config);
        GitLabWebhookClient.WebhookInfo hook =
                new GitLabWebhookClient.WebhookInfo(nextHookId.getAndIncrement(), config.url());
        hooks.add(hook);
        return hook;
    }

    /** Delivers {@code payload} the way GitLab sends it to the connection's registered webhook. */
    private void deliver(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        GitLabWebhookClient.WebhookConfig hook = registeredHooks.getLast();
        assertThat(hook.url()).contains("/connections/" + connectionId(target) + "/");
        assertThat(ingest(connectionId(target), routeOf(hook), hook.token(), SERVER_URL, deliveryKey, bytes(payload)))
                .isEqualTo(HttpStatus.ACCEPTED);
    }

    /** Delivers {@code payload} on the webhook that {@code target}'s connection holds now. */
    private void deliverOnRoute(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        GitLabWebhookSecretToken.Issued issued = issueForHeldHook(target, SERVER_URL);
        assertThat(ingest(
                        connectionId(target), routeOf(issued), issued.token(), SERVER_URL, deliveryKey, bytes(payload)))
                .isEqualTo(HttpStatus.ACCEPTED);
    }

    /** The credential of the group webhook that {@code target}'s connection holds. A connection without one gets one. */
    private GitLabWebhookSecretToken.Issued issueForHeldHook(Workspace target, String serverUrl) {
        long connectionId = connectionId(target);
        if (connectionWebhooks.find(target.getId(), connectionId).hooks().isEmpty()) replaceHook(target);
        WebhookSet held = connectionWebhooks.find(target.getId(), connectionId);
        return webhookSecretToken.issue(GitLabProofFixture.route(
                connectionId,
                target.getId(),
                serverUrl,
                GROUP_ID,
                Objects.requireNonNull(held.registration()),
                held.single().orElseThrow().id()));
    }

    /** Gives {@code target}'s connection the group webhook of a new registration, as a completed replacement does. */
    private void replaceHook(Workspace target) {
        ConnectionWebhookFixtures.store(
                transactionTemplate,
                connectionRepository,
                connectionWebhooks,
                target.getId(),
                connectionId(target),
                ConnectionWebhookFixtures.groupHook(nextHookId.getAndIncrement(), null));
    }

    private void startClaimers() {
        claimers = StoredEventHandling.runningClaimers(eventConsumer, eventNotifications);
    }

    private void stopClaimers() {
        Objects.requireNonNull(claimers).stop();
        claimers = null;
    }

    /** The inbox rows of the event that {@link #ingest} sent with {@code deliveryKey}. */
    private long storedDeliveries(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        return Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT count(*) FROM provider_event WHERE delivery_key = ?",
                Long.class,
                dedupKey(target, payload, deliveryKey)));
    }

    private long storedEvent(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        return Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT id FROM provider_event WHERE delivery_key = ?",
                Long.class,
                dedupKey(target, payload, deliveryKey)));
    }

    private String dedupKey(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        return subjectKeyDeriver.deriveConnectionDedupKey(
                connectionId(target), bytes(payload), Map.of("X-Gitlab-Event-UUID", eventId(deliveryKey)));
    }

    /** The inbox keeps the event for a decision, it gets no proof, and its handler wrote nothing. */
    private void assertHeldWithoutProof(long event) {
        assertThat(eventJdbc.queryForMap("SELECT state, error_class FROM provider_event WHERE id = ?", event))
                .containsEntry("state", "DEAD")
                .containsEntry("error_class", GitLabProofFixture.UNPROVEN.getName());
        assertThat(eventJdbc.queryForObject(
                        "SELECT sender IS NULL FROM provider_event WHERE id = ?", Boolean.class, event))
                .isTrue();
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    private void assertEndedUnhandled(long event) {
        assertThat(eventJdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, event))
                .isEqualTo("DONE");
        assertThat(issueRepository.findAll()).noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    private String eventId(String deliveryKey) {
        return deliveryPrefix + "-" + deliveryKey;
    }

    private HttpStatusCode ingest(
            long connectionId, String route, String token, String instance, String deliveryKey, byte[] body)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", GitLabWebhookSignatureVerifier.PATH_PREFIX + connectionId + "/" + route);
        request.setContentType("application/json");
        request.setContent(body);
        request.addHeader("X-Gitlab-Token", token);
        request.addHeader("X-Gitlab-Instance", instance);
        request.addHeader("Idempotency-Key", eventId(deliveryKey));
        request.addHeader("X-Gitlab-Event-UUID", eventId(deliveryKey));
        return webhookPipeline
                .handle("gitlab", "/connections/" + connectionId + "/" + route, request)
                .getStatusCode();
    }

    private static String routeOf(GitLabWebhookClient.WebhookConfig hook) {
        String[] segments = URI.create(hook.url()).getRawPath().split("/", -1);
        return segments[segments.length - 2] + "/" + segments[segments.length - 1];
    }

    private static String routeOf(GitLabWebhookSecretToken.Issued issued) {
        return issued.keyId() + "/" + issued.routeId();
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            latch.await(20, SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private long connectionId(Workspace target) {
        return Objects.requireNonNull(connectionRepository
                .findActive(target.getId(), IntegrationKind.GITLAB)
                .orElseGet(() ->
                        connectionRepository.findByWorkspaceId(target.getId()).getFirst())
                .getId());
    }

    private void awaitAcknowledged() {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Objects.requireNonNullElse(
                                eventJdbc.queryForObject(
                                        "SELECT count(*) FROM provider_event WHERE state IN ('QUEUED', 'LEASED')",
                                        Long.class),
                                0L)
                        == 0);
    }

    private JsonNode fixture(String name) throws Exception {
        return objectMapper.readTree(new ClassPathResource(name).getContentAsByteArray());
    }

    private byte[] bytes(JsonNode payload) {
        return objectMapper.writeValueAsBytes(payload);
    }

    private static JsonNode projectCreate(String pathWithNamespace, long projectId) {
        ObjectNode payload = JsonNodeFactory.instance.objectNode();
        payload.put("event_name", "project_create");
        payload.put("name", pathWithNamespace.substring(pathWithNamespace.lastIndexOf('/') + 1));
        payload.put("path", pathWithNamespace.substring(pathWithNamespace.lastIndexOf('/') + 1));
        payload.put("path_with_namespace", pathWithNamespace);
        payload.put("project_id", projectId);
        payload.put("project_visibility", "private");
        return payload;
    }

    /** {@code payload} as if it happened in the project at {@code pathWithNamespace}. */
    private static JsonNode onProject(JsonNode payload, String pathWithNamespace, long projectId) {
        ObjectNode project = (ObjectNode) payload.get("project");
        project.put("id", projectId);
        project.put("path_with_namespace", pathWithNamespace);
        project.put("web_url", SERVER_URL + "/" + pathWithNamespace);
        if (payload.get("issue") instanceof ObjectNode issue) {
            ((ObjectNode) payload).put("project_id", projectId);
            ((ObjectNode) payload.get("object_attributes")).put("project_id", projectId);
            issue.put("project_id", projectId);
        }
        return payload;
    }

    private @Nullable Long storedOrganizationIdOf(Team team) {
        return jdbc.queryForObject("SELECT organization_id FROM team WHERE id = ?", Long.class, team.getId());
    }

    /** The subgroup the member fixture names, as team sync stores it. */
    private Team subgroupTeam() {
        return team(SUBGROUP_ID, organization(GROUP_ID, GROUP), "test-subgroup");
    }

    private Team team(long nativeId, Organization organization, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(organization.getProviderId());
        team.setName(slug);
        team.setSlug(slug);
        team.setHtmlUrl(SERVER_URL + "/" + organization.getLogin() + "/" + slug);
        team.setOrganization(organization);
        return teamRepository.save(team);
    }

    /** A project as GitLab reports it. */
    private static GitLabProjectResponse reported(long nativeId, String fullPath) {
        return new GitLabProjectResponse(
                "gid://gitlab/Project/" + nativeId,
                fullPath,
                fullPath.substring(fullPath.lastIndexOf('/') + 1),
                SERVER_URL + "/" + fullPath,
                null,
                "private",
                false,
                null,
                null,
                null,
                null);
    }

    private static GitLabGroupMemberResponse member(String access, int level) {
        return new GitLabGroupMemberResponse(
                new GitLabGroupMemberResponse.GitLabMemberUser(
                        "gid://gitlab/User/" + MEMBER_USER_ID, "ab12cde", "Muster, Max (Erika)", null, null, null),
                new GitLabGroupMemberResponse.GitLabAccessLevel(access, level),
                null,
                null);
    }

    /** A repository another workspace owns, outside this test's connected group. */
    private Repository foreignRepository(String nameWithOwner, long nativeId) {
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName(nameWithOwner.substring(nameWithOwner.lastIndexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(SERVER_URL + "/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseThrow()
                .getId()));
        return repositoryRepository.save(repository);
    }

    private long gitLabProviderId() {
        return Objects.requireNonNull(identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseThrow()
                .getId());
    }

    /** Connects a GitLab group the way workspace creation does, which starts its initialization. */
    private Workspace connectGroup() {
        Workspace saved = workspaceRepository.save(
                WorkspaceTestFixtures.gitLabPatWorkspace(GROUP).build());
        workspace = saved;
        connect.withToken(
                saved.getId(),
                new GitLabConfig(SERVER_URL, GROUP_ID, null),
                GROUP,
                tokenOf(saved),
                "event-routing-" + saved.getId());
        return saved;
    }

    private static String tokenOf(Workspace workspace) {
        return "glpat-test-" + workspace.getId();
    }

    /** Disconnects {@code target} and connects the same group again, with the same token and the same connection. */
    private void reconnect(Workspace target) {
        long connectionId = connectionId(target);
        ConnectionFixtures.end(
                connectionLifecycle, connectionRepository.findById(connectionId).orElseThrow());
        transactionTemplate.executeWithoutResult(status -> {
            Connection ended = connectionRepository.findById(connectionId).orElseThrow();
            ended.setCredentials(new BearerToken(tokenOf(target), null), credentialConverter);
            ConnectionFixtures.connect(connectionLifecycle, ended);
        });
    }

    /** A GitLab workspace connected by an earlier run, with its group known. */
    private Workspace persistedWorkspace() {
        Workspace saved = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository, connectionRepository, WorkspaceTestFixtures.gitLabPatWorkspace(GROUP), SERVER_URL);
        workspace = saved;
        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRepository, saved.getId(), IntegrationKind.GITLAB, tokenOf(saved));
        connectionSettings.update(
                saved.getId(), IntegrationKind.GITLAB, config -> ((GitLabConfig) config).withGitlabGroupId(GROUP_ID));
        return saved;
    }

    /** The provider row, which the creation of a workspace stores with its owner before the connection starts. */
    private IdentityProvider gitLabProvider() {
        return identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseGet(() ->
                        identityProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER_URL)));
    }

    /** The stored row of a group, which the group sync writes. */
    private Organization organization(long nativeId, String path) {
        long providerId = gitLabProviderId();
        return organizationRepository
                .findByNativeIdAndProviderId(nativeId, providerId)
                .orElseGet(() -> {
                    Organization organization = new Organization();
                    organization.setNativeId(nativeId);
                    organization.setLogin(path);
                    organization.setName(path);
                    organization.setAvatarUrl("");
                    organization.setHtmlUrl(SERVER_URL + "/" + path);
                    organization.setCreatedAt(Instant.now());
                    organization.setUpdatedAt(Instant.now());
                    organization.setProviderId(providerId);
                    return organizationRepository.save(organization);
                });
    }

    /** The rows GitLab project discovery writes for the group's one project. */
    private Repository discoveredRepository() {
        return repositoryRepository.findByNameWithOwner(REPOSITORY).orElseGet(() -> {
            IdentityProvider provider = gitLabProvider();
            Organization organization = organization(GROUP_ID, GROUP);

            Repository repository = new Repository();
            repository.setNativeId(REPOSITORY_NATIVE_ID);
            repository.setName("demo-repository");
            repository.setNameWithOwner(REPOSITORY);
            repository.setHtmlUrl(SERVER_URL + "/" + REPOSITORY);
            repository.setVisibility(Repository.Visibility.PRIVATE);
            repository.setDefaultBranch("main");
            repository.setCreatedAt(Instant.now());
            repository.setUpdatedAt(Instant.now());
            repository.setOrganization(organization);
            repository.setProviderId(Objects.requireNonNull(provider.getId()));
            return repositoryRepository.save(repository);
        });
    }

    private void holdFullSync() {
        when(groupMemberSync.connectedOrganization(anyLong(), anyString())).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return Optional.empty();
        });
    }

    /** What an administrator's "Sync now" runs. */
    private void reconcile(Workspace target) {
        syncStatusService.triggerSync(target.getId(), connectionId(target), SyncJobType.RECONCILIATION, null);
    }

    /** The scope sync with discovery and group members, and no other GitLab sync service. */
    private GitLabScopeSync scopeSyncWithoutRepositoryServices() {
        SyncTargetProvider syncTargets = beans.getBean(SyncTargetProvider.class);
        RepositorySources repositorySources = beans.getBean(RepositorySources.class);
        GitLabRepositorySync repositorySync = new GitLabRepositorySync(
                syncTargets,
                repositoryRepository,
                beans.getBean(ProjectRepository.class),
                beans.getBean(GitLabGraphQlClientProvider.class),
                repositorySources,
                projectSyncService,
                beans.getBean(ActivityLedgerRepair.class),
                admission,
                beans.getBean(GitLabReadProgress.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        return new GitLabScopeSync(
                syncTargets,
                beans.getBean(SyncContextProvider.class),
                deletionSweepService,
                beans.getBean(GitLabOrganizationLinkService.class),
                repositoryMonitors,
                beans.getBean(WorkspaceLookup.class),
                repositorySync,
                groupSync,
                groupMemberSync,
                null,
                null);
    }

    private @Nullable Long webhookId(Workspace target) {
        return connectionWebhooks
                .find(target.getId(), connectionId(target))
                .single()
                .map(Hook::nativeId)
                .map(Long::valueOf)
                .orElse(null);
    }

    private void awaitMonitoringIdle() {
        ThreadPoolTaskExecutor executor = Objects.requireNonNull(monitoringExecutor);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> executor.getActiveCount() == 0 && executor.getQueueSize() == 0);
    }

    private void assertIssueAndNotePersistedOnce() throws Exception {
        await().atMost(Duration.ofSeconds(20)).until(() -> commentsWithNativeId() == 1);
        assertThat(issueRepository.findAll())
                .filteredOn(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()))
                .singleElement()
                .satisfies(issue -> assertThat(issue.getNumber()).isEqualTo(5));
        transactionTemplate.executeWithoutResult(status -> assertThat(issueCommentRepository.findAll())
                .filteredOn(comment -> NATIVE_NOTE_ID.equals(comment.getNativeId()))
                .singleElement()
                .extracting(IssueComment::getIssue)
                .satisfies(issue ->
                        assertThat(Objects.requireNonNull(issue).getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
        // The handler commits before its event ends, so the event's end can trail the rows.
        awaitAcknowledged();
        assertThat(eventJdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE provider = 'gitlab' AND attempt > 1", Long.class))
                .isZero();
    }

    private long commentsWithNativeId() {
        return issueCommentRepository.findAll().stream()
                .filter(comment -> NATIVE_NOTE_ID.equals(comment.getNativeId()))
                .count();
    }
}
