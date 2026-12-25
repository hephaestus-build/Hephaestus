package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.OwnInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventClaimers;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventNotifications;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.inbox.UnprovenDeliveryException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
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
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuetype.GitLabIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabRepositorySync;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.api.ConnectionHealth;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncJobDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncJobProgressDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActivationService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncContextProvider;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@ResourceLock(value = "instance.public.address", mode = ResourceAccessMode.READ)
@ResourceLock(value = OwnInbox.GITLAB_WEBHOOKS, mode = ResourceAccessMode.READ)
class GitLabWorkspaceEventRoutingIntegrationTest extends BaseIntegrationTest {

    /** The server, the group and the ids of this test, so the rows of another test never match. */
    private final long own = Unique.id();

    private final String serverUrl = "https://gitlab-" + own + ".lrz.de";
    private final String elsewhereUrl = "https://gitlab-" + own + ".example.com";
    private final String group = Unique.name("hephaestustest");
    private final String otherGroup = Unique.name("othergroup");
    private final String renamedGroup = Unique.name("renamed-group");
    private final String demoProject = group + "/demo-repository";
    private final String nestedProject = group + "/test-subgroup/nested-demo";
    private final long groupId = Unique.id();
    private final Long openedIssue = Unique.id();
    private final Long createdNote = Unique.id();

    private static final long OTHER_GROUP_ID = 777L;
    private static final long WEBHOOK_ID = 99L;
    private static final long NESTED_PROJECT_ID = 777L;
    private static final long SUBGROUP_ID = 319723L;
    private static final long MEMBER_USER_ID = 90001L;
    private static final long REPOSITORY_NATIVE_ID = 246765L;
    private static final int MERGE_REQUEST_IID = 2;
    private static final String HOOK_MERGE_COMMIT = "b186370e62e2ae348df64fb187c13aff4008457b";
    private static final Instant MERGED_AT = Instant.parse("2026-01-31T18:04:07Z");
    private static final int CLOSED_ISSUE_IID = 5;
    private static final List<String> PROOF_HEADERS =
            List.of(ProviderEvent.ROUTE_REGISTRATION, ProviderEvent.ROUTE_HOOK, ProviderEvent.ROUTE_LIFECYCLE);

    /** The test profile's executor drops connect-time initialization; these tests run it. */
    private final ThreadPoolTaskExecutor monitoring = new ThreadPoolTaskExecutor();

    @Autowired
    @Qualifier("monitoringExecutor")
    private AsyncTaskExecutor monitoringExecutor;

    @Autowired
    private SyncSchedulerProperties syncProperties;

    // Discovery and issue types are the only GitLab sync services that the scope sync uses here.
    @OwnMock
    private GitLabGroupSyncService groupSync;

    @OwnMock
    private GitLabIssueTypeSyncService issueTypeSync;

    @OwnMock
    private GitLabWebhookClient gitLabWebhookClient;

    @OwnMock
    private GitLabTokenRotationClient gitLabTokenRotationClient;

    @OwnMock
    private GitLabDeletionSweepService deletionSweepService;

    @OwnMock
    private GitLabMergeRequestReadinessReader readinessReader;

    @OwnMock
    private GitLabClosingIssueClient closingIssueClient;

    @SuppressWarnings("UnusedVariable") // Without the mock, the sync would ask GitLab for discussions.
    @OwnMock
    private GitLabDiscussionSyncService discussionSyncService;

    @OwnSpy
    private GitLabProjectSyncService projectSyncService;

    @OwnSpy
    private GitLabClient gitlab;

    @Autowired
    private GitLabTeamSyncService teamSyncService;

    @OwnSpy
    private GitLabUserService gitLabUserService;

    @Autowired
    private WorkspaceActivationService workspaceActivationService;

    @Autowired
    private SyncJobService syncJobService;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private SyncStatusService syncStatusService;

    @Autowired
    private WebhookIngestPipeline webhookPipeline;

    /** The server's inbox, with the events of this test alone. */
    private OwnInbox inbox;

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
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private SharedEventRecorder scmEvents;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GitLabRepositoryMonitors repositoryMonitors;

    @Autowired
    private GitLabInitializationService initializationService;

    @OwnSpy
    private GitLabScopeSync scopeSync;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private GitLabProjectAdmission admission;

    /** Workspace creation reads selected projects through it; GitLab itself is not reachable here. */
    @OwnSpy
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
    private @Nullable Thread restart;

    @Autowired
    private GitLabInstance gitLabInstance;

    @Autowired
    private PublicApiUrls publicApiUrls;

    private Answer confirmed(TokenCheck.Repository... chosen) {
        return new Answer.Confirmed(
                new GitLabConfig(serverUrl, groupId, null),
                new TokenCheck.Account(group, AccountType.ORG),
                List.of(chosen));
    }

    @BeforeEach
    void setUp() throws Exception {
        OfflineNetwork.answer(URI.create(serverUrl).getHost(), OfflineNetwork.PUBLIC_ADDRESS);
        inbox = new OwnInbox(beans);
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        OwnDoubles.use(gitLabInstance, () -> serverUrl);
        monitoring.setThreadNamePrefix("test-monitoring-");
        monitoring.initialize();
        // Its thread belongs to the test that starts it.
        monitoring.execute(() -> {});
        OwnDoubles.use(monitoringExecutor, monitoring);
        OwnDoubles.useWith(
                beans,
                workspaceActivationService,
                new SyncSchedulerProperties(
                        true,
                        syncProperties.timeframeDays(),
                        syncProperties.cron(),
                        syncProperties.cooldownMinutes(),
                        syncProperties.backfill(),
                        syncProperties.filters()));
        // A spy of the service itself, because it asks itself for the group.
        var teams = spy(AopTestUtils.<GitLabTeamSyncService>getTargetObject(teamSyncService));
        OwnDoubles.use(teamSyncService, teams);
        teamSyncService = teams;
        startClaimers();
        doReturn(confirmed()).when(tokenCheck).check(any());

        // The lifecycle sync after initialization runs the scope sync with discovery and issue types only.
        doAnswer(invocation -> scopeSyncWithoutRepositoryServices()
                        .syncIfActive(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)))
                .when(scopeSync)
                .syncIfActive(anyLong(), any(), any());
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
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
                    var access = (GitLabCalls.Access) OwnDoubles.real(invocation);
                    workspaceOf.put(access, invocation.getArgument(0));
                    return access;
                })
                .when(gitlab)
                .ofWorkspace(anyLong());
        doAnswer(invocation -> projectSyncService.fetchProject(
                        Objects.requireNonNull(workspaceOf.get(invocation.<GitLabCalls.Access>getArgument(0))),
                        invocation.<String>getArgument(1)))
                .when(projectSyncService)
                .fetchProject(any(GitLabCalls.Access.class), anyString());
        doReturn(reportedUsers()).when(gitLabUserService).fetchCanonicalUsers(anyLong(), anyCollection());
        when(gitLabTokenRotationClient.probe(
                        argThat(credentials -> credentials != null && serverUrl.equals(credentials.serverUrl()))))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(1L, 93L, null));
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), eq(groupId), any()))
                .thenAnswer(invocation -> registerHook(invocation.getArgument(2)));
        when(gitLabWebhookClient.listGroupWebhooks(anyLong(), eq(groupId)))
                .thenAnswer(invocation -> List.copyOf(hooks));
        when(gitLabWebhookClient.getGroupWebhook(anyLong(), eq(groupId), anyLong()))
                .thenAnswer(invocation -> hooks.stream()
                        .filter(hook -> hook.id() == (long) invocation.getArgument(2))
                        .findFirst());
        when(gitLabWebhookClient.listGroupWebhooksWithCredentials(anyString(), anyString(), eq(groupId)))
                .thenAnswer(invocation -> List.copyOf(hooks));
        when(gitLabWebhookClient.deregisterGroupWebhookWithCredentials(
                        anyString(), anyString(), eq(groupId), anyLong(), any()))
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
            if (restart != null) {
                restart.join(Duration.ofSeconds(10));
            }
            awaitMonitoringIdle();
            awaitAcknowledged();
        } finally {
            if (claimers != null) claimers.stop();
            inbox.close();
            monitoring.shutdown();
        }
    }

    @Test
    void shouldRetainDiscoveryRateLimitInFinishedInitialJob() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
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
    void shouldRetainPartialDiscoveryWithoutClaimingARateLimitAndLinkTheGroupOnTheNextSync() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
                .thenReturn(GitLabSyncResult.withErrors(List.of(), 1, 1, 0, 0));

        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        SyncJob job = finishedInitialJob(connected);

        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(SyncJobDTO.from(job).progress())
                .isEqualTo(new SyncJobProgressDTO(
                        "repositories", "Project discovery completed with warnings.", group, null, null));
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(workspaceRepository.findById(connected.getId()).orElseThrow().getOrganizationId())
                .isNull();

        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
                .thenAnswer(invocation -> GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0));
        reconcile(connected);

        assertThat(workspaceRepository.findById(connected.getId()).orElseThrow().getOrganizationId())
                .isEqualTo(organizationRepository
                        .findByLoginIgnoreCaseAndProviderId(group, gitLabProviderId())
                        .orElseThrow()
                        .getId());
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isTrue();
    }

    private SyncJob finishedInitialJob(Workspace target) {
        Connection connection = connectionRepository
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        target.getId(), IntegrationKind.GITLAB, ConnectionState.ACTIVE)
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

        releaseSync.countDown();
        awaitMonitoringIdle();
        SyncJob job = finishedInitialJob(connected);
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(job.getErrorSummary()).isNull();
    }

    @Test
    void shouldStoreNothingFromAHookThatTheConnectionHasNotRecordedYetOrNoLongerHolds() throws Exception {
        AtomicBoolean deliveredEarly = new AtomicBoolean();
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), eq(groupId), any()))
                .thenAnswer(invocation -> {
                    GitLabWebhookClient.WebhookInfo hook = registerHook(invocation.getArgument(2));
                    if (deliveredEarly.compareAndSet(false, true)) {
                        deliver(Objects.requireNonNull(workspace), fixture("gitlab/issue.open.json"), "early");
                    }
                    return hook;
                });

        Workspace connected = connectGroup();
        awaitMonitoringIdle();

        assertThat(deliveredEarly).isTrue();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertStoredIssueEvents(connected, "early", 0);
        deliver(connected, fixture("gitlab/issue.open.json"), "recorded");
        assertStoredIssueEvents(connected, "recorded", 1);
        // An event that is still handled while its connection is suspended waits five seconds for its next attempt.
        awaitAcknowledged();

        // The same group again, on the same connection.
        long connectionId = connectionId(connected);
        GitLabWebhookClient.WebhookConfig earlier = registeredHooks.getLast();
        reconnect(connected);
        awaitMonitoringIdle();
        assertThat(connectionId(connected)).isEqualTo(connectionId);
        assertThat(ingest(
                        connectionId,
                        routeOf(earlier),
                        earlier.token(),
                        serverUrl,
                        "before-the-reconnect",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        assertStoredIssueEvents(connected, "before-the-reconnect", 0);
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "after-the-reconnect");
        assertStoredIssueEvents(connected, "after-the-reconnect", 1);
        awaitAcknowledged();

        GitLabWebhookSecretToken.Issued replaced = issueForHeldHook(connected, serverUrl);
        replaceHook(connected);
        assertThat(ingest(
                        connectionId,
                        routeOf(replaced),
                        replaced.token(),
                        serverUrl,
                        "on-the-replaced-hook",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        assertStoredIssueEvents(connected, "on-the-replaced-hook", 0);
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "on-the-new-hook");
        assertStoredIssueEvents(connected, "on-the-new-hook", 1);
    }

    private void assertStoredIssueEvents(Workspace target, String deliveryKey, long expected) throws Exception {
        assertThat(storedDeliveries(target, fixture("gitlab/issue.open.json"), deliveryKey))
                .as("events stored for the delivery %s", deliveryKey)
                .isEqualTo(expected);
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
    void shouldNotHandleAnEventWhenTheSameGroupIsReconnectedWhileItWaitsOrWhileGitLabIsRead() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("gitlab/issue.open.json"), "waited");
        assertStoredIssueEvents(connected, "waited", 1);

        reconnect(connected);
        awaitMonitoringIdle();
        startClaimers();

        awaitAcknowledged();
        assertEndedUnhandled(storedEvent(connected, fixture("gitlab/issue.open.json"), "waited"));

        AtomicBoolean reconnected = new AtomicBoolean();
        doAnswer(invocation -> {
                    if (reconnected.compareAndSet(false, true)) reconnect(connected);
                    return reportedUsers();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "read");

        awaitAcknowledged();
        assertThat(reconnected).isTrue();
        awaitMonitoringIdle();
        assertThat(storedIssues(openedIssue))
                .as("the event that was read while the group was reconnected")
                .isZero();

        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "issue");
        deliverOnRoute(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldHoldAnEventOfAnEarlierVersionAndEndOneWithAMalformedProof() throws Exception {
        Workspace connected = connectedBefore();
        stopClaimers();
        JsonNode payload = fixture("gitlab/issue.open.json");
        deliverOnRoute(connected, payload, "legacy");
        long queuedBefore = storedEvent(connected, payload, "legacy");
        for (String header : PROOF_HEADERS) {
            eventJdbc.update(
                    "UPDATE provider_event SET headers = headers - ?::text WHERE id = ?", header, queuedBefore);
        }
        // A server of an earlier version that still runs names the route of the connection, with the path of the
        // group, but no registration.
        inbox.store()
                .store(List.of(new InboxArrivals.Arrival(
                        connected.getId(),
                        IntegrationKind.GITLAB,
                        subjectKeyDeriver.deriveConnectionSubject(connectionId(connected), payload),
                        dedupKey(connected, payload, "late"),
                        false,
                        Map.of(
                                ProviderEvent.ROUTE_WORKSPACE,
                                Long.toString(connected.getId()),
                                ProviderEvent.ROUTE_ORIGIN,
                                serverUrl,
                                ProviderEvent.ROUTE_GROUP_ID,
                                Long.toString(groupId),
                                "Hephaestus-Route-Group-Path",
                                group),
                        bytes(payload))));
        deliverOnRoute(connected, payload, "malformed");
        long malformed = storedEvent(connected, payload, "malformed");
        eventJdbc.update(
                "UPDATE provider_event SET headers = headers || jsonb_build_object(?::text, 'other') WHERE id = ?",
                ProviderEvent.ROUTE_REGISTRATION,
                malformed);

        startClaimers();
        awaitAcknowledged();
        assertHeldWithoutProof(queuedBefore);
        assertHeldWithoutProof(storedEvent(connected, payload, "late"));
        assertEndedUnhandled(malformed);

        assertThat(inbox.store().replay(connected.getId(), queuedBefore, 1L)).isPresent();
        awaitAcknowledged();
        assertHeldWithoutProof(queuedBefore);

        // A held event does not stop the events after it.
        deliverOnRoute(connected, payload, "issue");
        deliverOnRoute(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldPersistQueuedEventsWhileRestartedWorkspaceIsSyncing() throws Exception {
        Workspace restarted = persistedWorkspace();
        repositoryToMonitorRepository.save(
                WorkspaceTestFixtures.repositoryMonitor(restarted, demoProject, REPOSITORY_NATIVE_ID));
        discoveredRepository();
        deliverOnRoute(restarted, fixture("gitlab/issue.open.json"), "issue");
        deliverOnRoute(restarted, fixture("gitlab/note.issue.create.json"), "note");
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl))).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0);
        });

        restart = Thread.ofVirtual().start(() -> workspaceActivationService.activateWorkspace(restarted));

        assertThat(syncBlocked.await(30, SECONDS)).isTrue();
        assertIssueAndNotePersistedOnce();
    }

    /** The webhook does not wait for the first discovery, so its first deliveries can name a project without a row. */
    @Test
    void shouldHandleEventsDeliveredBeforeTheFirstDiscoveryEnds() throws Exception {
        gitLabProvider();
        doReturn(Optional.of(reported(REPOSITORY_NATIVE_ID, demoProject)))
                .when(projectSyncService)
                .fetchProject(anyLong(), eq(demoProject));
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl))).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0);
        });

        Workspace connected = connectGroup();

        assertThat(syncBlocked.await(30, SECONDS)).isTrue();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(repositoryRepository.findByNameWithOwner(demoProject)).isEmpty();
        deliver(connected, fixture("gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isTrue();
    }

    /** Another run can check the token beside the registration, and its result changes the connection. */
    @Test
    void shouldHoldAWebhookWhenTheTokenCheckEndsDuringItsRegistration() throws Exception {
        AtomicBoolean checked = new AtomicBoolean();
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), eq(groupId), any()))
                .thenAnswer(invocation -> {
                    if (checked.compareAndSet(false, true)) {
                        connectionSettings.update(
                                invocation.<Long>getArgument(0),
                                IntegrationKind.GITLAB,
                                config -> ((GitLabConfig) config)
                                        .withTokenMetadata(
                                                new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null)));
                    }
                    return registerHook(invocation.getArgument(2));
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
    void shouldHandleANestedProjectAndItsFirstWorkWhenTheyArriveThroughTheConnectionRoute() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Team subgroup = subgroupTeam();
        String subgroupPath = group + "/test-subgroup";
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, nestedProject)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), NESTED_PROJECT_ID);
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID, subgroupPath, "test-subgroup", null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        doReturn(Optional.of(List.of(member("MAINTAINER", 40))))
                .when(teamSyncService)
                .fetchMembership(connected.getId(), subgroupPath, SUBGROUP_ID, MEMBER_USER_ID, false);

        deliver(connected, projectCreate(nestedProject, NESTED_PROJECT_ID), "project");
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), nestedProject, NESTED_PROJECT_ID), "issue");
        deliver(
                connected,
                onProject(fixture("gitlab/note.issue.create.json"), nestedProject, NESTED_PROJECT_ID),
                "note");
        // GitLab retries a delivery with the same idempotency key; it is published once.
        deliver(
                connected,
                onProject(fixture("gitlab/note.issue.create.json"), nestedProject, NESTED_PROJECT_ID),
                "note");
        deliver(connected, fixture("gitlab/member.add.json"), "member");

        assertIssueAndNotePersistedOnce();
        Repository nested =
                repositoryRepository.findByNameWithOwner(nestedProject).orElseThrow();
        assertThat(nested.getNativeId()).isEqualTo(NESTED_PROJECT_ID);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), nestedProject))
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
    void shouldNotLetOneConnectionActForAnotherOutsideItsGroupOrAfterItEnded() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        groupIsNowAt(connected, group);
        Workspace other = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(otherGroup),
                serverUrl);
        Repository otherRepository = foreignRepository(otherGroup + "/secret-project", 555L);
        repositoryToMonitorRepository.save(WorkspaceTestFixtures.repositoryMonitor(
                other, otherRepository.getNameWithOwner(), otherRepository.getNativeId()));
        GitLabWebhookClient.WebhookConfig hook = registeredHooks.getLast();
        byte[] outside = bytes(onProject(fixture("gitlab/issue.open.json"), otherGroup + "/secret-project", 555L));

        assertThat(ingest(connectionId(other), routeOf(hook), hook.token(), serverUrl, "a-to-b", outside))
                .as("a credential replayed to another connection's endpoint")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ingest(connectionId(connected), routeOf(hook), hook.token(), elsewhereUrl, "forged", outside))
                .as("an instance header that contradicts the signed origin")
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(ingest(connectionId(connected), routeOf(hook), hook.token(), serverUrl, "outside", outside))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(storedIssues(openedIssue)).isZero();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(
                        connected.getId(), otherRepository.getNameWithOwner()))
                .isFalse();

        // Events that name a path of the group with the project or the group of the other workspace.
        String forgedPath = group + "/renamed-secret";
        doReturn(Optional.of(reported(555L, otherRepository.getNameWithOwner())))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), 555L);
        doReturn(Optional.of(reported(discoveredRepository().getNativeId(), demoProject)))
                .when(projectSyncService)
                .fetchProject(connected.getId(), demoProject);
        Team foreignTeam = team(888L, organization(OTHER_GROUP_ID, otherGroup), "team");
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/888", otherGroup + "/team", "team", null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), 888L);
        ObjectNode rename = (ObjectNode) projectCreate(forgedPath, 555L);
        rename.put("event_name", "project_rename");
        rename.put("old_path_with_namespace", otherRepository.getNameWithOwner());
        deliver(connected, rename, "forged-rename");
        ObjectNode transfer = rename.deepCopy();
        transfer.put("event_name", "project_transfer");
        deliver(connected, transfer, "forged-transfer");
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), demoProject, 555L), "forged-issue");
        ObjectNode subgroup = JsonNodeFactory.instance.objectNode();
        subgroup.put("event_name", "subgroup_create");
        subgroup.put("group_id", 888L);
        subgroup.put("full_path", group + "/forged");
        subgroup.put("name", "forged");
        deliver(connected, subgroup, "forged-subgroup");

        awaitAcknowledged();
        Team untouched = teamRepository.findById(foreignTeam.getId()).orElseThrow();
        assertThat(untouched.getName()).isEqualTo("team");
        assertThat(storedOrganizationIdOf(untouched))
                .isEqualTo(organization(OTHER_GROUP_ID, otherGroup).getId());
        Repository unchanged =
                repositoryRepository.findById(otherRepository.getId()).orElseThrow();
        assertThat(unchanged.getNameWithOwner()).isEqualTo(otherGroup + "/secret-project");
        assertThat(unchanged.getNativeId()).isEqualTo(555L);
        assertThat(repositoryRepository.findByNameWithOwner(forgedPath)).isEmpty();
        assertThat(storedIssues(openedIssue)).isZero();

        // The route of a connection that ended, and the route of a connection that never was.
        Connection connection =
                connectionRepository.findById(connectionId(connected)).orElseThrow();
        ReflectionTestUtils.setField(connection, "state", ConnectionState.DISCONNECTED);
        connectionRepository.save(connection);
        assertThat(ingest(
                        connectionId(connected),
                        routeOf(hook),
                        hook.token(),
                        serverUrl,
                        "inactive",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        GitLabWebhookSecretToken.Issued unknownRoute = webhookSecretToken.issue(new GitLabWebhookRoute(
                999_999L, connected.getId(), serverUrl, groupId, UUID.randomUUID(), UUID.randomUUID(), null));
        assertThat(ingest(
                        999_999L,
                        routeOf(unknownRoute),
                        unknownRoute.token(),
                        serverUrl,
                        "unknown",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(storedIssues(openedIssue)).isZero();
    }

    @Test
    void shouldAskForTheGroupOnceWhenGitLabRefusesTheToken() throws Exception {
        Workspace connected = connectedBefore();
        // The client records the refusal before the read fails.
        doAnswer(invocation -> {
                    connectionProblems.observeCredential(
                            IntegrationKind.GITLAB, connected.getId(), tokenOf(connected), true);
                    throw new IllegalStateException("GitLab refused the token");
                })
                .when(teamSyncService)
                .fetchGroup(connected.getId(), groupId);

        deliverOnRoute(
                connected, onProject(fixture("gitlab/issue.open.json"), otherGroup + "/project", 555L), "outside");

        // The event waits for a token that GitLab accepts.
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Objects.equals(eventJdbc.queryForObject("""
                                SELECT count(*) FROM provider_event
                                WHERE workspace_id = ? AND credential_wait_started_at IS NOT NULL
                                """, Long.class, connected.getId()), 1L));
        verify(teamSyncService, times(1)).fetchGroup(connected.getId(), groupId);
        assertThat(inbox.count("DEAD")).isZero();
        // It waits for longer than this test, and tearDown() waits until no event is open.
        eventJdbc.update(
                "DELETE FROM provider_event WHERE workspace_id = ? AND credential_wait_started_at IS NOT NULL",
                connected.getId());
    }

    @Test
    void shouldStoreTheSubgroupReportedOnTheAdmittedConnection() throws Exception {
        Workspace connected = connectedBefore();
        // Stores the organization of the group too, without which no team is stored.
        discoveredRepository();
        String path = group + "/confirmed";
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID,
                        path,
                        "Confirmed",
                        null,
                        serverUrl + "/" + path,
                        "private",
                        null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        deliverOnRoute(connected, fixture("gitlab/subgroup.create.json"), "subgroup-created");
        awaitAcknowledged();

        var provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseThrow();
        var stored = teamRepository
                .findByNativeIdAndProviderId(SUBGROUP_ID, Objects.requireNonNull(provider.getId()))
                .orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(stored.getSlug()).isEqualTo("confirmed");
        assertThat(storedOrganizationIdOf(stored))
                .isEqualTo(organization(groupId, group).getId());
    }

    /** GitLab leaves the parent out when the connection cannot see it, which does not make the subgroup a top level. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreTheReportedParentOfASubgroupAndKeepTheStoredOneWhenNoneIsReported(boolean reported)
            throws Exception {
        Workspace connected = connectedBefore();
        Team root = team(groupId, organization(groupId, group), "root");
        Team former = team(888L, organization(groupId, group), "former-parent");
        Team subgroup = subgroupTeam();
        subgroup.setParentId(former.getId());
        teamRepository.save(subgroup);
        String path = group + "/test-subgroup";
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID,
                        path,
                        "Confirmed",
                        null,
                        serverUrl + "/" + path,
                        "private",
                        reported
                                ? new GitLabDescendantGroupResponse.ParentRef("gid://gitlab/Group/" + groupId, group)
                                : null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), SUBGROUP_ID);

        deliverOnRoute(connected, fixture("gitlab/subgroup.create.json"), "subgroup-parent");
        awaitAcknowledged();

        Team stored = teamRepository.findById(subgroup.getId()).orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(stored.getParentId()).isEqualTo(reported ? root.getId() : former.getId());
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
        String moved = otherGroup + "/demo-repository";
        doReturn(Optional.of(reported(project.getNativeId(), moved)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), project.getNativeId());
        ObjectNode transfer = (ObjectNode) projectCreate(moved, project.getNativeId());
        transfer.put("event_name", "project_transfer");

        groupIsNowAt(connected, group);
        deliver(connected, transfer, "moved-out-of-the-last-workspace");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(connected.getId(), project.getNativeId()))
                .isEmpty();
        assertThat(repositoryRepository.findById(project.getId())).isEmpty();
    }

    @Test
    void shouldFollowTheGroupToThePathThatItHasNow() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Repository project = discoveredRepository();
        String renamed = renamedGroup + "/demo-repository";
        Team team = subgroupTeam();
        Organization before = organization(groupId + 1, renamedGroup);
        Team teamBefore = team(SUBGROUP_ID + 1, before, "test-subgroup");
        doReturn(Optional.of(reported(project.getNativeId(), renamed)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), project.getNativeId());
        groupIsNowAt(connected, renamedGroup);
        ObjectNode update = (ObjectNode) projectCreate(renamed, project.getNativeId());
        update.put("event_name", "project_update");

        deliver(connected, update, "group-renamed");

        awaitAcknowledged();
        assertThat(workspaceRepository.findById(connected.getId()).orElseThrow().getAccountLogin())
                .isEqualTo(renamedGroup);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(connected.getId(), project.getNativeId()))
                .hasSize(1);
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(renamed);
        assertThat(organizationRepository
                        .findByNativeIdAndProviderId(groupId, gitLabProviderId())
                        .orElseThrow()
                        .getLogin())
                .isEqualTo(renamedGroup);
        Team kept = teamRepository.findById(team.getId()).orElseThrow();
        assertThat(kept.belongsTo(organization(groupId, renamedGroup).getId())).isTrue();
        assertThat(kept.getSlug()).isEqualTo("test-subgroup");
        // The group that had the path before keeps its team.
        assertThat(organizationRepository.findById(before.getId()).orElseThrow().getLogin())
                .isEqualTo("RENAMED_" + before.getId());
        assertThat(teamRepository.findById(teamBefore.getId()).orElseThrow().belongsTo(before.getId()))
                .isTrue();

        // The hook from before the new path still delivers.
        deliver(connected, onProject(fixture("gitlab/issue.open.json"), renamed, project.getNativeId()), "work");

        awaitAcknowledged();
        assertThat(storedIssues(openedIssue)).isPositive();
    }

    private void groupIsNowAt(Workspace connected, String path) {
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + groupId, path, path, null, null, null, null)))
                .when(teamSyncService)
                .fetchGroup(connected.getId(), groupId);
    }

    private void assertMoveOutStopsOnlyThisWorkspacesMonitor(boolean destinationFirst) throws Exception {
        Workspace connected = connectedBefore();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        String moved = otherGroup + "/demo-repository";
        Workspace destination = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(otherGroup),
                serverUrl);
        RepositoryToMonitor destinationMonitor = WorkspaceTestFixtures.repositoryMonitor(destination, moved, projectId);
        repositoryToMonitorRepository.save(destinationMonitor);
        RepositoryToMonitor own = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject)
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

        groupIsNowAt(connected, group);
        deliverOnRoute(connected, transfer, "moved-out");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(connected.getId(), projectId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(destination.getId(), moved))
                .isTrue();
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(destinationFirst ? moved : demoProject);
    }

    @Test
    void shouldFollowARenameThatADiscoveryListsOrAnotherWorkspaceRecordedFirst() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        long original = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspaceId, demoProject)
                .orElseThrow()
                .getId();
        String listedAs = group + "/listed-repository";
        project.setNameWithOwner(listedAs);
        Repository listed = repositoryRepository.save(project);

        assertThat(repositoryMonitors.monitorAllowed(
                        workspaceRepository.findById(workspaceId).orElseThrow(), List.of(listed)))
                .isZero();

        assertOnlyMonitor(workspaceId, projectId, original, listedAs);

        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        selecting.setRepositorySelection(RepositorySelection.SELECTED);
        workspaceRepository.save(selecting);
        String renamed = group + "/renamed-repository";
        listed.setNameWithOwner(renamed);
        repositoryRepository.save(listed);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);
        ObjectNode rename = (ObjectNode) projectCreate(renamed, projectId);
        rename.put("event_name", "project_rename");

        deliverOnRoute(connected, rename, "renamed-elsewhere-first");

        awaitAcknowledged();
        assertOnlyMonitor(workspaceId, projectId, original, renamed);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(workspaceId, listedAs))
                .isFalse();
        assertThat(repositoryRepository.findById(project.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo(renamed);
    }

    private void assertOnlyMonitor(long workspaceId, long projectId, long monitorId, String path) {
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, projectId))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(monitorId);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(path);
                });
    }

    @Test
    void shouldStoreNothingFromANewProjectAfterAnAdminNarrowsTheWorkspaceToItsMonitoredProjects() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspaceId, demoProject)
                .orElseThrow()
                .getId();

        assertThat(selectProjects(connected, RepositorySelection.SELECTED)).isEqualTo(RepositorySelection.SELECTED);

        long createdId = 2_216_040L;
        // GitLab reports the project inside the connected group; only the selection keeps it out.
        String created = group + "/test-subgroup/created-after-narrowing";
        doReturn(Optional.of(reported(createdId, created)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, createdId);
        doReturn(Optional.of(reported(createdId, created)))
                .when(projectSyncService)
                .fetchProject(workspaceId, created);
        deliverOnRoute(connected, projectCreate(created, createdId), "created-after-narrowing");
        long createdIssueId = Unique.id();
        JsonNode createdIssue = onProject(fixture("gitlab/issue.open.json"), created, createdId);
        ((ObjectNode) createdIssue.get("object_attributes")).put("id", createdIssueId);
        deliverOnRoute(connected, createdIssue, "issue-after-narrowing");
        awaitAcknowledged();
        long siblingId = 2_216_042L;
        Repository sibling = foreignRepository(group + "/discovered-after-narrowing", siblingId);
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
                .thenAnswer(
                        invocation -> GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0));
        initializationService.initialize(
                workspaceRepository.findById(workspaceId).orElseThrow());

        assertThat(repositoryRepository.findByNativeIdAndProviderId(createdId, gitLabProviderId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(created)).isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, createdId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, siblingId))
                .isEmpty();
        assertThat(storedIssues(createdIssueId)).isZero();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, REPOSITORY_NATIVE_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(kept));

        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "kept-issue-after-narrowing");
        long keptRepositoryId = discoveredRepository().getId();
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(issueRepository.findByRepositoryIdAndNumber(keptRepositoryId, 5))
                        .hasValueSatisfying(
                                issue -> assertThat(issue.getNativeId()).isEqualTo(openedIssue)));
    }

    @Test
    void shouldAdmitANewSiblingButKeepAStoppedProjectOutWhenAnAdminWidensTheSelection() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspaceId, demoProject)
                .orElseThrow()
                .getId();
        String stoppedPath = group + "/stopped-before-widening";
        long stoppedId = 2_216_050L;
        Workspace holder =
                workspaceRepository.save(WorkspaceTestFixtures.gitLabPatWorkspace(Unique.name("selection-holder"))
                        .build());
        RepositoryToMonitor held = new RepositoryToMonitor();
        held.setNameWithOwner(stoppedPath);
        held.setNativeId(stoppedId);
        held.setWorkspace(holder);
        held = repositoryToMonitorRepository.save(held);
        Repository stopped = foreignRepository(stoppedPath, stoppedId);
        RepositoryToMonitor stopping = new RepositoryToMonitor();
        stopping.setNameWithOwner(stoppedPath);
        stopping.setNativeId(stoppedId);
        stopping.setWorkspace(connected);
        repositoryToMonitorRepository.save(stopping);
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(connected.getWorkspaceSlug(), stoppedPath);

        assertThat(selectProjects(connected, RepositorySelection.SELECTED)).isEqualTo(RepositorySelection.SELECTED);
        assertThat(selectProjects(connected, RepositorySelection.ALL)).isEqualTo(RepositorySelection.ALL);

        long siblingId = 2_216_051L;
        Repository sibling = foreignRepository(group + "/discovered-after-widening", siblingId);
        Repository rediscovered = repositoryRepository
                .findById(stopped.getId())
                .orElseGet(() -> foreignRepository(stoppedPath, stoppedId));
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl)))
                .thenAnswer(invocation ->
                        GitLabSyncResult.completed(List.of(discoveredRepository(), sibling, rediscovered), 1, 0, 0));
        initializationService.initialize(
                workspaceRepository.findById(workspaceId).orElseThrow());

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, siblingId))
                .singleElement()
                .satisfies(monitor ->
                        assertThat(monitor.getNameWithOwner()).isEqualTo(group + "/discovered-after-widening"));
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, stoppedId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(workspaceId, stoppedPath))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, REPOSITORY_NATIVE_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getId()).isEqualTo(kept));
        assertThat(repositoryToMonitorRepository.findById(held.getId())).hasValueSatisfying(monitor -> {
            assertThat(monitor.getNativeId()).isEqualTo(stoppedId);
            assertThat(monitor.getNameWithOwner()).isEqualTo(stoppedPath);
        });
        assertThat(workspaceRepository.findById(holder.getId()).orElseThrow().getRepositorySelection())
                .isEqualTo(holder.getRepositorySelection());
        assertThat(selectionChanges(connected))
                .extracting(ConfigAuditRows.Row::before, ConfigAuditRows.Row::after)
                .containsExactly(
                        tuple("{\"projects\":\"ALL\"}", "{\"projects\":\"SELECTED\"}"),
                        tuple("{\"projects\":\"SELECTED\"}", "{\"projects\":\"ALL\"}"));
    }

    @Test
    void shouldRefuseAnAddThatReadAllProjectsWhenANarrowingCommitsWhileItWaitsForTheLock() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        long kept = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspaceId, demoProject)
                .orElseThrow()
                .getId();
        String target = group + "/added-during-narrowing";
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
                lockedBy.complete(backendPid());
                awaitUninterruptibly(narrow);
                // Joins this transaction, so the narrowing commits only when the lock is released.
                return selectProjects(connected, RepositorySelection.SELECTED);
            }));
            int holderPid = lockedBy.get(20, SECONDS);
            assertThat(holderPid).isPositive();
            Future<?> add = threads.submit(() ->
                    workspaceRepositoryMonitorService.addRepositoryToMonitor(connected.getWorkspaceSlug(), target));
            // The Add has read ALL and waits on the workspace that the holder locked.
            awaitWaiterFor(holderPid);
            assertThat(add.isDone()).isFalse();
            narrow.countDown();

            assertThat(holder.get(20, SECONDS)).isEqualTo(RepositorySelection.SELECTED);
            assertThat(workspaceRepository
                            .findMonitorPolicy(workspaceId)
                            .orElseThrow()
                            .getRepositorySelection())
                    .isEqualTo(RepositorySelection.SELECTED);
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
            assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, mirroredId))
                    .isEmpty();
            assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, REPOSITORY_NATIVE_ID))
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
                WorkspaceContext.fromWorkspace(target, Set.of(), null), selection);
    }

    private List<ConfigAuditRows.Row> selectionChanges(Workspace target) {
        return ConfigAuditRows.of(jdbc, target.getId(), "PROJECT_SELECTION");
    }

    @Test
    void shouldCommitTheSelectionWithTheActiveConnectionBeforeInitializationDiscoversProjects() throws Exception {
        Consumer<HttpHeaders> caller = gitLabCaller(Unique.name("selecting-owner"));
        doReturn(confirmed(
                        new TokenCheck.Repository(NESTED_PROJECT_ID, nestedProject),
                        new TokenCheck.Repository(REPOSITORY_NATIVE_ID, demoProject)))
                .when(tokenCheck)
                .check(any());
        Repository sibling = foreignRepository(group + "/unselected-at-creation", 2_216_006L);
        AtomicReference<@Nullable List<RepositoryToMonitor>> seededAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable RepositorySelection> modeAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable Boolean> activeAtDiscovery = new AtomicReference<>();
        when(groupSync.syncGroupProjects(anyLong(), eq(group), eq(serverUrl))).thenAnswer(invocation -> {
            long scopeId = invocation.getArgument(0);
            seededAtDiscovery.set(repositoryToMonitorRepository.findByWorkspaceId(scopeId));
            modeAtDiscovery.set(workspaceRepository
                    .findMonitorPolicy(scopeId)
                    .map(policy -> policy.getRepositorySelection())
                    .orElse(null));
            activeAtDiscovery.set(connectionRepository
                    .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                            scopeId, IntegrationKind.GITLAB, ConnectionState.ACTIVE)
                    .isPresent());
            return GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0);
        });

        WorkspaceDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri("/workspaces")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        Unique.slug("selected-at-creation"),
                        "Selected at creation",
                        group,
                        null,
                        IntegrationKind.GITLAB,
                        "glpat-test",
                        serverUrl,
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
        assertThat(asked.getValue().serverUrl()).isEqualTo(serverUrl);
        assertThat(asked.getValue().token()).isEqualTo("glpat-test");
        assertThat(asked.getValue().accountName()).isEqualTo(group);
        assertThat(asked.getValue().chosen()).containsExactly(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID);
        // Initialization saw the committed selection, on an active connection, before it discovered anything.
        assertThat(modeAtDiscovery.get()).isEqualTo(RepositorySelection.SELECTED);
        assertThat(activeAtDiscovery.get()).isTrue();
        assertThat(seededAtDiscovery.get())
                .extracting(RepositoryToMonitor::getNativeId, RepositoryToMonitor::getNameWithOwner)
                .containsExactlyInAnyOrder(
                        tuple(NESTED_PROJECT_ID, nestedProject), tuple(REPOSITORY_NATIVE_ID, demoProject));
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(created.id()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrder(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID);
    }

    @Test
    void shouldCreateNothingWhenGitLabDoesNotConfirmASelectedProject() throws Exception {
        Consumer<HttpHeaders> caller = gitLabCaller(Unique.name("refused-owner"));
        long refusedProject = Unique.id();
        for (var refusal : Map.of(
                        HttpStatus.UNPROCESSABLE_CONTENT, new Answer.Refused("Project 2216007 is not in group team."),
                        HttpStatus.BAD_GATEWAY, new Answer.Unanswered("GitLab did not confirm this token"))
                .entrySet()) {
            String slug = Unique.slug("refused-" + refusal.getKey().value());
            doReturn(refusal.getValue()).when(tokenCheck).check(any());

            webTestClient
                    .post()
                    .uri("/workspaces")
                    .headers(caller)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(new CreateWorkspaceRequestDTO(
                            slug,
                            slug,
                            group,
                            null,
                            IntegrationKind.GITLAB,
                            "glpat-test",
                            serverUrl,
                            RepositorySelection.SELECTED,
                            List.of(refusedProject)))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(refusal.getKey().value())
                    .expectBody(Void.class);

            assertThat(workspaceRepository.findByWorkspaceSlug(slug)).isEmpty();
        }
        awaitMonitoringIdle();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM repository_to_monitor WHERE native_id = ?", Long.class, refusedProject))
                .isZero();
        verify(groupSync, never()).syncGroupProjects(anyLong(), anyString(), any());
    }

    @Test
    void shouldAdmitAProjectOnlyForTheTokenAndTheSelectionThatItsReadSaw() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        String createdLater = group + "/created-later";
        GitLabProjectAdmission.ConnectionRead earlierToken = connectionRead(workspaceId);
        assertThat(admission.discover(earlierToken, 2_216_004L, createdLater, serverUrl, () -> "written"))
                .as("a project created after the read, when the workspace follows the whole group")
                .contains("written");

        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRepository, workspaceId, IntegrationKind.GITLAB, "replaced");
        assertThat(admission.discover(earlierToken, 2_216_004L, createdLater, serverUrl, () -> "written"))
                .as("a read that began before the token was replaced")
                .isEmpty();
        assertThat(admission.discover(
                        connectionRead(workspaceId), 2_216_004L, createdLater, serverUrl, () -> "written"))
                .as("a read with the new token")
                .contains("written");

        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        selecting.setRepositorySelection(RepositorySelection.SELECTED);
        workspaceRepository.save(selecting);
        Workspace holder = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(group).withSlug(Unique.slug("shared-source-holder")),
                serverUrl);
        long sharedId = 2_216_005L;
        String sharedPath = group + "/shared-sibling";
        Repository shared = foreignRepository(sharedPath, sharedId);
        RepositoryToMonitor held = WorkspaceTestFixtures.repositoryMonitor(holder, sharedPath, sharedId);
        repositoryToMonitorRepository.save(held);
        assertThat(admission.discover(connectionRead(workspaceId), sharedId, sharedPath, serverUrl, () -> "written"))
                .as("a project outside the selection that another workspace monitors")
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, sharedId))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findById(held.getId())).isPresent();
        assertThat(repositoryRepository.findById(shared.getId()))
                .hasValueSatisfying(
                        repository -> assertThat(repository.getNameWithOwner()).isEqualTo(sharedPath));

        GitLabProjectAdmission.ConnectionRead beforeTheAdd = connectionRead(workspaceId);
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, nestedProject)))
                .when(projectSyncService)
                .fetchProject(workspaceId, nestedProject);
        workspaceRepositoryMonitorService.addRepositoryToMonitor(connected.getWorkspaceSlug(), nestedProject);
        // A selected workspace's Add keeps GitLab's id even with no stop or mirror to look it up.
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNameWithOwner(workspaceId, nestedProject))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(NESTED_PROJECT_ID));
        assertThat(admission.discover(beforeTheAdd, NESTED_PROJECT_ID, nestedProject, serverUrl, () -> "written"))
                .as("a read from before the add")
                .isEmpty();
        assertThat(admission.discover(
                        connectionRead(workspaceId), NESTED_PROJECT_ID, nestedProject, serverUrl, () -> "written"))
                .as("a read from after the add")
                .contains("written");
    }

    private GitLabProjectAdmission.ConnectionRead connectionRead(long workspaceId) {
        return admission.captureConnection(workspaceId, gitLabProviderId()).orElseThrow();
    }

    /** A caller whose one GitLab identity is on the connected instance, as workspace creation requires. */
    private Consumer<HttpHeaders> gitLabCaller(String login) {
        Account account = accountRepository.save(new Account(login));
        IdentityProvider gitlab =
                IdentityProviderFixtures.provider(identityProviderRepository, IdentityProviderType.GITLAB, serverUrl);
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
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        Repository project = discoveredRepository();
        long projectId = project.getNativeId();
        long original = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspaceId, demoProject)
                .orElseThrow()
                .getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        selecting.getReviewSettings().setReviewScopeRepositories(ReviewScopeMode.SELECTED);
        workspaceRepository.save(selecting);
        practiceReviewRepositoryTargetRepository.save(new ReviewScopeRepository(workspaceId, original, List.of()));
        String renamed = group + "/renamed-repository";
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);

        deliverOnRoute(connected, onProject(fixture("gitlab/issue.open.json"), renamed, projectId), "work-at-new-path");
        awaitAcknowledged();

        // Before the rename event: the work event alone must have moved the original monitor and
        // its review target.
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, projectId))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(renamed);
                });
        assertThat(storedIssues(openedIssue)).isPositive();
        Workspace reviewed = workspaceRepository.findById(workspaceId).orElseThrow();
        long repositoryItemId = itemWriter
                .upsert(new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, project.getId(), null, null))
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
        deliverOnRoute(connected, rename, "rename-after-work");
        awaitAcknowledged();

        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, projectId))
                .singleElement()
                .satisfies(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getNameWithOwner()).isEqualTo(renamed);
                });
    }

    @Test
    void shouldWriteNoMonitorForAProjectTheCurrentConnectionDoesNotCover() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        IdentityProvider otherInstance = IdentityProviderFixtures.provider(
                identityProviderRepository, IdentityProviderType.GITLAB, elsewhereUrl);
        Repository samePathElsewhere = foreignRepository(group + "/on-another-instance", 901L);
        samePathElsewhere.setProviderId(Objects.requireNonNull(otherInstance.getId()));
        samePathElsewhere = repositoryRepository.save(samePathElsewhere);
        Repository outsideGroup = foreignRepository(otherGroup + "/outside", 902L);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();

        assertThat(repositoryMonitors.monitorAllowed(loaded, List.of(samePathElsewhere, outsideGroup)))
                .isZero();

        Repository project = foreignRepository(nestedProject, NESTED_PROJECT_ID);
        ExecutorService committer = Executors.newSingleThreadExecutor();
        try {
            Integer created = transactionTemplate.execute(status -> {
                Workspace managed = workspaceRepository.findById(workspaceId).orElseThrow();
                CompletableFuture.runAsync(
                                () -> transactionTemplate.executeWithoutResult(inner -> workspaceRepository
                                        .findById(workspaceId)
                                        .orElseThrow()
                                        .setRepositorySelection(RepositorySelection.SELECTED)),
                                committer)
                        .orTimeout(20, SECONDS)
                        .join();
                return repositoryMonitors.monitorAllowed(managed, List.of(project));
            });
            assertThat(created).isZero();
        } finally {
            committer.shutdownNow();
        }

        // A creator that saw the connection active waits for a disconnect holding the lock, then
        // writes nothing.
        CompletableFuture<Integer> lockedBy = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> disconnect = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                Connection connection =
                        connectionRepository.findById(connectionId).orElseThrow();
                ReflectionTestUtils.setField(connection, "state", ConnectionState.DISCONNECTED);
                connectionRepository.save(connection);
                lockedBy.complete(backendPid());
                awaitUninterruptibly(release);
            }));
            int holderPid = lockedBy.get(20, SECONDS);
            Future<Integer> creator = threads.submit(() -> repositoryMonitors.monitorAll(loaded, List.of(project)));
            awaitWaiterFor(holderPid);
            assertThat(creator.isDone()).isFalse();
            release.countDown();
            disconnect.get(20, SECONDS);

            assertThat(creator.get(20, SECONDS)).isZero();
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThatThrownBy(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        connected.getWorkspaceSlug(), nestedProject))
                .isInstanceOf(RepositoryProviderNotConnectedException.class);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(workspaceId, nestedProject))
                .isFalse();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspaceId))
                .extracting(RepositoryToMonitor::getNativeId)
                .doesNotContain(901L, 902L, NESTED_PROJECT_ID);
    }

    @Test
    void shouldNotAddByHandAProjectTheWorkspaceMonitorsUnderAnotherPath() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Repository project = discoveredRepository();
        String renamed = group + "/renamed-repository";
        project.setNameWithOwner(renamed);
        repositoryRepository.save(project);
        doReturn(Optional.of(reported(project.getNativeId(), renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, nestedProject)))
                .when(projectSyncService)
                .fetchProject(workspaceId, nestedProject);

        assertThatThrownBy(() ->
                        workspaceRepositoryMonitorService.addRepositoryToMonitor(connected.getWorkspaceSlug(), renamed))
                .isInstanceOf(RepositoryAlreadyMonitoredException.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, project.getNativeId()))
                .hasSize(1);

        // Adding by hand waits on the same lifecycle lock as every automatic creator.
        CompletableFuture<Integer> lockedBy = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                lockedBy.complete(backendPid());
                awaitUninterruptibly(release);
            }));
            int holderPid = lockedBy.get(20, SECONDS);
            Future<?> manual = threads.submit(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                    connected.getWorkspaceSlug(), nestedProject));
            awaitWaiterFor(holderPid);
            assertThat(manual.isDone()).isFalse();
            release.countDown();
            holder.get(20, SECONDS);
            manual.get(20, SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(workspaceId, nestedProject))
                .isTrue();
    }

    @Test
    void shouldCreateOneMonitorWhenCreatorsWaitOnTheConnectionLifecycleLock() throws Exception {
        Workspace connected = connectedBefore();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Repository project = foreignRepository(nestedProject, NESTED_PROJECT_ID);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();
        CompletableFuture<Integer> lockedBy = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            Future<?> holder = threads.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                lockedBy.complete(backendPid());
                awaitUninterruptibly(release);
            }));
            int holderPid = lockedBy.get(20, SECONDS);
            Future<Integer> first = threads.submit(() -> repositoryMonitors.monitorAllowed(loaded, List.of(project)));
            Future<Integer> second = threads.submit(() -> repositoryMonitors.monitorAllowed(loaded, List.of(project)));

            // Neither creator may decide while the lifecycle lock is held elsewhere.
            awaitWaiterFor(holderPid);
            assertThat(first.isDone() || second.isDone()).isFalse();
            release.countDown();
            holder.get(20, SECONDS);

            assertThat(first.get(20, SECONDS) + second.get(20, SECONDS)).isEqualTo(1);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNativeId(workspaceId, NESTED_PROJECT_ID))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getNameWithOwner()).isEqualTo(nestedProject));
    }

    @Test
    void shouldNotResumeMonitoringWhenTheMonitorIsRemovedWhileADeliveryIsPrepared() throws Exception {
        Workspace connected = connectedBefore();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isTrue();
        // The project is moved out of the group while GitLab is asked for the users of work on it.
        doAnswer(invocation -> {
                    repositoryToMonitorRepository
                            .findByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject)
                            .ifPresent(repositoryToMonitorRepository::delete);
                    return Map.of();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());

        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "moved-while-prepared");

        awaitAcknowledged();
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isFalse();
        assertThat(storedIssues(openedIssue)).isZero();
    }

    @Test
    void shouldStoreWorkAgainWhenGitLabFailsOrItsTokenIsReplacedWhileItIsRead() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        AtomicLong lookups = new AtomicLong();
        doAnswer(invocation -> {
                    if (lookups.incrementAndGet() == 1) {
                        throw new IllegalStateException("GitLab unavailable");
                    }
                    return Optional.of(reported(NESTED_PROJECT_ID, nestedProject));
                })
                .when(projectSyncService)
                .fetchProject(connected.getId(), nestedProject);
        long nestedIssueId = 2_216_060L;
        JsonNode opened = onProject(fixture("gitlab/issue.open.json"), nestedProject, NESTED_PROJECT_ID);
        ((ObjectNode) opened.get("object_attributes")).put("id", nestedIssueId);
        deliver(connected, opened, "gitlab-failed");
        assertStoredAfterARetry(storedEvent(connected, opened, "gitlab-failed"), nestedIssueId);
        assertThat(lookups.get()).isGreaterThanOrEqualTo(2);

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
        assertStoredAfterARetry(
                storedEvent(connected, fixture("gitlab/issue.open.json"), "token-replaced"), openedIssue);
        assertThat(reads.get()).isGreaterThanOrEqualTo(2);
    }

    private void assertStoredAfterARetry(long event, long issueId) {
        retryAfterItsFirstAttempt(event);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(storedIssues(issueId))
                        .as(() -> "the work of the event "
                                + eventJdbc.queryForMap(
                                        "SELECT state, attempt, failures, error_class FROM provider_event WHERE id = ?",
                                        event))
                        .isPositive());
    }

    @Test
    void shouldNotAdmitTheSameGroupPathOnAnotherInstance() throws Exception {
        Workspace elsewhere = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace(group).withSlug(Unique.slug("same-path-elsewhere")),
                elsewhereUrl);
        workspace = elsewhere;
        inbox.ownWorkspace(elsewhere.getId());
        connectionSettings.update(
                elsewhere.getId(),
                IntegrationKind.GITLAB,
                config -> ((GitLabConfig) config).withGitlabGroupId(groupId));
        discoveredRepository();
        repositoryToMonitorRepository.save(
                WorkspaceTestFixtures.repositoryMonitor(elsewhere, demoProject, REPOSITORY_NATIVE_ID));
        long connectionId = connectionId(elsewhere);
        GitLabWebhookSecretToken.Issued issued = issueForHeldHook(elsewhere, elsewhereUrl);

        assertThat(ingest(
                        connectionId,
                        routeOf(issued),
                        issued.token(),
                        elsewhereUrl,
                        "elsewhere",
                        bytes(fixture("gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedDeliveries(elsewhere, fixture("gitlab/issue.open.json"), "elsewhere"))
                .isEqualTo(1);
        awaitAcknowledged();
        assertThat(storedIssues(openedIssue)).isZero();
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
                .findByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject)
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
                        .findByNameWithOwner(demoProject)
                        .orElseThrow()
                        .setNameWithOwner(otherGroup + "/demo-repository")));

        assertThat(mergeRequest.getMergeable()).isNull();
        assertThat(pullRequestRepository.countClosingIssuesById(mergeRequest.getId()))
                .isZero();
    }

    private PullRequest deliverMergeRequestUpdateWhileGitLabIsRead(Consumer<Workspace> duringRead) throws Exception {
        Workspace connected = connectedBefore();
        deliverOnRoute(connected, fixture("gitlab/issue.open.json"), "closed-issue");
        await().atMost(Duration.ofSeconds(20)).until(() -> storedIssues(openedIssue) > 0);
        when(readinessReader.read(eq(connected.getId()), eq(demoProject), eq(MERGE_REQUEST_IID)))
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
                .thenReturn(List.of(CLOSED_ISSUE_IID));

        deliverOnRoute(connected, fixture("gitlab/merge_request.update.json"), "merge-request-update");

        awaitAcknowledged();
        verify(readinessReader).read(eq(connected.getId()), eq(demoProject), eq(MERGE_REQUEST_IID));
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
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        PullRequest merged = deliverMergeWhileGitLabIsRead(connected, () -> {});

        assertThat(merged.getState()).isEqualTo(Issue.State.MERGED);
        assertThat(Objects.requireNonNull(merged.getMergedBy()).getId()).isEqualTo(userId(MEMBER_USER_ID));
        assertThat(merged.getMergedAt()).isEqualTo(MERGED_AT);
        assertThat(mergesOffered(merged)).isEqualTo(1);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectStopsBeingMonitoredWhileGitLabIsRead()
            throws Exception {
        Workspace connected = connectedBefore();
        PullRequest merged = deliverMergeWhileGitLabIsRead(
                connected,
                () -> repositoryToMonitorRepository
                        .findByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject)
                        .ifPresent(repositoryToMonitorRepository::delete));

        assertKeptOnlyWhatTheHookSaid(merged);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectMovesOutOfTheGroupWhileGitLabIsRead()
            throws Exception {
        // Another workspace's connection records the move; this connection and its monitor are left
        // as they were.
        PullRequest merged = deliverMergeWhileGitLabIsRead(
                connectedBefore(),
                () -> transactionTemplate.executeWithoutResult(status -> repositoryRepository
                        .findByNameWithOwner(demoProject)
                        .orElseThrow()
                        .setNameWithOwner(otherGroup + "/demo-repository")));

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

    private PullRequest deliverMergeWhileGitLabIsRead(Workspace connected, Runnable duringRead) throws Exception {
        deliverOnRoute(connected, fixture("gitlab/merge_request.update.json"), "merge-request-opened");
        awaitAcknowledged();
        when(readinessReader.read(eq(connected.getId()), eq(demoProject), eq(MERGE_REQUEST_IID)))
                .thenAnswer(invocation -> {
                    PullRequest stored = storedMergeRequest();
                    duringRead.run();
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
                                    new GitLabMergeRequestProcessor.SyncUserData(
                                            "gid://gitlab/User/" + MEMBER_USER_ID,
                                            "ab12cde",
                                            "Muster, Max (Erika)",
                                            null,
                                            serverUrl + "/ab12cde",
                                            null,
                                            null),
                                    MERGED_AT,
                                    HOOK_MERGE_COMMIT),
                            null);
                });

        deliverOnRoute(connected, fixture("gitlab/merge_request.merge.json"), "merge-request-merged");

        awaitAcknowledged();
        verify(readinessReader, times(2)).read(eq(connected.getId()), eq(demoProject), eq(MERGE_REQUEST_IID));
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

    private Map<Long, GitLabUserLookup> reportedUsers() {
        return Map.of(
                MEMBER_USER_ID,
                new GitLabUserLookup(
                        "gid://gitlab/User/" + MEMBER_USER_ID,
                        "ab12cde",
                        "Muster, Max (Erika)",
                        null,
                        serverUrl + "/ab12cde",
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
        assertAccepted(connectionId(target), routeOf(hook), hook.token(), deliveryKey, bytes(payload));
    }

    /** Delivers {@code payload} on the webhook that {@code target}'s connection holds now. */
    private void deliverOnRoute(Workspace target, JsonNode payload, String deliveryKey) throws Exception {
        GitLabWebhookSecretToken.Issued issued = issueForHeldHook(target, serverUrl);
        assertAccepted(connectionId(target), routeOf(issued), issued.token(), deliveryKey, bytes(payload));
    }

    /**
     * GitLab sends a delivery again when the server answers 503, which it does when the inbox does not store the
     * delivery within two seconds. The key stays the same, so the delivery is stored once.
     */
    private void assertAccepted(long connectionId, String route, String token, String deliveryKey, byte[] body)
            throws Exception {
        var answer = ingest(connectionId, route, token, serverUrl, deliveryKey, body);
        for (int again = 0; again < 3 && answer == HttpStatus.SERVICE_UNAVAILABLE; again++)
            answer = ingest(connectionId, route, token, serverUrl, deliveryKey, body);
        assertThat(answer).isEqualTo(HttpStatus.ACCEPTED);
    }

    /** The credential of the group webhook that {@code target}'s connection holds. A connection without one gets one. */
    private GitLabWebhookSecretToken.Issued issueForHeldHook(Workspace target, String serverUrl) {
        long connectionId = connectionId(target);
        if (connectionWebhooks.find(target.getId(), connectionId).hooks().isEmpty()) replaceHook(target);
        WebhookSet held = connectionWebhooks.find(target.getId(), connectionId);
        return webhookSecretToken.issue(new GitLabWebhookRoute(
                connectionId,
                target.getId(),
                serverUrl,
                groupId,
                Objects.requireNonNull(held.registration()),
                held.single().orElseThrow().id(),
                null));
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
        claimers = StoredEventHandling.runningClaimers(inbox.consumer(), eventNotifications);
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
                .as("the held event %s", event)
                .containsEntry("state", "DEAD")
                .containsEntry("error_class", UnprovenDeliveryException.class.getName());
        for (String header : PROOF_HEADERS) {
            assertThat(eventJdbc.queryForObject(
                            "SELECT headers ->> ?::text FROM provider_event WHERE id = ?", String.class, header, event))
                    .isNull();
        }
        assertThat(storedIssues(openedIssue)).isZero();
    }

    private void assertEndedUnhandled(long event) {
        assertThat(eventJdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, event))
                .as("the ended event %s", event)
                .isEqualTo("DONE");
        assertThat(storedIssues(openedIssue)).isZero();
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

    /** The database connection of the transaction that this thread runs in. */
    private int backendPid() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    /** Waits until a statement waits for a lock that the database connection {@code holderPid} holds. */
    private void awaitWaiterFor(int holderPid) {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                Long.class,
                                holderPid))
                        > 0);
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
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        target.getId(), IntegrationKind.GITLAB, ConnectionState.ACTIVE)
                .orElseGet(() ->
                        connectionRepository.findByWorkspaceId(target.getId()).getFirst())
                .getId());
    }

    /** The event is due again as soon as its first attempt failed, not only after the wait for the provider. */
    private void retryAfterItsFirstAttempt(long event) {
        await().atMost(Duration.ofSeconds(20)).until(() -> eventJdbc.update("""
                        UPDATE provider_event SET available_at = now()
                        WHERE id = ? AND state = 'QUEUED' AND attempt > 0
                        """, event) == 1);
        inbox.consumer().claimAndHandle();
    }

    private void awaitAcknowledged() {
        await().atMost(Duration.ofSeconds(20)).until(() -> inbox.count("QUEUED", "LEASED") == 0);
    }

    private JsonNode fixture(String name) throws Exception {
        return objectMapper.readTree(new ClassPathResource(name)
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("hephaestustest", group)
                .replace("https://gitlab.lrz.de", serverUrl)
                .replace("422296", openedIssue.toString())
                .replace("4406174", createdNote.toString()));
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

    /** {@code payload} as if it happened in the project at {@code pathWithNamespace}, which has its own label. */
    private JsonNode onProject(JsonNode payload, String pathWithNamespace, long projectId) {
        ObjectNode project = (ObjectNode) payload.get("project");
        project.put("id", projectId);
        project.put("path_with_namespace", pathWithNamespace);
        project.put("web_url", serverUrl + "/" + pathWithNamespace);
        if (payload.get("issue") instanceof ObjectNode issue) {
            ((ObjectNode) payload).put("project_id", projectId);
            ((ObjectNode) payload.get("object_attributes")).put("project_id", projectId);
            issue.put("project_id", projectId);
        }
        for (JsonNode labels : payload.findValues("labels"))
            for (JsonNode label : labels)
                ((ObjectNode) label).put("id", projectId).put("project_id", projectId);
        return payload;
    }

    private @Nullable Long storedOrganizationIdOf(Team team) {
        return jdbc.queryForObject("SELECT organization_id FROM team WHERE id = ?", Long.class, team.getId());
    }

    /** The subgroup the member fixture names, as team sync stores it. */
    private Team subgroupTeam() {
        return team(SUBGROUP_ID, organization(groupId, group), "test-subgroup");
    }

    private Team team(long nativeId, Organization organization, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(organization.getProviderId());
        team.setName(slug);
        team.setSlug(slug);
        team.setHtmlUrl(serverUrl + "/" + organization.getLogin() + "/" + slug);
        team.setOrganization(organization);
        return teamRepository.save(team);
    }

    /** A project as GitLab reports it. */
    private GitLabProjectResponse reported(long nativeId, String fullPath) {
        return new GitLabProjectResponse(
                "gid://gitlab/Project/" + nativeId,
                fullPath,
                fullPath.substring(fullPath.lastIndexOf('/') + 1),
                serverUrl + "/" + fullPath,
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
                new GitLabGroupMemberResponse.GitLabAccessLevel(access, level));
    }

    /** A repository another workspace owns, outside this test's connected group. */
    private Repository foreignRepository(String nameWithOwner, long nativeId) {
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName(nameWithOwner.substring(nameWithOwner.lastIndexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(serverUrl + "/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseThrow()
                .getId()));
        return repositoryRepository.save(repository);
    }

    private long gitLabProviderId() {
        return Objects.requireNonNull(identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseThrow()
                .getId());
    }

    /** Connects a GitLab group the way workspace creation does, which starts its initialization. */
    private Workspace connectGroup() {
        Workspace saved = workspaceRepository.save(
                WorkspaceTestFixtures.gitLabPatWorkspace(group).build());
        workspace = saved;
        inbox.ownWorkspace(saved.getId());
        connect.withToken(
                saved.getId(),
                new GitLabConfig(serverUrl, groupId, null),
                group,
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
                workspaceRepository, connectionRepository, WorkspaceTestFixtures.gitLabPatWorkspace(group), serverUrl);
        workspace = saved;
        inbox.ownWorkspace(saved.getId());
        // Not through a replacement: the server would check the webhook of the new token beside the test.
        transactionTemplate.executeWithoutResult(status -> connectionRepository
                .findById(connectionId(saved))
                .orElseThrow()
                .setCredentials(new BearerToken(tokenOf(saved), null), credentialConverter));
        connectionSettings.update(
                saved.getId(), IntegrationKind.GITLAB, config -> ((GitLabConfig) config).withGitlabGroupId(groupId));
        return saved;
    }

    /**
     * A workspace as the connect of an earlier run left it: its connection holds a webhook, and the product's own
     * initialization linked the group and monitors its one project. For a test of what happens after the connect.
     */
    private Workspace connectedBefore() {
        Workspace connected = persistedWorkspace();
        initializationService.initialize(connected);
        assertThat(repositoryToMonitorRepository.existsByWorkspaceIdAndNameWithOwner(connected.getId(), demoProject))
                .isTrue();
        replaceHook(connected);
        return connected;
    }

    /** The provider row, which the creation of a workspace stores with its owner before the connection starts. */
    private IdentityProvider gitLabProvider() {
        return IdentityProviderFixtures.provider(identityProviderRepository, IdentityProviderType.GITLAB, serverUrl);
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
                    organization.setHtmlUrl(serverUrl + "/" + path);
                    organization.setCreatedAt(Instant.now());
                    organization.setUpdatedAt(Instant.now());
                    organization.setProviderId(providerId);
                    return organizationRepository.save(organization);
                });
    }

    /** The rows GitLab project discovery writes for the group's one project. */
    private Repository discoveredRepository() {
        return repositoryRepository.findByNameWithOwner(demoProject).orElseGet(() -> {
            IdentityProvider provider = gitLabProvider();
            Organization organization = organization(groupId, group);

            Repository repository = new Repository();
            repository.setNativeId(REPOSITORY_NATIVE_ID);
            repository.setName("demo-repository");
            repository.setNameWithOwner(demoProject);
            repository.setHtmlUrl(serverUrl + "/" + demoProject);
            repository.setVisibility(Repository.Visibility.PRIVATE);
            repository.setDefaultBranch("main");
            repository.setCreatedAt(Instant.now());
            repository.setUpdatedAt(Instant.now());
            repository.setPushedAt(Instant.now());
            repository.setOrganization(organization);
            repository.setProviderId(Objects.requireNonNull(provider.getId()));
            return repositoryRepository.save(repository);
        });
    }

    private void holdFullSync() {
        when(issueTypeSync.syncIssueTypesForGroup(anyLong(), anyString())).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return 0;
        });
    }

    /** What an administrator's "Sync now" runs. */
    private SyncJobStatus reconcile(Workspace target) {
        Connection connection = connectionRepository
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        target.getId(), IntegrationKind.GITLAB, ConnectionState.ACTIVE)
                .orElseThrow();
        long connectionId = Objects.requireNonNull(connection.getId());
        syncJobService.run(
                new SyncJobRequest(
                        target.getId(),
                        connectionId,
                        IntegrationKind.GITLAB,
                        SyncJobType.RECONCILIATION,
                        SyncJobTrigger.MANUAL,
                        null),
                handle -> scopeSyncWithoutRepositoryServices()
                        .syncWorkspaceNow(target.getId(), handle, SyncJobType.RECONCILIATION));
        return syncJobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        target.getId(), connectionId, SyncJobStatus.TERMINAL)
                .orElseThrow()
                .getStatus();
    }

    /** The scope sync with discovery and issue types, and no other GitLab sync service. */
    private GitLabScopeSync scopeSyncWithoutRepositoryServices() {
        SyncTargetProvider syncTargets = beans.getBean(SyncTargetProvider.class);
        WorkspaceActorSelector actorSelector = beans.getBean(WorkspaceActorSelector.class);
        GitLabRepositorySync repositorySync = new GitLabRepositorySync(
                syncTargets,
                repositoryRepository,
                beans.getBean(GitLabGraphQlClientProvider.class),
                actorSelector,
                projectSyncService,
                beans.getBean(ActivityLedgerRepair.class),
                admission,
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
                null,
                issueTypeSync,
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
        await().atMost(Duration.ofSeconds(30))
                .until(() -> monitoring.getActiveCount() == 0 && monitoring.getQueueSize() == 0);
    }

    private void assertIssueAndNotePersistedOnce() throws Exception {
        await().atMost(Duration.ofSeconds(20)).until(() -> commentsWithNativeId() == 1);
        assertThat(jdbc.queryForList("SELECT number FROM issue WHERE native_id = ?", Integer.class, openedIssue))
                .containsExactly(5);
        assertThat(jdbc.queryForList("""
                        SELECT issue.native_id FROM issue_comment comment
                        JOIN issue ON issue.id = comment.issue_id
                        WHERE comment.native_id = ?
                        """, Long.class, createdNote)).containsExactly(openedIssue);
        // The handler commits before its event ends, so the event's end can trail the rows.
        awaitAcknowledged();
        assertThat(eventJdbc.queryForList(
                        "SELECT attempt FROM provider_event WHERE provider = 'gitlab' AND workspace_id = ?",
                        Integer.class,
                        Objects.requireNonNull(workspace).getId()))
                .isNotEmpty()
                .allMatch(attempt -> attempt <= 1);
    }

    private long commentsWithNativeId() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM issue_comment WHERE native_id = ?", Long.class, createdNote));
    }

    /** The stored issues with this native id, on any GitLab server. */
    private long storedIssues(long nativeId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM issue WHERE native_id = ?", Long.class, nativeId));
    }
}
