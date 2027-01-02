package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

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

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.audit.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebClients;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupMember;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupMemberRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.api.ConnectionHealth;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncJobDTO;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncJobProgressDTO;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventClaimers;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventNotifications;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.context.sync.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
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
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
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
    private static final long TOKEN_ACCOUNT_ID = 41L;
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

    /**
     * GitLab answers each request that no test stubs, so none leaves for the network and repeats there. It says whose
     * token it got. It shows no discussion, and the merge request takes no comment, because these tests are about what
     * an event stores.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class GitLabAnswers {
        @Bean
        static BeanPostProcessor answeredByTheTest() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof GitLabWebClients)) return bean;
                    return (GitLabWebClients) () -> WebClient.builder().exchangeFunction(GitLabAnswers::answer);
                }
            };
        }

        private static Mono<ClientResponse> answer(ClientRequest request) {
            String path = request.url().getPath();
            if (path.endsWith("/user")) return json(HttpStatus.OK, "{\"id\":" + TOKEN_ACCOUNT_ID + "}");
            if (path.endsWith("/discussions")) return json(HttpStatus.OK, "[]");
            if (path.endsWith("/merge_requests/" + MERGE_REQUEST_IID))
                return json(HttpStatus.OK, """
                        {"id":334047,"project_id":%d,"iid":%d,"state":"opened","discussion_locked":true}
                        """.formatted(REPOSITORY_NATIVE_ID, MERGE_REQUEST_IID));
            return json(HttpStatus.BAD_REQUEST, "{\"message\":\"The test has no answer\"}");
        }

        private static Mono<ClientResponse> json(HttpStatus status, String body) {
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        }
    }

    /** The test profile's executor drops connect-time initialization; these tests run it. */
    @TestBean(name = "monitoringExecutor")
    private @Nullable ThreadPoolTaskExecutor monitoringExecutor;

    static ThreadPoolTaskExecutor monitoringExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("test-monitoring-");
        executor.setTaskDecorator(OrganizationJobs.taskDecorator());
        executor.initialize();
        return executor;
    }

    // Discovery and group members are the only GitLab sync services that the scope sync uses here.
    @MockitoBean
    private GitLabGroupSyncService groupSync;

    // A plain mock: every other bean keeps the real service.
    private final GroupSync memberSync = mock(GroupSync.class);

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
    private GroupReads groupReads;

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
    @FixtureSql.Rows
    private JdbcTemplate eventJdbc;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private ConnectionProblemRecorder connectionProblems;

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
    private ConnectedProjectRepository connectedProjects;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private GroupRepository groups;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private GitLabIssueRepository issueRepository;

    @Autowired
    private NoteRepository noteRepository;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private SharedEventRecorder scmEvents;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private GitLabRepositoryMonitors repositoryMonitors;

    @Autowired
    private SyncTargetProvider syncTargetProvider;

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

    private ReviewScopeRepositoryRepository practiceReviewRepositoryTargetRepository;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void reviewScopes(FixtureSql fixtures, ReviewScopeRepositoryRepository repositories) {
        practiceReviewRepositoryTargetRepository = fixtures.asWorkspaceCaller(repositories);
    }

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
    private GroupMemberRepository groupMembers;

    @Autowired
    private ProviderUserRepository userRepository;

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
        workspaceRepositoryMonitorService = fixtureSql.asWorkspaceCaller(workspaceRepositoryMonitorService);
        connectedProjects = fixtureSql.asWorkspaceCaller(connectedProjects);
        connectionWebhooks = fixtureSql.asWorkspaceCaller(connectionWebhooks);
        connectionLifecycle = fixtureSql.asWorkspaceCaller(connectionLifecycle);
        connectionSettings = fixtureSql.asWorkspaceCaller(connectionSettings);
        tokenReplacement = fixtureSql.asWorkspaceCaller(tokenReplacement);
        syncJobRepository = fixtureSql.asWorkspaceCaller(syncJobRepository);
        syncStatusService = fixtureSql.asWorkspaceCaller(syncStatusService);
        eventStore = fixtureSql.asWorkspaceCaller(eventStore);
        doReturn(confirmed()).when(tokenCheck).check(any());
        when(memberSync.sync(anyLong())).thenReturn(new GroupSync.Result(0, true, null, true));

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
        doAnswer(invocation -> projects.findByServerIdAndNativeId(gitLabServerId(), REPOSITORY_NATIVE_ID)
                        .map(repository -> reported(REPOSITORY_NATIVE_ID, repository.getPathWithNamespace())))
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
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldStoreNothingFromAHookThatTheConnectionHasNotRecordedYet() throws Exception {
        when(gitLabWebhookClient.registerGroupWebhook(anyLong(), anyLong(), eq(GROUP_ID), any()))
                .thenAnswer(invocation -> {
                    GitLabWebhookClient.WebhookInfo hook = registerHook(invocation.getArgument(3));
                    deliver(Objects.requireNonNull(workspace), fixture("integrations/gitlab/issue.open.json"), "early");
                    return hook;
                });

        Workspace connected = connectGroup();
        awaitMonitoringIdle();

        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "early"))
                .isZero();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "recorded");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "recorded"))
                .isEqualTo(1);
    }

    @Test
    void shouldHandleAnEventOnceWhenItsHookIsReplacedWhileItWaits() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        // GitLab retries a delivery with the same idempotency key.
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/note.issue.create.json"), "note"))
                .isEqualTo(1);

        replaceHook(connected);
        // The new webhook sends the same event under the same event id.
        deliverOnRoute(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/note.issue.create.json"), "note"))
                .isEqualTo(1);
        startClaimers();

        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldStoreNothingFromAReplacedHook() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "before");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "before"))
                .isEqualTo(1);

        replaceHook(connected);
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "after");

        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "after"))
                .isZero();
        deliverOnRoute(connected, fixture("integrations/gitlab/issue.open.json"), "current");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "current"))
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
                        bytes(fixture("integrations/gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "earlier"))
                .isZero();
        deliverOnRoute(connected, fixture("integrations/gitlab/issue.open.json"), "current");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "current"))
                .isEqualTo(1);
    }

    @Test
    void shouldNotHandleAnEventThatWaitedWhileTheSameGroupWasReconnected() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "earlier");
        assertThat(storedDeliveries(connected, fixture("integrations/gitlab/issue.open.json"), "earlier"))
                .isEqualTo(1);

        reconnect(connected);
        awaitMonitoringIdle();
        startClaimers();

        awaitAcknowledged();
        assertEndedUnhandled(storedEvent(connected, fixture("integrations/gitlab/issue.open.json"), "earlier"));
        deliverOnRoute(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliverOnRoute(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  \n", "[]", "null", "42"})
    void shouldHoldUnreadableGitLabContentOnReceiptAndReplay(String content) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        stopClaimers();
        var issue = fixture("integrations/gitlab/issue.open.json");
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
        assertThat(AcrossWorkspaces.all(issueRepository)).noneMatch(row -> NATIVE_ISSUE_ID.equals(row.getNativeId()));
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
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "legacy");
        long event = storedEvent(connected, fixture("integrations/gitlab/issue.open.json"), "legacy");
        eventJdbc.update("UPDATE provider_event SET sender = NULL WHERE id = ?", event);

        startClaimers();
        awaitAcknowledged();
        assertHeldWithoutProof(event);

        assertThat(eventStore.replay(connected.getId(), event, 1L)).isPresent();
        awaitAcknowledged();
        assertHeldWithoutProof(event);

        // The held event does not stop the events after it.
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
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

        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "earlier");

        awaitAcknowledged();
        assertThat(reconnected).isTrue();
        awaitMonitoringIdle();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        deliverOnRoute(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliverOnRoute(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldPersistQueuedEventsWhileAStoredJobReadsTheGroup() throws Exception {
        Workspace restarted = persistedWorkspace();
        connectProject(restarted, REPOSITORY, REPOSITORY_NATIVE_ID);
        discoveredRepository();
        deliverOnRoute(restarted, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliverOnRoute(restarted, fixture("integrations/gitlab/note.issue.create.json"), "note");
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
        assertThat(projects.findByServerIdAndPathWithNamespace(gitLabServerId(), REPOSITORY))
                .isEmpty();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isPresent();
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
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "issue");
        deliver(connected, fixture("integrations/gitlab/note.issue.create.json"), "note");
        assertIssueAndNotePersistedOnce();
    }

    @Test
    void shouldLinkTheGroupOnTheNextSyncWhenTheFirstDiscoveryFailed() throws Exception {
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenReturn(GitLabSyncResult.withErrors(List.of(), 1, 1, 0, 0));
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        assertThat(webhookId(connected)).isEqualTo(WEBHOOK_ID);
        assertThat(WorkspaceTestFixtures.groupOf(
                        workspaceRepository.findById(connected.getId()).orElseThrow()))
                .isNull();

        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(invocation -> GitLabSyncResult.completed(List.of(discoveredRepository()), 1, 0, 0));
        reconcile(connected);

        assertThat(WorkspaceTestFixtures.groupOf(
                        workspaceRepository.findById(connected.getId()).orElseThrow()))
                .isEqualTo(inWorkspace(() -> groups.findByConnectionIdAndServerIdAndNativeId(
                                WorkspaceTestFixtures.sourceId(
                                        Objects.requireNonNull(workspace).getId()),
                                gitLabServerId(),
                                GROUP_ID))
                        .orElseThrow()
                        .getId());
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isPresent();
    }

    @Test
    void shouldHandleANestedProjectAndItsFirstWorkWhenTheyArriveThroughTheConnectionRoute() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Group subgroup = subgroup();
        String subgroupPath = GROUP + "/test-subgroup";
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), NESTED_PROJECT_ID);
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID, subgroupPath, "test-subgroup", null, null, null, null)))
                .when(groupReads)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        doReturn(Optional.of(List.of(new GroupReads.ReportedGrant(MemberOrigin.DIRECT, "MAINTAINER", null, null))))
                .when(groupReads)
                .fetchMembership(connected.getId(), subgroupPath, SUBGROUP_ID, MEMBER_USER_ID);

        deliver(connected, projectCreate(NESTED_PROJECT, NESTED_PROJECT_ID), "project");
        deliver(
                connected,
                onProject(fixture("integrations/gitlab/issue.open.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "issue");
        deliver(
                connected,
                onProject(fixture("integrations/gitlab/note.issue.create.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "note");
        // GitLab retries a delivery with the same idempotency key; it is published once.
        deliver(
                connected,
                onProject(fixture("integrations/gitlab/note.issue.create.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "note");
        deliver(connected, fixture("integrations/gitlab/member.add.json"), "member");

        assertIssueAndNotePersistedOnce();
        Project nested = projects.findByServerIdAndPathWithNamespace(gitLabServerId(), NESTED_PROJECT)
                .orElseThrow();
        assertThat(nested.getNativeId()).isEqualTo(NESTED_PROJECT_ID);
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), NESTED_PROJECT))
                .isPresent();
        await().pollInSameThread().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            Long userId = userRepository
                    .findByNativeIdAndServerId(MEMBER_USER_ID, gitLabServerId())
                    .orElseThrow()
                    .getId();
            assertThat(inWorkspace(() ->
                            groupMembers.findById(new GroupMember.Id(subgroup.getId(), userId, MemberOrigin.DIRECT))))
                    .hasValueSatisfying(membership ->
                            assertThat(membership.getAccessLevel()).isEqualTo("MAINTAINER"));
        });
        Long userId = userRepository
                .findByNativeIdAndServerId(MEMBER_USER_ID, gitLabServerId())
                .orElseThrow()
                .getId();
        GroupMember.Id membershipId = new GroupMember.Id(subgroup.getId(), userId, MemberOrigin.DIRECT);
        assertThat(userRepository.findById(userId).orElseThrow().getName()).isEqualTo("Muster, Max (Erika)");

        // A removal GitLab contradicts keeps the access GitLab reports.
        ObjectNode removal = (ObjectNode) fixture("integrations/gitlab/member.add.json");
        removal.put("event_name", "user_remove_from_group");
        deliver(connected, removal, "member-removal");
        awaitAcknowledged();
        assertThat(inWorkspace(() -> groupMembers.findById(membershipId))).isPresent();

        // Once GitLab reports no membership, even an addition claiming access removes it.
        doReturn(Optional.of(List.of()))
                .when(groupReads)
                .fetchMembership(connected.getId(), subgroupPath, SUBGROUP_ID, MEMBER_USER_ID);
        ObjectNode addition = (ObjectNode) fixture("integrations/gitlab/member.add.json");
        addition.put("group_access", "Maintainer");
        deliver(connected, addition, "member-addition");
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(inWorkspace(() -> groupMembers.findById(membershipId)))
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
        Project otherRepository = foreignRepository("othergroup/secret-project", 555L);
        connectProject(other, otherRepository.getPathWithNamespace(), otherRepository.getNativeId());
        GitLabWebhookClient.WebhookConfig hook = registeredHooks.getLast();
        byte[] outside =
                bytes(onProject(fixture("integrations/gitlab/issue.open.json"), "othergroup/secret-project", 555L));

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
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(),
                        WorkspaceTestFixtures.sourceId(connected.getId()),
                        otherRepository.getPathWithNamespace()))
                .isEmpty();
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
                .when(groupReads)
                .fetchGroup(connected.getId(), GROUP_ID);

        deliver(
                connected,
                onProject(fixture("integrations/gitlab/issue.open.json"), "othergroup/project", 555L),
                "outside");

        // The event waits for a token that GitLab accepts.
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
                .until(() -> Objects.equals(
                        eventJdbc.queryForObject(
                                "SELECT count(*) FROM provider_event WHERE credential_wait_started_at IS NOT NULL",
                                Long.class),
                        1L));
        verify(groupReads, times(1)).fetchGroup(connected.getId(), GROUP_ID);
        assertThat(eventJdbc.queryForObject("SELECT count(*) FROM provider_event WHERE state = 'DEAD'", Long.class))
                .isZero();
        // It waits for longer than this test, and tearDown() waits until no event is open.
        eventJdbc.update("DELETE FROM provider_event WHERE credential_wait_started_at IS NOT NULL");
    }

    @Test
    void shouldStoreTheSubgroupReportedOnTheAdmittedConnection() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        String path = GROUP + "/confirmed";
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + SUBGROUP_ID,
                        path,
                        "Confirmed",
                        null,
                        SERVER_URL + "/" + path,
                        "private",
                        null)))
                .when(groupReads)
                .fetchGroup(connected.getId(), SUBGROUP_ID);
        deliver(connected, fixture("integrations/gitlab/subgroup.create.json"), "subgroup-created");
        awaitAcknowledged();

        Group stored = inWorkspace(() -> groups.findByConnectionIdAndServerIdAndNativeId(
                        WorkspaceTestFixtures.sourceId(
                                Objects.requireNonNull(workspace).getId()),
                        gitLabServerId(),
                        SUBGROUP_ID))
                .orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(stored.getFullPath()).isEqualTo(path);
    }

    /** GitLab leaves the parent out when the connection cannot see it, which does not make the subgroup a top level. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreTheReportedParentOfASubgroupAndKeepTheStoredOneWhenNoneIsReported(boolean reported)
            throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Group root = group(GROUP_ID, GROUP);
        Group former = group(888L, GROUP + "/former-parent");
        Group subgroup = subgroup();
        subgroup.setParentGroup(former);
        inWorkspace(() -> groups.save(subgroup));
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
                .when(groupReads)
                .fetchGroup(connected.getId(), SUBGROUP_ID);

        deliver(connected, fixture("integrations/gitlab/subgroup.create.json"), "subgroup-parent");
        awaitAcknowledged();

        Group stored = inWorkspace(() -> groups.findById(subgroup.getId())).orElseThrow();
        assertThat(stored.getName()).isEqualTo("Confirmed");
        assertThat(Objects.requireNonNull(stored.getParentGroup()).getId())
                .isEqualTo(reported ? root.getId() : former.getId());
    }

    @Test
    void shouldNotLetAConnectedPathCarryAnotherWorkspacesProjectId() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Project victim = foreignRepository("othergroup/secret-project", 555L);
        String forgedPath = GROUP + "/renamed-secret";
        doReturn(Optional.of(reported(555L, victim.getPathWithNamespace())))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), 555L);
        doReturn(Optional.of(reported(discoveredRepository().getNativeId(), REPOSITORY)))
                .when(projectSyncService)
                .fetchProject(connected.getId(), REPOSITORY);
        Group foreignGroup = group(888L, "othergroup/team");
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/888", "othergroup/team", "team", null, null, null, null)))
                .when(groupReads)
                .fetchGroup(connected.getId(), 888L);

        ObjectNode rename = (ObjectNode) projectCreate(forgedPath, 555L);
        rename.put("event_name", "project_rename");
        rename.put("old_path_with_namespace", victim.getPathWithNamespace());
        deliver(connected, rename, "forged-rename");
        ObjectNode transfer = rename.deepCopy();
        transfer.put("event_name", "project_transfer");
        deliver(connected, transfer, "forged-transfer");
        deliver(connected, onProject(fixture("integrations/gitlab/issue.open.json"), REPOSITORY, 555L), "forged-issue");
        ObjectNode subgroup = JsonNodeFactory.instance.objectNode();
        subgroup.put("event_name", "subgroup_create");
        subgroup.put("group_id", 888L);
        subgroup.put("full_path", GROUP + "/forged");
        subgroup.put("name", "forged");
        deliver(connected, subgroup, "forged-subgroup");

        awaitAcknowledged();
        assertThat(inWorkspace(() -> groups.findById(foreignGroup.getId()))
                        .orElseThrow()
                        .getFullPath())
                .isEqualTo("othergroup/team");
        Project unchanged = projects.findById(victim.getId()).orElseThrow();
        assertThat(unchanged.getPathWithNamespace()).isEqualTo("othergroup/secret-project");
        assertThat(unchanged.getNativeId()).isEqualTo(555L);
        assertThat(projects.findByServerIdAndPathWithNamespace(gitLabServerId(), forgedPath))
                .isEmpty();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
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
        Project project = discoveredRepository();
        String moved = "othergroup/demo-repository";
        doReturn(Optional.of(reported(project.getNativeId(), moved)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), project.getNativeId());
        ObjectNode transfer = (ObjectNode) projectCreate(moved, project.getNativeId());
        transfer.put("event_name", "project_transfer");

        groupIsNowAt(connected, GROUP);
        deliver(connected, transfer, "moved-out-of-the-last-workspace");

        awaitAcknowledged();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), project.getNativeId()))
                .isEmpty();
        assertThat(projects.findById(project.getId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved", "deleted", "deleted without the public check", "stopped and deleted"})
    void shouldRemoveTheWorkOfAProjectThatIsGoneWithTheWordsItRetained(String gone) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Project project = discoveredRepository();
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
        assertThat(projects.findById(project.getId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved", "deleted"})
    void shouldKeepTheWorkThatAnotherConnectionAndAnotherWorkspaceHaveOfAProjectThatIsGone(String gone)
            throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Project project = discoveredRepository();
        long projectId = project.getNativeId();
        long item = issueWithWords(connected, projectId);
        long issue = StoredWorkFixtures.mirrorId(eventJdbc, connected.getId(), item);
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
        assertThat(imported(connected, peer, project, issue)).isEqualTo(item);
        long otherItem = imported(elsewhere, WorkspaceTestFixtures.sourceId(elsewhere.getId()), project, issue);
        addWords(elsewhere, otherItem);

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
        assertThat(eventJdbc.queryForList(
                        "SELECT connection_id FROM item_connection WHERE item_id=?", Long.class, item))
                .as("only the other connection still reads the issue")
                .containsExactly(peer);
        assertThat(retained(item)).as("words that the other connection reads").isOne();
        assertThat(retained(otherItem)).as("words of the other workspace").isOne();
        assertThat(projects.findById(project.getId())).isPresent();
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
        deliver(connected, onProject(fixture("integrations/gitlab/issue.open.json"), REPOSITORY, projectId), "work");
        awaitAcknowledged();
        long issue = AcrossWorkspaces.all(issueRepository).stream()
                .filter(stored -> NATIVE_ISSUE_ID.equals(stored.getNativeId()))
                .findFirst()
                .orElseThrow()
                .getId();
        long item = Objects.requireNonNull(eventJdbc.queryForObject(
                "SELECT i.id FROM item i JOIN gitlab.issue w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.workspace_id=? AND w.id=? AND i.kind='gitlab.work_item'",
                Long.class,
                connected.getId(),
                issue));
        addWords(connected, item);
        return item;
    }

    /** The same issue as another connection imported it. */
    private long imported(Workspace target, long connection, Project project, long issue) {
        connectProject(target, connection, project.getPathWithNamespace(), project.getNativeId());
        long root = StoredWorkFixtures.selectPlace(target.getId(), connection, project.getId())
                .itemId();
        return StoredWorkFixtures.selectWork(target.getId(), connection, root, issue)
                .itemId();
    }

    private void addWords(Workspace target, long item) {
        eventJdbc.update("""
                INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,item_version,evidence)
                VALUES(gen_random_uuid(),?,?,'opened',now(),'WEBHOOK','v1','{"body":"The words"}'::jsonb)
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
        Project project = discoveredRepository();
        String renamed = "renamed-group/demo-repository";
        Group subgroup = subgroup();
        Group before = group(GROUP_ID + 1, "renamed-group");
        Group subgroupBefore = group(SUBGROUP_ID + 1, "renamed-group/test-subgroup");
        subgroupBefore.setParentGroup(before);
        inWorkspace(() -> groups.save(subgroupBefore));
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
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), project.getNativeId()))
                .isPresent();
        assertThat(projects.findById(project.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo(renamed);
        Group root = inWorkspace(() -> groups.findByConnectionIdAndServerIdAndNativeId(
                        WorkspaceTestFixtures.sourceId(
                                Objects.requireNonNull(workspace).getId()),
                        gitLabServerId(),
                        GROUP_ID))
                .orElseThrow();
        assertThat(root.getFullPath()).isEqualTo("renamed-group");
        assertThat(parentIdOf(subgroup)).isEqualTo(root.getId());
        // The group that had the path before keeps its subgroup.
        assertThat(parentIdOf(subgroupBefore)).isEqualTo(before.getId());

        // The hook from before the new path still delivers.
        deliver(
                connected,
                onProject(fixture("integrations/gitlab/issue.open.json"), renamed, project.getNativeId()),
                "work");

        awaitAcknowledged();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    private void groupIsNowAt(Workspace connected, String path) {
        doReturn(Optional.of(new GitLabDescendantGroupResponse(
                        "gid://gitlab/Group/" + GROUP_ID, path, path, null, null, null, null)))
                .when(groupReads)
                .fetchGroup(connected.getId(), GROUP_ID);
    }

    private void assertMoveOutStopsOnlyThisWorkspacesMonitor(boolean destinationFirst) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Project project = discoveredRepository();
        long projectId = project.getNativeId();
        String moved = "othergroup/demo-repository";
        Workspace destination = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.gitLabPatWorkspace("othergroup"),
                SERVER_URL);
        connectProject(destination, moved, projectId);
        ConnectedProject own = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .orElseThrow();
        assertThat(own.getNativeId()).isEqualTo(projectId);
        if (destinationFirst) {
            project.setPathWithNamespace(moved);
            OrganizationJobs.workspace(destination.getId()).run(() -> projects.save(project));
        }
        doReturn(Optional.of(reported(projectId, moved)))
                .when(projectSyncService)
                .fetchProjectById(connected.getId(), projectId);
        ObjectNode transfer = (ObjectNode) projectCreate(moved, projectId);
        transfer.put("event_name", "project_transfer");

        groupIsNowAt(connected, GROUP);
        deliver(connected, transfer, "moved-out");

        awaitAcknowledged();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), projectId))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        destination.getId(), WorkspaceTestFixtures.sourceId(destination.getId()), moved))
                .isPresent();
        assertThat(projects.findById(project.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo(destinationFirst ? moved : REPOSITORY);
    }

    @Test
    void shouldFollowARenameAnotherWorkspaceRecordedFirstWithASelectedMonitor() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        Project project = discoveredRepository();
        long projectId = project.getNativeId();
        String renamed = GROUP + "/renamed-repository";
        project.setPathWithNamespace(renamed);
        projects.save(project);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);
        ObjectNode rename = (ObjectNode) projectCreate(renamed, projectId);
        rename.put("event_name", "project_rename");

        deliver(connected, rename, "renamed-elsewhere-first");

        awaitAcknowledged();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .hasValueSatisfying(
                        monitor -> assertThat(monitor.getPathWithNamespace()).isEqualTo(renamed));
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY))
                .isEmpty();
        assertThat(projects.findById(project.getId()).orElseThrow().getPathWithNamespace())
                .isEqualTo(renamed);
    }

    @Test
    void shouldNotMonitorAnUnselectedSiblingWhenASelectedWorkspaceIsInitialized() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long selected = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        Workspace selecting = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.selectRepositories(selecting, RepositorySelection.SELECTED);
        long siblingId = 2_216_001L;
        Project sibling = foreignRepository(GROUP + "/unselected-sibling", siblingId);
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(
                        invocation -> GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0));

        OrganizationJobs.workspace(workspaceId)
                .run(() -> initializationService.initialize(WorkspaceContext.fromWorkspace(
                        workspaceRepository.findById(workspaceId).orElseThrow(), Set.of(), null)));

        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .hasValueSatisfying(monitor -> assertThat(monitor.getId()).isEqualTo(selected));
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
        JsonNode excludedIssue = onProject(fixture("integrations/gitlab/issue.open.json"), unselected, unselectedId);
        ((ObjectNode) excludedIssue.get("object_attributes")).put("id", excludedIssueId);
        deliver(connected, excludedIssue, "unselected-issue");
        awaitAcknowledged();

        assertThat(projects.findByServerIdAndNativeId(gitLabServerId(), unselectedId))
                .isEmpty();
        assertThat(projects.findByServerIdAndPathWithNamespace(gitLabServerId(), unselected))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), unselectedId))
                .isEmpty();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> Objects.equals(excludedIssueId, issue.getNativeId()));

        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "selected-issue");
        long selectedRepositoryId = discoveredRepository().getId();
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(
                                issueRepository.findByProject_IdAndIidAndDeletedAtIsNull(selectedRepositoryId, 5))
                        .hasValueSatisfying(
                                issue -> assertThat(issue.getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
    }

    @Test
    void shouldStoreNothingFromANewProjectAfterAnAdminNarrowsTheWorkspaceToItsMonitoredProjects() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long kept = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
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
        JsonNode createdIssue = onProject(fixture("integrations/gitlab/issue.open.json"), created, createdId);
        ((ObjectNode) createdIssue.get("object_attributes")).put("id", createdIssueId);
        deliver(connected, createdIssue, "issue-after-narrowing");
        awaitAcknowledged();
        long siblingId = 2_216_042L;
        Project sibling = foreignRepository(GROUP + "/discovered-after-narrowing", siblingId);
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(
                        invocation -> GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0));
        OrganizationJobs.workspace(workspaceId)
                .run(() -> initializationService.initialize(WorkspaceContext.fromWorkspace(
                        workspaceRepository.findById(workspaceId).orElseThrow(), Set.of(), null)));

        assertThat(projects.findByServerIdAndNativeId(gitLabServerId(), createdId))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), createdId))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .isEmpty();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> Objects.equals(createdIssueId, issue.getNativeId()));
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .hasValueSatisfying(monitor -> assertThat(monitor.getId()).isEqualTo(kept));

        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "kept-issue-after-narrowing");
        long keptRepositoryId = discoveredRepository().getId();
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
                .untilAsserted(
                        () -> assertThat(issueRepository.findByProject_IdAndIidAndDeletedAtIsNull(keptRepositoryId, 5))
                                .hasValueSatisfying(
                                        issue -> assertThat(issue.getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
    }

    @Test
    void shouldAdmitANewSiblingButKeepAStoppedProjectOutWhenAnAdminWidensTheSelection() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long kept = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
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
        ConnectedProject held = connectProject(holder, stoppedPath, stoppedId);
        Project stopped = foreignRepository(stoppedPath, stoppedId);
        connectProject(connected, stoppedPath, stoppedId);
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                connected.getWorkspaceSlug(), connectionId(connected), stoppedPath);

        assertThat(selectProjects(connected, RepositorySelection.SELECTED)).isEqualTo(RepositorySelection.SELECTED);
        assertThat(selectProjects(connected, RepositorySelection.ALL)).isEqualTo(RepositorySelection.ALL);

        long siblingId = 2_216_051L;
        Project sibling = foreignRepository(GROUP + "/discovered-after-widening", siblingId);
        Project rediscovered =
                projects.findById(stopped.getId()).orElseGet(() -> foreignRepository(stoppedPath, stoppedId));
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL)))
                .thenAnswer(invocation ->
                        GitLabSyncResult.completed(List.of(discoveredRepository(), sibling, rediscovered), 1, 0, 0));
        OrganizationJobs.workspace(workspaceId)
                .run(() -> initializationService.initialize(WorkspaceContext.fromWorkspace(
                        workspaceRepository.findById(workspaceId).orElseThrow(), Set.of(), null)));

        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), siblingId))
                .hasValueSatisfying(monitor ->
                        assertThat(monitor.getPathWithNamespace()).isEqualTo(GROUP + "/discovered-after-widening"));
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), stoppedId))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), stoppedPath))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                .hasValueSatisfying(monitor -> assertThat(monitor.getId()).isEqualTo(kept));
        assertThat(connectedProjects.findById(held.getId())).hasValueSatisfying(monitor -> {
            assertThat(monitor.getNativeId()).isEqualTo(stoppedId);
            assertThat(monitor.getPathWithNamespace()).isEqualTo(stoppedPath);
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
        long kept = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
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
            var holder = threads.submit(OrganizationJobs.captureCall(() -> fixtureSql
                    .transactionsOf(workspaceId)
                    .execute(status -> {
                        // The workspace first, as the Add and the narrowing do; the other order deadlocks.
                        assertThat(workspaceRepository.findByIdForUpdate(workspaceId))
                                .isPresent();
                        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                        lockedBy.complete(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        awaitUninterruptibly(narrow);
                        // Joins this transaction, so the narrowing commits only when the lock is released.
                        return selectProjects(connected, RepositorySelection.SELECTED);
                    })));
            int holderPid = lockedBy.get(20, SECONDS);
            assertThat(holderPid).isPositive();
            Future<?> add = threads.submit(OrganizationJobs.capture(() -> addByHand(connected, target)));
            // The Add has read ALL and waits on the workspace that the holder locked.
            await().pollInSameThread()
                    .atMost(Duration.ofSeconds(20))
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
            List<ConnectedProject> addedAtTarget = connectedProjects.findAllByWorkspaceId(workspaceId).stream()
                    .filter(monitor -> monitor.getPathWithNamespace().equals(target))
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
            assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                            workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), mirroredId))
                    .isEmpty();
            assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                            workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY_NATIVE_ID))
                    .hasValueSatisfying(monitor -> assertThat(monitor.getId()).isEqualTo(kept));
        } finally {
            lockedBy.complete(-1);
            narrow.countDown();
            threads.shutdownNow();
        }
        awaitMonitoringIdle();
    }

    /** Changes the selection as the workspace admin's PATCH does. */
    private RepositorySelection selectProjects(Workspace target, RepositorySelection selection) {
        return OrganizationJobs.workspace(target.getId())
                .call(() -> gitLabRepositorySelectionService.updateGitLabRepositorySelection(
                        WorkspaceContext.fromWorkspace(target, Set.of(), null), connectionId(target), selection));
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
        Project sibling = foreignRepository(GROUP + "/unselected-at-creation", 2_216_006L);
        AtomicReference<@Nullable List<ConnectedProject>> seededAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable RepositorySelection> modeAtDiscovery = new AtomicReference<>();
        AtomicReference<@Nullable Boolean> activeAtDiscovery = new AtomicReference<>();
        when(groupSync.syncGroupProjects(anyLong(), eq(GROUP), eq(SERVER_URL))).thenAnswer(invocation -> {
            long scopeId = invocation.getArgument(0);
            seededAtDiscovery.set(connectedProjects.findAllByWorkspaceId(scopeId));
            modeAtDiscovery.set(WorkspaceTestFixtures.selectionOf(scopeId));
            activeAtDiscovery.set(connectionRepository
                    .findActive(scopeId, IntegrationKind.GITLAB)
                    .isPresent());
            return GitLabSyncResult.completed(List.of(discoveredRepository(), sibling), 1, 0, 0);
        });

        workspace = startWorkspace(caller, "selected-at-creation");
        addGroup(caller, workspace, List.of(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID, NESTED_PROJECT_ID))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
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
                .extracting(ConnectedProject::getNativeId, ConnectedProject::getPathWithNamespace)
                .containsExactlyInAnyOrder(
                        tuple(NESTED_PROJECT_ID, NESTED_PROJECT), tuple(REPOSITORY_NATIVE_ID, REPOSITORY));
        assertThat(connectedProjects.findAllByWorkspaceId(workspace.getId()))
                .extracting(ConnectedProject::getNativeId)
                .containsExactlyInAnyOrder(NESTED_PROJECT_ID, REPOSITORY_NATIVE_ID);
    }

    @Test
    void shouldConnectNothingWhenGitLabDoesNotConfirmASelectedProject() throws Exception {
        Consumer<HttpHeaders> caller = gitLabCaller("refused-owner");
        for (var refusal : Map.of(
                        HttpStatus.UNPROCESSABLE_CONTENT, new Answer.Refused("Project 2216007 is not in group team."),
                        HttpStatus.BAD_GATEWAY, new Answer.Unanswered("GitLab did not confirm this token"))
                .entrySet()) {
            String slug = "refused-" + refusal.getKey().value();
            doReturn(refusal.getValue()).when(tokenCheck).check(any());

            Workspace started = startWorkspace(caller, slug);
            addGroup(caller, started, List.of(2_216_007L))
                    .expectStatus()
                    .isEqualTo(refusal.getKey().value())
                    .expectBody(Void.class);

            assertThat(connectionRepository.findByWorkspaceId(started.getId())).isEmpty();
        }
        awaitMonitoringIdle();
        assertThat(connectedProjects.findAll())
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
        GitLabProjectAdmission.ConnectionRead before = inWorkspace(
                        () -> admission.captureConnection(workspaceId, gitLabServerId()))
                .orElseThrow();
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProject(workspaceId, NESTED_PROJECT);

        addByHand(connected, NESTED_PROJECT);

        // A selected workspace's Add keeps GitLab's id even with no stop or mirror to look it up.
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(NESTED_PROJECT_ID));
        assertThat(inWorkspace(() ->
                        admission.discover(before, NESTED_PROJECT_ID, NESTED_PROJECT, SERVER_URL, () -> "written")))
                .isEmpty();
        GitLabProjectAdmission.ConnectionRead after = inWorkspace(
                        () -> admission.captureConnection(workspaceId, gitLabServerId()))
                .orElseThrow();
        assertThat(inWorkspace(() ->
                        admission.discover(after, NESTED_PROJECT_ID, NESTED_PROJECT, SERVER_URL, () -> "written")))
                .contains("written");
    }

    @Test
    void shouldAdmitAProjectCreatedAfterTheReadWhenTheWorkspaceFollowsTheWholeGroup() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        GitLabProjectAdmission.ConnectionRead read = inWorkspace(
                        () -> admission.captureConnection(connected.getId(), gitLabServerId()))
                .orElseThrow();

        assertThat(inWorkspace(() ->
                        admission.discover(read, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written")))
                .contains("written");
    }

    @Test
    void shouldStoreNothingOfAReadThatBeganBeforeTheTokenWasReplaced() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        GitLabProjectAdmission.ConnectionRead before = inWorkspace(
                        () -> admission.captureConnection(workspaceId, gitLabServerId()))
                .orElseThrow();

        ConnectionFixtures.storeToken(
                tokenReplacement, connectionRepository, workspaceId, IntegrationKind.GITLAB, "replaced");

        assertThat(inWorkspace(() ->
                        admission.discover(before, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written")))
                .isEmpty();
        GitLabProjectAdmission.ConnectionRead after = inWorkspace(
                        () -> admission.captureConnection(workspaceId, gitLabServerId()))
                .orElseThrow();
        assertThat(inWorkspace(() ->
                        admission.discover(after, 2_216_004L, GROUP + "/created-later", SERVER_URL, () -> "written")))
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
        Project shared = foreignRepository(sharedPath, sharedId);
        ConnectedProject held = connectProject(holder, sharedPath, sharedId);
        GitLabProjectAdmission.ConnectionRead read = inWorkspace(
                        () -> admission.captureConnection(workspaceId, gitLabServerId()))
                .orElseThrow();

        assertThat(inWorkspace(() -> admission.discover(read, sharedId, sharedPath, SERVER_URL, () -> "written")))
                .isEmpty();

        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), sharedId))
                .isEmpty();
        assertThat(connectedProjects.findById(held.getId())).isPresent();
        assertThat(projects.findById(shared.getId()))
                .hasValueSatisfying(repository ->
                        assertThat(repository.getPathWithNamespace()).isEqualTo(sharedPath));
    }

    /** A caller whose one GitLab identity is on the connected instance, as workspace creation requires. */
    private Consumer<HttpHeaders> gitLabCaller(String login) {
        Account account = accountRepository.save(new Account(login));
        IdentityProvider gitlab = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER_URL)
                .orElseGet(() ->
                        identityProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER_URL)));
        long nativeId = 2_216_100L + Objects.requireNonNull(account.getId());
        TestUserFactory.ensureUser(fixtureSql, userRepository, login, nativeId, gitlab);
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(Objects.requireNonNull(gitlab.getId()));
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
        Project project = discoveredRepository();
        long projectId = project.getNativeId();
        long original = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        ReviewSettingsFixtures.select(workspaceId, ReviewScopeMode.SELECTED, ReviewScopeMode.ALL);
        long repositoryItemId = StoredWorkFixtures.selectPlace(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), project.getId())
                .itemId();
        practiceReviewRepositoryTargetRepository.save(
                new ReviewScopeRepository(workspaceId, repositoryItemId, List.of()));
        String renamed = GROUP + "/renamed-repository";
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(projectId, renamed)))
                .when(projectSyncService)
                .fetchProjectById(workspaceId, projectId);

        deliver(
                connected,
                onProject(fixture("integrations/gitlab/issue.open.json"), renamed, projectId),
                "work-at-new-path");
        awaitAcknowledged();

        // Before the rename event: the work event alone must have moved the original monitor and
        // its review target.
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .hasValueSatisfying(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getPathWithNamespace()).isEqualTo(renamed);
                });
        assertThat(AcrossWorkspaces.all(issueRepository))
                .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
        Workspace reviewed = workspaceRepository.findById(workspaceId).orElseThrow();
        assertThat(OrganizationJobs.workspace(workspaceId)
                        .call(() ->
                                practiceReviewCoverageService.scope(WorkspacePortFixtures.reviewWorkspace(reviewed)))
                        .repositories())
                .extracting(ReviewRepositoryTarget::repositoryItemId)
                .containsExactly(repositoryItemId);
        assertThat(OrganizationJobs.workspace(workspaceId)
                        .call(() -> practiceReviewCoverageService.admission(
                                WorkspacePortFixtures.reviewWorkspace(reviewed)))
                        .admits(repositoryItemId, "main", null, true))
                .isTrue();
        assertThat(OrganizationJobs.workspace(workspaceId)
                        .call(() -> practiceReviewCoverageService.admission(
                                WorkspacePortFixtures.reviewWorkspace(reviewed)))
                        .admits(Long.MAX_VALUE, "main", null, true))
                .isFalse();

        ObjectNode rename = (ObjectNode) projectCreate(renamed, projectId);
        rename.put("event_name", "project_rename");
        deliver(connected, rename, "rename-after-work");
        awaitAcknowledged();

        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), projectId))
                .hasValueSatisfying(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getPathWithNamespace()).isEqualTo(renamed);
                });
    }

    @Test
    void shouldFollowARenameADiscoveryListsWithTheExistingMonitor() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        Project project = discoveredRepository();
        long original = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), REPOSITORY)
                .orElseThrow()
                .getId();
        String renamed = GROUP + "/renamed-repository";
        project.setPathWithNamespace(renamed);
        Project listed = projects.save(project);

        assertThat(inWorkspace(
                        () -> repositoryMonitors.monitorAllowed(workspaceId, connectionId(connected), List.of(listed))))
                .isZero();

        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), project.getNativeId()))
                .hasValueSatisfying(monitor -> {
                    assertThat(monitor.getId()).isEqualTo(original);
                    assertThat(monitor.getPathWithNamespace()).isEqualTo(renamed);
                });
    }

    /** GitLab gave the path to another project. The project that had it stays until GitLab reports its new path. */
    @Test
    void shouldConnectTheOtherProjectsWhenTheStoredPathOfOneBelongsToAnotherProject() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        String path = GROUP + "/given-to-another";
        ConnectedProject former = connectProject(connected, path, 911L);
        Project replacement = foreignRepository(path, 912L);
        Project other = foreignRepository(GROUP + "/other", 913L);

        assertThat(inWorkspace(() -> repositoryMonitors.monitorAll(
                        connected.getId(), connectionId(connected), List.of(replacement, other))))
                .isEqualTo(1);

        assertThat(connectedProjects.findById(former.getId()))
                .hasValueSatisfying(
                        kept -> assertThat(kept.getPathWithNamespace()).isEqualTo(path));
        assertThat(connectedProjects.existsByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), connectionId(connected), 912L))
                .isFalse();
        assertThat(connectedProjects.existsByWorkspaceIdAndConnectionIdAndNativeId(
                        connected.getId(), connectionId(connected), 913L))
                .isTrue();
    }

    @Test
    void shouldShowAnEmptyProjectAndBringTheSameItemBackWhenItIsConnectedAgain() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        Project empty = foreignRepository(GROUP + "/empty", 914L);
        Workspace loaded = workspaceRepository.findById(connected.getId()).orElseThrow();
        long connection = connectionId(connected);

        assertThat(inWorkspace(() -> repositoryMonitors.monitorAll(loaded.getId(), connection, List.of(empty))))
                .isEqualTo(1);
        long item = shownItem(connected, empty).orElseThrow();
        assertThat(inWorkspace(() -> repositoryMonitors.monitorAll(loaded.getId(), connection, List.of(empty))))
                .isZero();
        assertThat(shownItem(connected, empty)).contains(item);

        long monitored = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndNativeId(connected.getId(), connection, 914L)
                .orElseThrow()
                .getId();
        OrganizationJobs.workspace(connected.getId()).run(() -> syncTargetProvider.removeSyncTarget(monitored));
        assertThat(shownItem(connected, empty)).isEmpty();

        assertThat(inWorkspace(() -> repositoryMonitors.monitorAll(loaded.getId(), connection, List.of(empty))))
                .isEqualTo(1);
        assertThat(shownItem(connected, empty)).contains(item);
    }

    private Optional<Long> shownItem(Workspace target, Project project) {
        return jdbc
                .query(
                        "SELECT id FROM item WHERE workspace_id=? AND server_id=? AND native_id=? AND kind='gitlab.project' AND removed_at IS NULL",
                        (row, number) -> row.getLong(1),
                        target.getId(),
                        project.getServerId(),
                        Long.toString(project.getNativeId()))
                .stream()
                .findFirst();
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
        Project samePathElsewhere =
                foreignRepository(GROUP + "/on-another-instance", 901L, Objects.requireNonNull(otherInstance.getId()));
        Project outsideGroup = foreignRepository("othergroup/outside", 902L);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();

        assertThat(inWorkspace(() -> repositoryMonitors.monitorAllowed(
                        loaded.getId(), connectionId, List.of(samePathElsewhere, outsideGroup))))
                .isZero();

        Project project = foreignRepository(NESTED_PROJECT, NESTED_PROJECT_ID);
        ExecutorService committer = Executors.newSingleThreadExecutor();
        try {
            Integer created = inWorkspace(() -> transactionTemplate.execute(status -> {
                Workspace managed = workspaceRepository.findById(workspaceId).orElseThrow();
                CompletableFuture.runAsync(
                                OrganizationJobs.capture(() -> WorkspaceTestFixtures.selectRepositories(
                                        managed, RepositorySelection.SELECTED)),
                                committer)
                        .orTimeout(20, SECONDS)
                        .join();
                return repositoryMonitors.monitorAllowed(managed.getId(), connectionId, List.of(project));
            }));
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
            Future<?> disconnect = threads.submit(OrganizationJobs.capture(() -> fixtureSql
                    .transactionsOf(workspaceId)
                    .executeWithoutResult(status -> {
                        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                        Connection connection =
                                connectionRepository.findById(connectionId).orElseThrow();
                        ReflectionTestUtils.setField(connection, "state", ConnectionState.DISCONNECTED);
                        connectionRepository.save(connection);
                        locked.countDown();
                        awaitUninterruptibly(release);
                    })));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<Integer> creator = threads.submit(OrganizationJobs.captureCall(() ->
                    inWorkspace(() -> repositoryMonitors.monitorAll(loaded.getId(), connectionId, List.of(project)))));
            assertThatThrownBy(() -> creator.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            disconnect.get(20, SECONDS);

            assertThat(creator.get(20, SECONDS)).isZero();
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThatThrownBy(() -> addByHand(connected, NESTED_PROJECT))
                .isInstanceOf(RepositoryProviderNotConnectedException.class);
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .isEmpty();
        assertThat(connectedProjects.findAllByWorkspaceId(workspaceId))
                .extracting(ConnectedProject::getNativeId)
                .doesNotContain(901L, 902L, NESTED_PROJECT_ID);
    }

    @Test
    void shouldNotAddByHandAProjectTheWorkspaceMonitorsUnderAnotherPath() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Project project = discoveredRepository();
        String renamed = GROUP + "/renamed-repository";
        project.setPathWithNamespace(renamed);
        projects.save(project);
        doReturn(Optional.of(reported(project.getNativeId(), renamed)))
                .when(projectSyncService)
                .fetchProject(workspaceId, renamed);
        doReturn(Optional.of(reported(NESTED_PROJECT_ID, NESTED_PROJECT)))
                .when(projectSyncService)
                .fetchProject(workspaceId, NESTED_PROJECT);

        assertThatThrownBy(() -> addByHand(connected, renamed)).isInstanceOf(RepositoryAlreadyMonitoredException.class);
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), project.getNativeId()))
                .isPresent();

        // Adding by hand waits on the same lifecycle lock as every automatic creator.
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = threads.submit(OrganizationJobs.capture(
                    () -> fixtureSql.transactionsOf(workspaceId).executeWithoutResult(status -> {
                        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                        locked.countDown();
                        awaitUninterruptibly(release);
                    })));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<?> manual = threads.submit(OrganizationJobs.capture(() -> addByHand(connected, NESTED_PROJECT)));
            assertThatThrownBy(() -> manual.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(20, SECONDS);
            manual.get(20, SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT))
                .isPresent();
    }

    @Test
    void shouldCreateOneMonitorWhenCreatorsWaitOnTheConnectionLifecycleLock() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        long workspaceId = connected.getId();
        long connectionId = connectionId(connected);
        Project project = foreignRepository(NESTED_PROJECT, NESTED_PROJECT_ID);
        Workspace loaded = workspaceRepository.findById(workspaceId).orElseThrow();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            Future<?> holder = threads.submit(OrganizationJobs.capture(
                    () -> fixtureSql.transactionsOf(workspaceId).executeWithoutResult(status -> {
                        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
                        locked.countDown();
                        awaitUninterruptibly(release);
                    })));
            assertThat(locked.await(20, SECONDS)).isTrue();
            Future<Integer> first = threads.submit(OrganizationJobs.captureCall(() -> inWorkspace(
                    () -> repositoryMonitors.monitorAllowed(loaded.getId(), connectionId, List.of(project)))));
            Future<Integer> second = threads.submit(OrganizationJobs.captureCall(() -> inWorkspace(
                    () -> repositoryMonitors.monitorAllowed(loaded.getId(), connectionId, List.of(project)))));

            // Neither creator may decide while the lifecycle lock is held elsewhere.
            assertThatThrownBy(() -> first.get(1, SECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            holder.get(20, SECONDS);

            assertThat(first.get(20, SECONDS) + second.get(20, SECONDS)).isEqualTo(1);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), NESTED_PROJECT_ID))
                .hasValueSatisfying(
                        monitor -> assertThat(monitor.getPathWithNamespace()).isEqualTo(NESTED_PROJECT));
    }

    @Test
    void shouldNotResumeMonitoringWhenTheMonitorIsRemovedWhileADeliveryIsPrepared() throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isPresent();
        // The project is moved out of the group while GitLab is asked for the users of work on it.
        doAnswer(invocation -> {
                    connectedProjects
                            .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                                    connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                            .ifPresent(connectedProjects::delete);
                    return Map.of();
                })
                .when(gitLabUserService)
                .fetchCanonicalUsers(eq(connected.getId()), anyCollection());

        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "moved-while-prepared");

        awaitAcknowledged();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY))
                .isEmpty();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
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

        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "token-replaced");

        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(AcrossWorkspaces.all(issueRepository))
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

        deliver(
                connected,
                onProject(fixture("integrations/gitlab/issue.open.json"), NESTED_PROJECT, NESTED_PROJECT_ID),
                "retry");

        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(AcrossWorkspaces.all(issueRepository))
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
        connectProject(elsewhere, REPOSITORY, REPOSITORY_NATIVE_ID);
        long connectionId = connectionId(elsewhere);
        GitLabWebhookSecretToken.Issued issued = issueForHeldHook(elsewhere, "https://gitlab.example.com");

        assertThat(ingest(
                        connectionId,
                        routeOf(issued),
                        issued.token(),
                        "https://gitlab.example.com",
                        "elsewhere",
                        bytes(fixture("integrations/gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedDeliveries(elsewhere, fixture("integrations/gitlab/issue.open.json"), "elsewhere"))
                .isEqualTo(1);
        awaitAcknowledged();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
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
                        bytes(fixture("integrations/gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);
        GitLabWebhookSecretToken.Issued unknownRoute = webhookSecretToken.issue(GitLabProofFixture.route(
                999_999L, connected.getId(), SERVER_URL, GROUP_ID, UUID.randomUUID(), UUID.randomUUID()));
        assertThat(ingest(
                        999_999L,
                        routeOf(unknownRoute),
                        unknownRoute.token(),
                        SERVER_URL,
                        "unknown",
                        bytes(fixture("integrations/gitlab/issue.open.json"))))
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitAcknowledged();
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    @Test
    void shouldRecordWhatGitLabReadForAMergeRequestOnAProjectStillMonitored() throws Exception {
        MergeRequest mergeRequest = deliverMergeRequestUpdateWhileGitLabIsRead(connected -> {});

        assertThat(mergeRequest.getDetailedMergeStatus()).isEqualTo("mergeable");
        assertThat(closingIssuesOf(mergeRequest)).isOne();
    }

    @Test
    void shouldRecordNothingReadForAMergeRequestWhoseProjectStopsBeingMonitoredWhileGitLabIsRead() throws Exception {
        MergeRequest mergeRequest = deliverMergeRequestUpdateWhileGitLabIsRead(connected -> connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .ifPresent(connectedProjects::delete));

        assertThat(mergeRequest.getDetailedMergeStatus()).isNull();
        assertThat(closingIssuesOf(mergeRequest)).isZero();
    }

    @Test
    void shouldRecordNothingReadForAMergeRequestWhoseProjectMovesOutOfTheGroupWhileGitLabIsRead() throws Exception {
        // Another workspace's connection records the move; this connection and its monitor are left
        // as they were.
        MergeRequest mergeRequest =
                deliverMergeRequestUpdateWhileGitLabIsRead(connected -> transactionTemplate.executeWithoutResult(
                        status -> projects.findByServerIdAndPathWithNamespace(gitLabServerId(), REPOSITORY)
                                .orElseThrow()
                                .setPathWithNamespace("elsewhere/demo-repository")));

        assertThat(mergeRequest.getDetailedMergeStatus()).isNull();
        assertThat(closingIssuesOf(mergeRequest)).isZero();
    }

    private MergeRequest deliverMergeRequestUpdateWhileGitLabIsRead(Consumer<Workspace> duringRead) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("integrations/gitlab/issue.open.json"), "closed-issue");
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
                .until(() -> AcrossWorkspaces.all(issueRepository).stream()
                        .anyMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId())));
        when(readinessReader.read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID)))
                .thenAnswer(invocation -> {
                    MergeRequest stored = storedMergeRequest();
                    duringRead.accept(connected);
                    return new GitLabMergeRequestReadinessReader.Facts(
                            REPOSITORY_NATIVE_ID,
                            Objects.requireNonNull(stored.getNativeId()),
                            "opened",
                            Objects.requireNonNull(stored.getUpdatedAt()),
                            Objects.requireNonNull(stored.getHeadSha()),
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

        deliver(connected, fixture("integrations/gitlab/merge_request.update.json"), "merge-request-update");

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
        MergeRequest merged = deliverMergeWhileGitLabIsRead(connected -> {});

        assertThat(merged.getState()).isEqualTo(MergeRequest.State.MERGED);
        assertThat(Objects.requireNonNull(merged.getMergeUser()).getId()).isEqualTo(userId(MEMBER_USER_ID));
        assertThat(merged.getMergedAt()).isEqualTo(MERGED_AT);
        assertThat(mergesOffered(merged)).isEqualTo(1);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectStopsBeingMonitoredWhileGitLabIsRead()
            throws Exception {
        MergeRequest merged = deliverMergeWhileGitLabIsRead(connected -> connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        connected.getId(), WorkspaceTestFixtures.sourceId(connected.getId()), REPOSITORY)
                .ifPresent(connectedProjects::delete));

        assertKeptOnlyWhatTheHookSaid(merged);
    }

    @Test
    void shouldKeepTheMergeButRecordNoMergerAndOfferNoReviewWhenTheProjectMovesOutOfTheGroupWhileGitLabIsRead()
            throws Exception {
        // Another workspace's connection records the move; this connection and its monitor are left
        // as they were.
        MergeRequest merged = deliverMergeWhileGitLabIsRead(connected -> transactionTemplate.executeWithoutResult(
                status -> projects.findByServerIdAndPathWithNamespace(gitLabServerId(), REPOSITORY)
                        .orElseThrow()
                        .setPathWithNamespace("elsewhere/demo-repository")));

        assertKeptOnlyWhatTheHookSaid(merged);
    }

    private void assertKeptOnlyWhatTheHookSaid(MergeRequest merged) {
        assertThat(merged.getState()).isEqualTo(MergeRequest.State.MERGED);
        assertThat(merged.getMergeCommitSha()).isEqualTo(HOOK_MERGE_COMMIT);
        assertThat(merged.getMergeUser()).isNull();
        assertThat(merged.getMergedAt()).isNull();
        assertThat(scmEvents.of(
                        ScmDomainEvent.PullRequestClosed.class,
                        closed -> closed.pullRequest().id(),
                        merged.getId()))
                .anyMatch(ScmDomainEvent.PullRequestClosed::wasMerged);
        assertThat(mergesOffered(merged)).isZero();
    }

    private MergeRequest deliverMergeWhileGitLabIsRead(Consumer<Workspace> duringRead) throws Exception {
        Workspace connected = connectGroup();
        awaitMonitoringIdle();
        deliver(connected, fixture("integrations/gitlab/merge_request.update.json"), "merge-request-opened");
        awaitAcknowledged();
        scmEvents.clear();
        when(readinessReader.read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID)))
                .thenAnswer(invocation -> {
                    MergeRequest stored = storedMergeRequest();
                    duringRead.accept(connected);
                    return new GitLabMergeRequestReadinessReader.Facts(
                            REPOSITORY_NATIVE_ID,
                            Objects.requireNonNull(stored.getNativeId()),
                            "merged",
                            Objects.requireNonNull(stored.getUpdatedAt()),
                            Objects.requireNonNull(stored.getHeadSha()),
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

        deliver(connected, fixture("integrations/gitlab/merge_request.merge.json"), "merge-request-merged");

        awaitAcknowledged();
        verify(readinessReader, times(2)).read(eq(connected.getId()), eq(REPOSITORY), eq(MERGE_REQUEST_IID));
        assertThat(connectionRepository
                        .findById(connectionId(connected))
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        return storedMergeRequest();
    }

    private long closingIssuesOf(MergeRequest mergeRequest) {
        long space = Objects.requireNonNull(workspace).getId();
        var item = StoredWorkFixtures.selected(space, mergeRequest.getId());
        return OrganizationJobs.workspace(space)
                .call(() -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=? AND type='closes'",
                        Long.class,
                        space,
                        item.connectionId(),
                        item.itemId())));
    }

    private long mergesOffered(MergeRequest mergeRequest) {
        return scmEvents.stream(
                        ScmDomainEvent.PullRequestMerged.class,
                        offered -> offered.pullRequest().id(),
                        mergeRequest.getId())
                .count();
    }

    private Long userId(long nativeId) {
        return userRepository
                .findByNativeIdAndServerId(nativeId, gitLabServerId())
                .orElseThrow()
                .getId();
    }

    private MergeRequest storedMergeRequest() {
        Project repository = projects.findByServerIdAndNativeId(gitLabServerId(), REPOSITORY_NATIVE_ID)
                .orElseThrow();
        return mergeRequests
                .findByProject_IdAndIidAndDeletedAtIsNull(repository.getId(), MERGE_REQUEST_IID)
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
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
    }

    private void assertEndedUnhandled(long event) {
        assertThat(eventJdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, event))
                .isEqualTo("DONE");
        assertThat(AcrossWorkspaces.all(issueRepository))
                .noneMatch(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()));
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
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(20))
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

    /** As the route of the workspace, which runs in that workspace. */
    private void addByHand(Workspace connected, String path) {
        OrganizationJobs.workspace(connected.getId())
                .run(() -> workspaceRepositoryMonitorService.addRepositoryToMonitor(
                        connected.getWorkspaceSlug(), connectionId(connected), path));
    }

    /** Runs what a request or a job for the workspace of this test runs. */
    private <T extends @Nullable Object> T inWorkspace(Supplier<T> work) {
        return OrganizationJobs.workspace(Objects.requireNonNull(workspace).getId())
                .call(work::get);
    }

    private @Nullable Long parentIdOf(Group group) {
        return inWorkspace(() -> jdbc.queryForObject(
                "SELECT parent_group_id FROM gitlab.\"group\" WHERE id = ?", Long.class, group.getId()));
    }

    /** The subgroup the member fixture names, as the group sync stores it. */
    private Group subgroup() {
        Group root = group(GROUP_ID, GROUP);
        Group subgroup = group(SUBGROUP_ID, GROUP + "/test-subgroup");
        subgroup.setParentGroup(root);
        return inWorkspace(() -> groups.save(subgroup));
    }

    private ConnectedProject connectProject(Workspace target, String path, long nativeId) {
        return connectProject(target, WorkspaceTestFixtures.sourceId(target.getId()), path, nativeId);
    }

    private ConnectedProject connectProject(Workspace target, long connection, String path, long nativeId) {
        ConnectedProject project = new ConnectedProject();
        project.setWorkspaceId(target.getId());
        project.setConnectionId(connection);
        project.setServerId(Objects.requireNonNull(gitLabProvider().getId()));
        project.setPathWithNamespace(path);
        project.setNativeId(nativeId);
        return connectedProjects.saveAndFlush(project);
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

    /** A repository another workspace owns, outside this test's connected group. */
    private Project foreignRepository(String nameWithOwner, long nativeId) {
        return foreignRepository(nameWithOwner, nativeId, gitLabServerId());
    }

    private Project foreignRepository(String nameWithOwner, long nativeId, long serverId) {
        Project repository = new Project();
        repository.setNativeId(nativeId);
        repository.setName(nameWithOwner.substring(nameWithOwner.lastIndexOf('/') + 1));
        repository.setPathWithNamespace(nameWithOwner);
        repository.setWebUrl(SERVER_URL + "/" + nameWithOwner);
        repository.setVisibility(ProjectVisibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setServerId(serverId);
        return projects.save(repository);
    }

    private long gitLabServerId() {
        return Objects.requireNonNull(gitLabProvider().getId());
    }

    private Workspace startWorkspace(Consumer<HttpHeaders> caller, String slug) {
        webTestClient
                .post()
                .uri("/workspaces")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(slug, slug))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        return workspaceRepository.findByWorkspaceSlug(slug).orElseThrow();
    }

    private WebTestClient.ResponseSpec addGroup(Consumer<HttpHeaders> caller, Workspace target, List<Long> projectIds) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", target.getWorkspaceSlug())
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(
                        ReconnectGitLabRequestDTO.KIND,
                        "glpat-test",
                        null,
                        GROUP,
                        null,
                        SERVER_URL,
                        RepositorySelection.SELECTED,
                        projectIds))
                .exchange();
    }

    /** Connects a GitLab group, which starts its initialization. */
    private Workspace connectGroup() {
        Workspace saved = workspaceRepository.save(
                WorkspaceTestFixtures.gitLabPatWorkspace(GROUP).build());
        workspace = saved;
        TokenConnections.connect(
                beans, saved.getId(), new GitLabConfig(SERVER_URL, GROUP_ID, null), GROUP, tokenOf(saved));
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
        fixtureSql.transactionsOf(target.getId()).executeWithoutResult(status -> {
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
    private Group group(long nativeId, String path) {
        long serverId = gitLabServerId();
        long connectionId =
                WorkspaceTestFixtures.sourceId(Objects.requireNonNull(workspace).getId());
        return inWorkspace(() -> groups.findByConnectionIdAndServerIdAndNativeId(connectionId, serverId, nativeId)
                .orElseGet(() -> {
                    Group group = new Group();
                    group.setWorkspaceId(Objects.requireNonNull(workspace).getId());
                    group.setConnectionId(connectionId);
                    group.setNativeId(nativeId);
                    group.setServerId(serverId);
                    group.setFullPath(path);
                    group.setName(path.substring(path.lastIndexOf('/') + 1));
                    group.setWebUrl(SERVER_URL + "/" + path);
                    return groups.save(group);
                }));
    }

    /** The rows GitLab project discovery writes for the group's one project. */
    private Project discoveredRepository() {
        return projects.findByServerIdAndPathWithNamespace(gitLabServerId(), REPOSITORY)
                .orElseGet(() -> {
                    IdentityProvider provider = gitLabProvider();
                    Group group = group(GROUP_ID, GROUP);

                    Project repository = new Project();
                    repository.setNativeId(REPOSITORY_NATIVE_ID);
                    repository.setName("demo-repository");
                    repository.setPathWithNamespace(REPOSITORY);
                    repository.setWebUrl(SERVER_URL + "/" + REPOSITORY);
                    repository.setVisibility(ProjectVisibility.PRIVATE);
                    repository.setDefaultBranch("main");
                    repository.setCreatedAt(Instant.now());
                    repository.setUpdatedAt(Instant.now());
                    repository.setGroup(group);
                    repository.setServerId(Objects.requireNonNull(provider.getId()));
                    return projects.save(repository);
                });
    }

    private void holdFullSync() {
        when(memberSync.sync(anyLong())).thenAnswer(invocation -> {
            syncBlocked.countDown();
            releaseSync.await();
            return new GroupSync.Result(0, true, null, true);
        });
    }

    /** What an administrator's "Sync now" runs. */
    private void reconcile(Workspace target) {
        OrganizationJobs.workspace(target.getId())
                .run(() -> syncStatusService.triggerSync(
                        target.getId(), connectionId(target), SyncJobType.RECONCILIATION, null));
    }

    /** The scope sync with discovery and group members, and no other GitLab sync service. */
    private GitLabScopeSync scopeSyncWithoutRepositoryServices() {
        SyncTargetProvider syncTargets = beans.getBean(SyncTargetProvider.class);
        RepositorySources repositorySources = beans.getBean(RepositorySources.class);
        GitLabRepositorySync repositorySync = new GitLabRepositorySync(
                syncTargets,
                projects,
                beans.getBean(ConnectedProjectRepository.class),
                beans.getBean(GitLabGraphQlClientProvider.class),
                repositorySources,
                projectSyncService,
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
                memberSync,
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
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .until(() -> executor.getActiveCount() == 0 && executor.getQueueSize() == 0);
    }

    private void assertIssueAndNotePersistedOnce() throws Exception {
        await().pollInSameThread().atMost(Duration.ofSeconds(20)).until(() -> commentsWithNativeId() == 1);
        assertThat(AcrossWorkspaces.all(issueRepository))
                .filteredOn(issue -> NATIVE_ISSUE_ID.equals(issue.getNativeId()))
                .singleElement()
                .satisfies(issue -> assertThat(issue.getIid()).isEqualTo(5));
        transactionTemplate.executeWithoutResult(status -> assertThat(AcrossWorkspaces.all(noteRepository))
                .filteredOn(comment -> NATIVE_NOTE_ID.equals(comment.getNativeId()))
                .singleElement()
                .extracting(Note::getIssue)
                .satisfies(issue ->
                        assertThat(Objects.requireNonNull(issue).getNativeId()).isEqualTo(NATIVE_ISSUE_ID)));
        // The handler commits before its event ends, so the event's end can trail the rows.
        awaitAcknowledged();
        assertThat(eventJdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE provider = 'gitlab' AND attempt > 1", Long.class))
                .isZero();
    }

    private long commentsWithNativeId() {
        return AcrossWorkspaces.all(noteRepository).stream()
                .filter(comment -> NATIVE_NOTE_ID.equals(comment.getNativeId()))
                .count();
    }
}
