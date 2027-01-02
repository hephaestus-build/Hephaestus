package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenValidationRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenValidationResponseDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

@DisplayName("GitLab workspace creation integration")
@Import(GitLabSetupAnswers.Configuration.class)
class GitLabWorkspaceCreationIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private SystemSecrets systemSecrets;

    @MockitoSpyBean
    private GitLabTokenCheck fixtureGitLabGroups;

    @Autowired
    private GitLabSetupAnswers setupAnswers;

    /** GitLab has the group under the path that the request names. */
    private static Answer confirmedGroup(InvocationOnMock call) {
        Question question = call.getArgument(0);
        String path = Objects.requireNonNullElse(question.accountName(), "my-group");
        String id = Objects.requireNonNullElse(question.accountId(), "42");
        return new Answer.Confirmed(
                new GitLabConfig(question.serverUrl(), Long.valueOf(id), null),
                new TokenCheck.Account(path, AccountType.ORG),
                List.of());
    }

    @BeforeEach
    void confirmFixtureGroup() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        reset(webhookProvider);
        doAnswer(GitLabWorkspaceCreationIntegrationTest::confirmedGroup)
                .when(fixtureGitLabGroups)
                .check(any());
    }

    @AfterEach
    void resetWebhookProvider() {
        setupAnswers.clear();
        reset(webhookProvider);
    }

    @Autowired
    private GitLabWebhookClient webhookProvider;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @Autowired
    private ProviderResourceOperationOwnerRepository operationOwners;

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("gitlab.lrz.de", OfflineNetwork.PUBLIC_ADDRESS);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private LoginProviderRepository loginProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private ApplicationEventMulticaster events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private StoredCredentials credentials;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

    /** {@code hephaestus.integration.gitlab.default-server-url} in the test profile. */
    private static final String DEFAULT_INSTANCE = "https://gitlab.lrz.de";

    private Consumer<HttpHeaders> gitLabCaller(String login) {
        return gitLabCaller(login, gitLabInstance(DEFAULT_INSTANCE));
    }

    /** A caller linked once on each of {@code instances}, with a distinct subject per link. */
    private Consumer<HttpHeaders> gitLabCaller(String login, IdentityProvider... instances) {
        Account account = accountRepository.save(new Account(login));
        for (IdentityProvider gitlab : instances) {
            Identity link = new Identity();
            link.setAccount(account);
            link.setServerId(persistedId(gitlab.getId()));
            long nativeId = subject(account, gitlab);
            TestUserFactory.ensureUser(fixtureSql, userRepository, login, nativeId, gitlab);
            link.setProviderUserKey(String.valueOf(nativeId));
            identityRepository.save(link);
        }
        String token = "mock-jwt-sub-" + persistedId(account.getId());
        return headers -> headers.setBearerAuth(token);
    }

    private static long subject(Account account, IdentityProvider gitlab) {
        return 70_000 + persistedId(account.getId()) * 100 + persistedId(gitlab.getId());
    }

    private record GitLabCaller(long accountId, Consumer<HttpHeaders> headers, ProviderUser scmUser) {}

    /** Adds the SCM mirror belonging to the caller's verified provider subject. */
    private GitLabCaller gitLabCallerWithMirror(String login) {
        Account account = accountRepository.save(new Account(login));
        IdentityProvider gitlab = gitLabInstance(DEFAULT_INSTANCE);
        long nativeId = 70_000 + persistedId(account.getId());
        ProviderUser scmUser = TestUserFactory.ensureUser(fixtureSql, userRepository, login, nativeId, gitlab);
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(persistedId(gitlab.getId()));
        link.setProviderUserKey(String.valueOf(nativeId));
        identityRepository.save(link);
        long accountId = persistedId(account.getId());
        return new GitLabCaller(accountId, headers -> headers.setBearerAuth("mock-jwt-sub-" + accountId), scmUser);
    }

    private IdentityProvider gitLabInstance(String serverUrl) {
        return gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, serverUrl)
                .orElseGet(
                        () -> gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, serverUrl)));
    }

    private void configureGitLabLogin(String registrationId, String baseUrl) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.GITLAB);
        provider.setDisplayName("GitLab Example");
        provider.setBaseUrl(baseUrl);
        provider.setServerId(persistedId(gitLabInstance(baseUrl).getId()));
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes("read_user");
        loginProviderRepository.save(provider);
    }

    private Workspace startWorkspace(Consumer<HttpHeaders> auth, String slug) {
        post(auth, slug).expectStatus().isCreated().expectBody(Void.class);
        return stored(slug);
    }

    private WebTestClient.ResponseSpec post(Consumer<HttpHeaders> auth, String slug) {
        return webTestClient
                .post()
                .uri("/workspaces")
                .headers(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(slug, slug))
                .exchange();
    }

    /** The owner of a new workspace connects its first group. */
    private WebTestClient.ResponseSpec startWithGroup(
            Consumer<HttpHeaders> auth, String slug, @Nullable String serverUrl) {
        startWorkspace(auth, slug);
        return connectGroup(auth, slug, group("glpat-test", null, serverUrl));
    }

    private WebTestClient.ResponseSpec connectGroup(
            Consumer<HttpHeaders> auth, String slug, ReconnectGitLabRequestDTO request) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", slug)
                .headers(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange();
    }

    private static ReconnectGitLabRequestDTO group(String token, @Nullable Long accountId, @Nullable String serverUrl) {
        return new ReconnectGitLabRequestDTO(
                ReconnectGitLabRequestDTO.KIND, token, null, "my-group", accountId, serverUrl, null, null);
    }

    private Workspace stored(String slug) {
        return workspaceRepository.findByWorkspaceSlug(slug).orElseThrow();
    }

    private List<Connection> connectionsOf(String slug) {
        return connectionRepository.findByWorkspaceId(stored(slug).getId());
    }

    @Test
    void shouldConnectNothingWhenGitLabCannotConfirmTheGroupId() {
        Consumer<HttpHeaders> caller = gitLabCaller("group-refused");
        doReturn(new Answer.Refused("We could not verify the GitLab group."))
                .when(fixtureGitLabGroups)
                .check(any());

        startWithGroup(caller, "gitlab-group-refused", DEFAULT_INSTANCE)
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-group-refused")).isEmpty();
    }

    /** The path went to another group after the person chose, and the connection follows every project of its group. */
    @Test
    void shouldFollowTheChosenGroupUnderItsPresentPathWhenItsOldPathBelongsToAnotherGroup() {
        doAnswer(call -> {
                    boolean byId = "42".equals(call.<Question>getArgument(0).accountId());
                    return new Answer.Confirmed(
                            new GitLabConfig(DEFAULT_INSTANCE, byId ? 42L : 99L, null),
                            new TokenCheck.Account(byId ? "renamed-group" : "my-group", AccountType.ORG),
                            List.of());
                })
                .when(fixtureGitLabGroups)
                .check(any());

        var caller = gitLabCaller("chosen-by-id");
        startWorkspace(caller, "gitlab-chosen-by-id");
        connectGroup(caller, "gitlab-chosen-by-id", group("glpat-test", 42L, null))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-chosen-by-id")).singleElement().satisfies(connection -> {
            assertThat(connection.getRoot())
                    .isEqualTo(new Connection.Root(42L, AccountType.ORG, "renamed-group", null));
            assertThat(connection.getConfig()).isEqualTo(new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        });
    }

    @Test
    void shouldKeepNothingWhenTheConnectionFailsAndConnectTheSameGroupNextTime() {
        Consumer<HttpHeaders> caller = gitLabCaller("attach-failed");
        String project = "my-group/attach-failed-five";
        startWorkspace(caller, "gitlab-attach-failed");
        List<Long> followers = new ArrayList<>();
        // Only a connected source can own the project. Fail its transaction after both writes.
        var failBeforeCommit = ApplicationListener.forPayload(payload -> {
            if (payload instanceof ConnectionLifecycleEvent.Activated activated
                    && activated.kind().equals(IntegrationKind.GITLAB)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        var observed = connectedProjects.findActiveWorkspaceIdsAt(project);
                        if (!observed.contains(activated.workspaceId())) return;
                        followers.addAll(observed);
                        throw new InvalidInputException("The connection fails");
                    }
                });
            }
        });
        doReturn(new Answer.Confirmed(
                        new GitLabConfig(DEFAULT_INSTANCE, 42L, null),
                        new TokenCheck.Account("my-group", AccountType.ORG),
                        List.of(new TokenCheck.Repository(5L, project))))
                .when(fixtureGitLabGroups)
                .check(any());
        events.addApplicationListener(failBeforeCommit);
        try {
            connectGroup(
                            caller,
                            "gitlab-attach-failed",
                            new ReconnectGitLabRequestDTO(
                                    ReconnectGitLabRequestDTO.KIND,
                                    "glpat-test",
                                    null,
                                    "my-group",
                                    null,
                                    null,
                                    RepositorySelection.SELECTED,
                                    List.of(5L)))
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        } finally {
            events.removeApplicationListener(failBeforeCommit);
        }

        assertThat(connectionsOf("gitlab-attach-failed")).isEmpty();
        assertThat(followers)
                .as("the project was stored before the transaction failed")
                .hasSize(1);
        assertThat(connectedProjects.findActiveWorkspaceIdsAt(project)).isEmpty();

        doAnswer(GitLabWorkspaceCreationIntegrationTest::confirmedGroup)
                .when(fixtureGitLabGroups)
                .check(any());
        connectGroup(caller, "gitlab-attach-failed", group("glpat-test", null, DEFAULT_INSTANCE))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-attach-failed")).hasSize(1);
    }

    @Test
    void shouldAskGitLabWithNoTransactionOpen() {
        List<Boolean> transactionOpen = new ArrayList<>();
        doAnswer(call -> {
                    transactionOpen.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return confirmedGroup(call);
                })
                .when(fixtureGitLabGroups)
                .check(any());

        startWithGroup(gitLabCaller("no-transaction"), "gitlab-no-transaction", DEFAULT_INSTANCE)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(transactionOpen).containsExactly(false);
    }

    @Test
    void shouldConnectNothingForAnAccountThatIsErasedWhileGitLabAnswers() {
        doAnswer(call -> {
                    jdbc.update(
                            "UPDATE account SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE display_name = ?",
                            "erased-meanwhile");
                    return confirmedGroup(call);
                })
                .when(fixtureGitLabGroups)
                .check(any());

        startWithGroup(gitLabCaller("erased-meanwhile"), "gitlab-erased-owner", DEFAULT_INSTANCE)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-erased-owner")).isEmpty();
    }

    @Test
    void shouldRefuseAnUnconfiguredInstanceBeforeAskingAnyServer() {
        startWithGroup(gitLabCaller("conversation"), "gitlab-unconfigured", "https://gitlab.attacker.example")
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-unconfigured")).isEmpty();
        verify(fixtureGitLabGroups, never()).check(any());
    }

    @Test
    void shouldRejectPreflightServerUrlWithPathOrQueryBeforeResolvingTheInstance() {
        ProblemDetail problem = webTestClient
                .post()
                .uri("/workspaces/gitlab/token-validation")
                .headers(gitLabCaller("conversation"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        new GitLabTokenValidationRequestDTO("glpat-test", DEFAULT_INSTANCE + "/api?redirect=1", null))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertNotNull(problem);
        assertNotNull(problem.getProperties());
        assertThat(problem.getProperties().get("errors"))
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsKey("serverUrl");
    }

    @Test
    void shouldRefuseWhenCallerIsLinkedOnlyOnAnotherGitLabInstance() {
        Consumer<HttpHeaders> linkedElsewhere = gitLabCaller("elsewhere", gitLabInstance("https://gitlab.com"));

        startWithGroup(linkedElsewhere, "gitlab-other-instance", DEFAULT_INSTANCE)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-other-instance")).isEmpty();
    }

    @Test
    void shouldRefuseAnotherInstanceEvenWhenTheCallerCanSignInThere() {
        configureGitLabLogin("gitlab-example", "https://gitlab.example.com");
        Consumer<HttpHeaders> linkedThere =
                gitLabCaller("example", gitLabInstance("https://gitlab.example.com"), gitLabInstance(DEFAULT_INSTANCE));

        startWithGroup(linkedThere, "gitlab-example", "https://gitlab.example.com")
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(connectionsOf("gitlab-example")).isEmpty();
    }

    @Test
    void shouldRefuseASecondGitLabIdentityBeforeTheCallerCanCreateAnAmbiguousWorkspace() {
        var caller = gitLabCallerWithMirror("twice");
        var same = gitLabInstance("HTTPS://GitLab.LRZ.de:443");
        assertThat(same.getId()).isEqualTo(caller.scmUser().getServerId());

        var second = new Identity();
        second.setAccount(accountRepository.findById(caller.accountId()).orElseThrow());
        second.setServerId(persistedId(same.getId()));
        second.setProviderUserKey("70001");

        assertThatThrownBy(() -> identityRepository.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("uk_identity_account_provider");
    }

    @Test
    void shouldAddASecondGroupWithoutReplacingTheRosterOrTheFirstConnection() {
        var caller = gitLabCallerWithMirror("two-groups");
        var owner = caller.headers();
        var workspace =
                createGitLabTokenWorkspace("two-groups", "Two groups", "my-group", "glpat-test", caller.scmUser());
        long workspaceId = persistedId(workspace.getId());
        long first = Objects.requireNonNull(workspace.getMembershipConnectionId());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(
                        "GITLAB",
                        "second-token",
                        null,
                        "another",
                        43L,
                        DEFAULT_INSTANCE,
                        RepositorySelection.ALL,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.connection.id")
                .isNumber();

        var unchanged = workspaceRepository.findById(workspaceId).orElseThrow();
        assertThat(unchanged.getMembershipConnectionId()).isEqualTo(first);
        assertThat(unchanged.getAccountLogin()).isEqualTo("my-group");
        assertThat(connectionRepository.findByWorkspaceId(workspaceId))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.getState()).isEqualTo(ConnectionState.ACTIVE))
                .extracting(Connection::getRoot)
                .containsExactlyInAnyOrder(
                        new Connection.Root(42L, AccountType.ORG, "my-group", null),
                        new Connection.Root(43L, AccountType.ORG, "another", null));
    }

    @Test
    void shouldRefuseToReconnectAnActiveGitLabConnection() {
        Consumer<HttpHeaders> owner = gitLabCaller("connector");
        startWithGroup(owner, "gitlab-connect", null).expectStatus().isCreated().expectBody(Void.class);
        Workspace workspace = stored("gitlab-connect");

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ReconnectGitLabRequestDTO.reconnect(
                        "glpat-test",
                        persistedId(connectionRepository
                                .findByWorkspaceId(workspace.getId())
                                .getFirst()
                                .getId())))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .extracting(Connection::getConfig)
                .isInstanceOfSatisfying(
                        GitLabConfig.class,
                        config -> assertThat(config.serverUrl()).isEqualTo(DEFAULT_INSTANCE));
    }

    @Test
    void shouldReconnectTheSameGitLabGroupWhileItsPreviousWebhookCleanupIsPending() {
        var caller = gitLabCallerWithMirror("reconnector");
        Workspace workspace =
                createWorkspace("reconnect-gitlab", "Reconnect GitLab", "my-group", AccountType.ORG, caller.scmUser());
        var previousConfig = new GitLabConfig(DEFAULT_INSTANCE, 42L, null);
        Connection previous = new Connection(workspace.getId(), IntegrationKind.GITLAB, previousConfig);

        ConnectionFixtures.confirmRoot(previous, new Connection.Root(42L, AccountType.ORG, "my-group", null));
        previous.setCredentials(new BearerToken("previous-test-token", null), credentialConverter);
        ConnectionFixtures.reachState(previous, ConnectionState.ACTIVE);
        Connection saved = connectionRepository.saveAndFlush(previous);
        long previousId = persistedId(saved.getId());
        // A pending removal cannot lend its hook ID to the reconnect, which registers a fresh hook when it starts.
        var hooks = new ConcurrentHashMap<Long, WebhookInfo>();
        String oldRoute = publicApiUrls
                .originUri(GitLabWebhookSignatureVerifier.PATH_PREFIX + "{id}/key/route", previousId)
                .toString();
        // A 1.0 registration records the fingerprint of the hook URL that GitLab reports as the hook's ownership.
        String ownership = ProviderResource.fingerprint(oldRoute);
        ConnectionWebhookFixtures.store(
                transactions,
                connectionRepository,
                connectionWebhooks,
                persistedId(workspace.getId()),
                previousId,
                ConnectionWebhookFixtures.groupHook(99L, ownership));
        hooks.put(99L, new WebhookInfo(99L, oldRoute));
        var nextHook = new AtomicLong(100);
        doAnswer(call -> List.copyOf(hooks.values()))
                .when(webhookProvider)
                .listGroupWebhooks(workspace.getId(), previousId, 42L);
        doAnswer(call -> List.copyOf(hooks.values()))
                .when(webhookProvider)
                .listGroupWebhooksWithCredentials(DEFAULT_INSTANCE, "previous-test-token", 42L);
        doAnswer(call -> {
                    WebhookConfig config = call.getArgument(3);
                    var fresh = new WebhookInfo(nextHook.getAndIncrement(), config.url());
                    hooks.put(fresh.id(), fresh);
                    return fresh;
                })
                .when(webhookProvider)
                .registerGroupWebhook(eq(workspace.getId()), eq(previousId), eq(42L), any(WebhookConfig.class));
        // The pending-cleanup scenario needs an unconfirmed deletion, rather than the double's default success.
        doAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    throw new IllegalStateException("GitLab webhook removal is unconfirmed");
                })
                .when(webhookProvider)
                .deregisterGroupWebhookWithCredentials(
                        eq(DEFAULT_INSTANCE), eq("previous-test-token"), eq(42L), eq(99L), any());
        connectedProjects.save(ConnectedProjectFixtures.connected(
                workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), "my-group/test-project", 12L));
        long generation =
                connectionRepository.findById(previousId).orElseThrow().getLifecycleGeneration();
        webTestClient
                .delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), previousId)
                .headers(caller.headers())
                .header(HttpHeaders.IF_MATCH, EntityTagPrecondition.format(Long.toString(generation)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        Connection disconnected = connectionRepository.findById(previousId).orElseThrow();
        assertThat(disconnected.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(disconnected.getProviderResourceCleanupRequestedAt()).isNotNull();
        // A disconnect keeps the token for the removal of the webhook. No work of the connection gets it.
        assertThatThrownBy(() -> tokenOf(disconnected)).isInstanceOf(ConnectionEndedException.class);
        assertThat(connectedProjects.findAllByWorkspaceId(workspace.getId())).isEmpty();

        assertCredentialRefusal(
                webTestClient
                        .post()
                        .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                        .bodyValue(ReconnectGitLabRequestDTO.reconnect("fresh-test-token", previousId)),
                caller.accountId(),
                "WORKSPACE_TOKEN_CONNECTION");
        assertThat(connectionRepository.findById(previousId).orElseThrow().getState())
                .isEqualTo(ConnectionState.DISCONNECTED);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ReconnectGitLabRequestDTO.reconnect("fresh-test-token", previousId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.nextAction")
                .doesNotExist()
                .jsonPath("$.connection.id")
                .isEqualTo(previousId);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(connection -> {
                    assertThat(connection.getId()).isEqualTo(previousId);
                    assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
                    assertThat(connection.getProviderResourceCleanupRequestedAt())
                            .isNull();
                    assertThat(tokenOf(connection)).isEqualTo(new BearerToken("fresh-test-token", null));
                    assertThat(connection.getConfig()).isInstanceOfSatisfying(GitLabConfig.class, config -> {
                        assertThat(config.serverUrl()).isEqualTo(DEFAULT_INSTANCE);
                        assertThat(config.gitlabGroupId()).isEqualTo(42L);
                    });
                });
        assertThat(connectionWebhooks
                        .find(persistedId(workspace.getId()), previousId)
                        .hooks())
                .singleElement()
                .satisfies(hook -> {
                    assertThat(hook.nativeId()).isNotEqualTo("99");
                    assertThat(hooks).containsKey(Long.valueOf(hook.nativeId()));
                    assertThat(hook.ownershipHash()).isNotBlank();
                });
        assertThat(operationOwners
                        .readForConnection(workspace.getId(), previousId, PageRequest.of(0, 25))
                        .getContent())
                .anySatisfy(row -> assertThat(row.resourceId()).isEqualTo("99"));
    }

    @Test
    void shouldLeaveGitLabDisconnectedWhenTheProviderRefusesTheFreshToken() {
        var caller = gitLabCallerWithMirror("reconnect-token-refused");
        Workspace workspace = createWorkspace(
                "reconnect-token-refused", "Reconnect token refused", "my-group", AccountType.ORG, caller.scmUser());
        Connection previous = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long id = persistedId(connectionRepository.saveAndFlush(previous).getId());
        doReturn(new Answer.Refused("We could not verify the GitLab group."))
                .when(fixtureGitLabGroups)
                .check(any());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ReconnectGitLabRequestDTO.reconnect("refused-test-token", id))
                .exchange()
                .expectStatus()
                .isEqualTo(422);

        Connection unchanged = connectionRepository.findById(id).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(unchanged.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldKeepTheCurrentGitHubConnectionWhenGitLabReconnectIsRequested() {
        var caller = gitLabCallerWithMirror("reconnect-other-scm");
        Workspace workspace = createWorkspace(
                "reconnect-other-scm", "Reconnect other SCM", "my-group", AccountType.ORG, caller.scmUser());
        Connection previous = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long id = persistedId(connectionRepository.saveAndFlush(previous).getId());
        Connection github =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(12345L, null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        long githubId = persistedId(connectionRepository.saveAndFlush(github).getId());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ReconnectGitLabRequestDTO.reconnect("fresh-test-token", id))
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(connectionRepository.findById(id).orElseThrow().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connectionRepository.findById(githubId).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void shouldKeepGitLabDisconnectedWhenTheTokenIsMissingOrBlank(@Nullable String token) {
        var caller = gitLabCallerWithMirror("reconnect-token-missing");
        Workspace workspace = createWorkspace(
                "reconnect-token-missing", "Reconnect token missing", "my-group", AccountType.ORG, caller.scmUser());
        Connection previous = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long id = persistedId(connectionRepository.saveAndFlush(previous).getId());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        token == null
                                ? Map.of("kind", "GITLAB", "connectionId", 1)
                                : Map.of("kind", "GITLAB", "connectionId", 1, "accessToken", token))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.accessToken")
                .value(messages -> assertThat(messages)
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .contains("Enter a GitLab access token."));

        Connection unchanged = connectionRepository.findById(id).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(unchanged.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldStoreTheConfirmedGroupWithItsServerAndItsToken() {
        Consumer<HttpHeaders> auth =
                gitLabCaller("conversation", gitLabInstance("https://gitlab.com"), gitLabInstance(DEFAULT_INSTANCE));
        Workspace workspace = startWorkspace(auth, "gitlab-space");

        String answer = connectGroup(
                        auth, "gitlab-space", group("glpat-test-token-12345", null, "HTTPS://GitLab.LRZ.de:443"))
                .expectStatus()
                .isCreated()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(answer).isNotNull().doesNotContain("glpat-test-token-12345");
        Connection source = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        assertThat(source.getConfig()).isEqualTo(new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        assertThat(tokenOf(source)).isEqualTo(new BearerToken("glpat-test-token-12345", null));
        // A request that names no selection follows every project of the group.
        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isEqualTo(RepositorySelection.ALL);
        assertThat(connectedProjects.findAllByWorkspaceId(workspace.getId())).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT actor_account_id FROM connection_audit WHERE workspace_id = ?"
                                + " AND event_type = 'PAT_PROVISIONED' AND actor_kind = 'USER'",
                        Long.class,
                        workspace.getId()))
                .containsExactly(ownerOf(workspace));
    }

    /** Only an admin's choice lets the people of a group join, so the first connection makes nobody a member. */
    @Test
    void shouldNameNoSourceOfMembersWhenTheOwnerConnectsTheFirstGroup() {
        startWithGroup(gitLabCaller("first-group"), "gitlab-first-group", null)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(stored("gitlab-first-group").getMembershipConnectionId()).isNull();
    }

    /** Hephaestus renews the token, and GitLab then ends it for every other holder. */
    @Test
    void shouldRefuseATokenThatAnotherWorkspaceUsesWithoutNamingThatWorkspace() {
        var owner = gitLabCallerWithMirror("token-owner");
        Workspace holder =
                createWorkspace("token-holder", "Token holder", "holder-group", AccountType.ORG, owner.scmUser());
        connection(holder, "used-test-token", ConnectionState.ACTIVE);
        var caller = gitLabCallerWithMirror("second-owner");

        String refusal = "Another connection already uses this token. Create a separate token for this connection, then"
                + " enter that one.";
        startWorkspace(caller.headers(), "same-token");
        connectGroup(caller.headers(), "same-token", group("used-test-token", null, "HTTPS://GitLab.LRZ.de:443"))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(refusal);
        assertThat(connectionsOf("same-token")).isEmpty();

        Workspace returning =
                createWorkspace("same-token-again", "Same token again", "my-group", AccountType.ORG, caller.scmUser());
        Connection ended = connection(returning, "former-test-token", ConnectionState.DISCONNECTED);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", returning.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ReconnectGitLabRequestDTO.reconnect("used-test-token", persistedId(ended.getId())))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(refusal);
        assertThat(connectionRepository.findById(persistedId(ended.getId())).orElseThrow())
                .returns(ConnectionState.DISCONNECTED, Connection::getState)
                .returns(ended.getCredentialsGeneration(), Connection::getCredentialsGeneration);
    }

    private Connection connection(Workspace workspace, String token, ConnectionState state) {
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        connection.setCredentials(new BearerToken(token, null), credentialConverter);
        ConnectionFixtures.reachState(connection, state);
        return connectionRepository.saveAndFlush(connection);
    }

    @Test
    void shouldRefuseAServerUrlWithoutHttps() {
        Consumer<HttpHeaders> auth = gitLabCaller("admin");
        startWorkspace(auth, "gitlab-http");

        ProblemDetail problem = connectGroup(
                        auth, "gitlab-http", group("glpat-test-token", null, "http://insecure.example.com"))
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(problem).getProperties())
                .extractingByKey("errors")
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsKey("serverUrl");
        assertThat(connectionsOf("gitlab-http")).isEmpty();
    }

    @Test
    void shouldKeepNoWorkspaceWhenItsPracticesCannotBeInstalledAndCreateItOnTheNextTry() {
        Consumer<HttpHeaders> caller = gitLabCaller("catalog-failure");
        databaseTestUtils.withFailingCatalogCopy(() -> post(caller, "gitlab-catalog")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class));

        assertThat(workspaceRepository.findByWorkspaceSlug("gitlab-catalog")).isEmpty();

        Workspace workspace = startWorkspace(caller, "gitlab-catalog");
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT v.created_by_account_id FROM practice p"
                                + " JOIN practice_version v ON v.id = p.current_version_id WHERE p.workspace_id = ?",
                        Long.class,
                        workspace.getId()))
                .as("the practices are there, and the caller created them")
                .singleElement()
                .isEqualTo(accountRepository.findAll().stream()
                        .filter(account -> "catalog-failure".equals(account.getDisplayName()))
                        .map(Account::getId)
                        .findFirst()
                        .orElseThrow());
    }

    @Test
    void shouldConnectTheFirstGroupForACallerWhoIsLinkedButNotYetSynced() {
        Account account = accountRepository.save(new Account("first-admin"));
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(persistedId(gitLabInstance(DEFAULT_INSTANCE).getId()));
        link.setProviderUserKey("71234");
        identityRepository.save(link);

        startWithGroup(
                        headers -> headers.setBearerAuth("mock-jwt-sub-" + persistedId(account.getId())),
                        "gitlab-first",
                        null)
                .expectStatus()
                .isCreated();

        var workspace = workspaceRepository.findByWorkspaceSlug("gitlab-first").orElseThrow();
        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), persistedId(account.getId()))
                .orElseThrow();
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    @WithMentorUser
    void shouldListTheGitLabServerOfAConnectedWorkspace() {
        GitLabCaller caller = gitLabCallerWithMirror("conversation");

        startWithGroup(caller.headers(), "gitlab-ws", null)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        List<WorkspaceListItemDTO> workspaces = webTestClient
                .get()
                .uri("/workspaces")
                .headers(caller.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceListItemDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(workspaces).isNotNull();
        assertThat(workspaces)
                .flatExtracting(WorkspaceListItemDTO::sites)
                .extracting(site -> ((ProviderReference.Visible) site).origin().provider())
                .contains("GITLAB");
    }

    @Test
    @WithAdminUser
    void gitLabWorkspaceLifecycleSuspendAndPurgeWorkCorrectly() {
        ProviderUser owner = persistUser("lifecycle-owner");
        Workspace workspace = createGitLabTokenWorkspace(
                "gitlab-lifecycle", "Lifecycle Test", "lifecycle-group", "glpat-lifecycle-token", owner);
        ensureOwnerMembership(workspace);

        // Verify it's ACTIVE
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        // Suspend
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());
        Workspace suspended =
                workspaceRepository.findById(persistedId(workspace.getId())).orElseThrow();
        assertThat(suspended.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        // Resume
        workspaceLifecycleService.resumeWorkspace(workspace.getWorkspaceSlug());
        Workspace resumed =
                workspaceRepository.findById(persistedId(workspace.getId())).orElseThrow();
        assertThat(resumed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        // Purge
        purgeIdle(workspaceLifecycleService, workspace.getWorkspaceSlug());
        Workspace purged =
                workspaceRepository.findById(persistedId(workspace.getId())).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    @Test
    void shouldRefuseToListProjectsWithoutAGroupOrOnAPageBeforeTheFirst() {
        Consumer<HttpHeaders> caller = gitLabCaller("conversation");

        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, null))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects?cursor=0")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, "my-group"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, "my-group"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldNameTheUserOfAnAcceptedToken() {
        List<ClientRequest> sent = givenGitLabAnswers("", """
                {"id": 77, "username": "ada", "name": "Ada", "state": "active"}
                """);

        GitLabTokenValidationResponseDTO user = webTestClient
                .post()
                .uri("/workspaces/gitlab/token-validation")
                .headers(gitLabCaller("token-check"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(GitLabTokenValidationResponseDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(user).isEqualTo(new GitLabTokenValidationResponseDTO("ada", 77L));
        assertAsked(sent, "/api/v4/user", "/api/v4/personal_access_tokens/self");
    }

    @Test
    void shouldListTheGroupsOfTheTokenAndNameTheNextPage() {
        List<ClientRequest> sent = givenGitLabAnswers("2", """
                [{
                  "id": 42,
                  "name": "Team One",
                  "full_path": "course/team-one",
                  "avatar_url": null,
                  "web_url": "https://gitlab.lrz.de/groups/course/team-one",
                  "visibility": "private"
                }]
                """);

        CursorPageDTO<GitLabGroupDTO> page = webTestClient
                .post()
                .uri("/workspaces/gitlab/groups?search=team")
                .headers(gitLabCaller("group-list"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<CursorPageDTO<GitLabGroupDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(page)
                .isEqualTo(new CursorPageDTO<>(
                        List.of(new GitLabGroupDTO(
                                42L,
                                "Team One",
                                "course/team-one",
                                null,
                                "https://gitlab.lrz.de/groups/course/team-one",
                                "private")),
                        "2"));
        assertAsked(sent, "/api/v4/groups");
        assertThat(sent.getFirst().url().getQuery()).contains("&page=1&").contains("search=team");
    }

    @Test
    void shouldListTheProjectsInsideTheGroupOnTheLastPage() {
        List<ClientRequest> sent = givenGitLabAnswers("", """
                [{
                  "id": 5,
                  "name": "Exercise",
                  "path_with_namespace": "course/team-one/exercise",
                  "web_url": "https://gitlab.lrz.de/course/team-one/exercise"
                }, {
                  "id": 6,
                  "name": "Shared",
                  "path_with_namespace": "elsewhere/shared",
                  "web_url": "https://gitlab.lrz.de/elsewhere/shared"
                }]
                """);

        CursorPageDTO<GitLabProjectDTO> page = webTestClient
                .post()
                .uri("/workspaces/gitlab/projects?cursor=2")
                .headers(gitLabCaller("project-list"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO("glpat-test", null, "course/team-one"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<CursorPageDTO<GitLabProjectDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(page)
                .isEqualTo(new CursorPageDTO<>(
                        List.of(new GitLabProjectDTO(
                                5L,
                                "Exercise",
                                "course/team-one/exercise",
                                "https://gitlab.lrz.de/course/team-one/exercise")),
                        null));
        assertAsked(sent, "/api/v4/groups/course%2Fteam-one/projects");
        assertThat(sent.getFirst().url().getQuery()).contains("page=2");
    }

    /** Answers each setup request with {@code body}, and returns the requests that GitLab gets. */
    private List<ClientRequest> givenGitLabAnswers(String nextPage, String body) {
        List<ClientRequest> sent = new CopyOnWriteArrayList<>();
        setupAnswers.answerWith(request -> {
            sent.add(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header("X-Next-Page", nextPage)
                    .body(body)
                    .build());
        });
        return sent;
    }

    private static void assertAsked(List<ClientRequest> sent, String... paths) {
        assertThat(sent).extracting(request -> request.url().getRawPath()).containsExactly(paths);
        assertThat(sent).allSatisfy(request -> {
            assertThat(request.url()).hasScheme("https").hasHost("gitlab.lrz.de");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer glpat-test");
        });
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }

    private @Nullable BearerToken tokenOf(Connection connection) {
        return credentials
                .require(connection.getWorkspaceId(), connection.fencingToken(), ConnectionPurpose.WORK)
                .bearer();
    }
}
