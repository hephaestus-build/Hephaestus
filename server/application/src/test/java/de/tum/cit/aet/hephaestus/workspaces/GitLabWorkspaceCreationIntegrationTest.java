package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.RowTrigger;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationResponseDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@DisplayName("GitLab workspace creation integration")
@ResourceLock(value = "instance.public.address", mode = ResourceAccessMode.READ)
class GitLabWorkspaceCreationIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceCreationService workspaceCreation;

    @Autowired
    private SystemSecrets systemSecrets;

    @OwnSpy
    private GitLabTokenCheck fixtureGitLabGroups;

    @Autowired
    private GitLabSetupAnswers setupAnswers;

    /** Ends each name, address and token of a test, because the database admits each of them once. */
    private final String suffix = Unique.name("");

    private String own(String name) {
        return name + suffix;
    }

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
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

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
    private TransactionTemplate transactions;

    @Autowired
    private StoredCredentials credentials;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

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
            link.setProviderId(persistedId(gitlab.getId()));
            long nativeId = Unique.id();
            TestUserFactory.ensureUser(userRepository, login, nativeId, gitlab);
            link.setProviderUserKey(String.valueOf(nativeId));
            identityRepository.save(link);
        }
        String token = "mock-jwt-sub-" + persistedId(account.getId());
        return headers -> headers.setBearerAuth(token);
    }

    private record GitLabCaller(Consumer<HttpHeaders> headers, User scmUser) {}

    /** Adds the SCM mirror belonging to the caller's verified provider subject. */
    private GitLabCaller gitLabCallerWithMirror(String login) {
        Account account = accountRepository.save(new Account(login));
        IdentityProvider gitlab = gitLabInstance(DEFAULT_INSTANCE);
        long nativeId = Unique.id();
        User scmUser = TestUserFactory.ensureUser(userRepository, login, nativeId, gitlab);
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(persistedId(gitlab.getId()));
        link.setProviderUserKey(String.valueOf(nativeId));
        identityRepository.save(link);
        return new GitLabCaller(
                headers -> headers.setBearerAuth("mock-jwt-sub-" + persistedId(account.getId())), scmUser);
    }

    private IdentityProvider gitLabInstance(String serverUrl) {
        return IdentityProviderFixtures.provider(gitProviderRepository, IdentityProviderType.GITLAB, serverUrl);
    }

    private void configureGitLabLogin(String registrationId, String baseUrl) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.GITLAB);
        provider.setDisplayName("GitLab Example");
        provider.setBaseUrl(baseUrl);
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes("read_user");
        loginProviderRepository.save(provider);
    }

    private WebTestClient.ResponseSpec postGitLabWorkspace(
            Consumer<HttpHeaders> auth, String slug, @Nullable String serverUrl) {
        return webTestClient
                .post()
                .uri("/workspaces")
                .headers(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        slug,
                        slug,
                        own("my-group"),
                        null,
                        IntegrationKind.GITLAB,
                        own("glpat-test"),
                        serverUrl,
                        null,
                        null))
                .exchange();
    }

    @Test
    void shouldKeepNoWorkspaceWhenGitLabCannotConfirmTheGroupId() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("group-refused"));
        doReturn(new Answer.Refused("We could not verify the GitLab group."))
                .when(fixtureGitLabGroups)
                .check(any());

        postGitLabWorkspace(caller, own("gitlab-group-refused"), DEFAULT_INSTANCE)
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-group-refused")))
                .isEmpty();
    }

    /** The path went to another group after the person chose, and the new workspace follows every project of its group. */
    @Test
    void shouldFollowTheChosenGroupUnderItsPresentPathWhenItsOldPathBelongsToAnotherGroup() {
        doAnswer(call -> {
                    boolean byId = "42".equals(call.<Question>getArgument(0).accountId());
                    return new Answer.Confirmed(
                            new GitLabConfig(DEFAULT_INSTANCE, byId ? 42L : 99L, null),
                            new TokenCheck.Account(byId ? "renamed-group" : own("my-group"), AccountType.ORG),
                            List.of());
                })
                .when(fixtureGitLabGroups)
                .check(any());

        createFor(gitLabCaller(own("chosen-by-id")), own("gitlab-chosen-by-id"), IntegrationKind.GITLAB, 42L)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var workspace = workspaceRepository
                .findByWorkspaceSlug(own("gitlab-chosen-by-id"))
                .orElseThrow();
        assertThat(workspace.getAccountLogin()).isEqualTo("renamed-group");
        assertThat(connectionRepository.findByWorkspaceId(persistedId(workspace.getId())))
                .singleElement()
                .extracting(Connection::getConfig)
                .isEqualTo(new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
    }

    /** The group moved deeper after the person chose it, so only GitLab's answer has the long path. */
    @Test
    void shouldNameThePathAndNotTheSlugWhenTheGroupsPathIsTooLong() {
        doReturn(new Answer.Confirmed(
                        new GitLabConfig(DEFAULT_INSTANCE, 42L, null),
                        new TokenCheck.Account("deep/".repeat(24) + "x", AccountType.ORG),
                        List.of()))
                .when(fixtureGitLabGroups)
                .check(any());

        var problem = createFor(gitLabCaller(own("long-path")), own("gitlab-long-path"), IntegrationKind.GITLAB, 42L)
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(problem).getDetail())
                .isEqualTo("The path of this group or organization is longer than 120 characters."
                        + " Choose one with a shorter path.");
        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-long-path")))
                .isEmpty();
    }

    @Test
    void shouldRefuseAnAccountIdOfGitHubAndOneThatIsNotPositive() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("wrong-account-id"));

        createFor(caller, own("github-account-id"), IntegrationKind.GITHUB, 42L)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        createFor(caller, own("gitlab-account-id-zero"), IntegrationKind.GITLAB, 0L)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("github-account-id")))
                .isEmpty();
        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-account-id-zero")))
                .isEmpty();
    }

    private WebTestClient.ResponseSpec createFor(
            Consumer<HttpHeaders> auth, String slug, IntegrationKind kind, long accountId) {
        return webTestClient
                .post()
                .uri("/workspaces")
                .headers(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        slug, slug, own("my-group"), accountId, kind, own("glpat-test"), null, null, null))
                .exchange();
    }

    /** The connection comes after the workspace row, so its failure must take the row back with it. */
    @Test
    void shouldKeepNothingWhenTheConnectionFailsAndCreateTheSameWorkspaceNextTime() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("attach-failed"));
        // The connection reads its tool from the settings, after the workspace is stored.
        ConnectionConfig unusable = mock(ConnectionConfig.class);
        when(unusable.kind()).thenThrow(new InvalidInputException("The connection fails"));
        doReturn(new Answer.Confirmed(unusable, new TokenCheck.Account(own("my-group"), AccountType.ORG), List.of()))
                .when(fixtureGitLabGroups)
                .check(any());

        postGitLabWorkspace(caller, own("gitlab-attach-failed"), DEFAULT_INSTANCE)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-attach-failed")))
                .isEmpty();
        assertThat(countConnections()).isZero();

        doAnswer(GitLabWorkspaceCreationIntegrationTest::confirmedGroup)
                .when(fixtureGitLabGroups)
                .check(any());
        postGitLabWorkspace(caller, own("gitlab-attach-failed"), DEFAULT_INSTANCE)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-attach-failed")))
                .isPresent();
        assertThat(countConnections()).isEqualTo(1);
    }

    /** By the name of the test's own group, because the failed request leaves no workspace to ask for. */
    private long countConnections() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM connection WHERE display_name = ?", Long.class, own("my-group")));
    }

    @Test
    void shouldCreateNoWorkspaceForAnAccountThatIsErasedWhileGitLabAnswers() {
        doAnswer(call -> {
                    jdbc.update(
                            "UPDATE account SET status = 'DELETED', deleted_at = CURRENT_TIMESTAMP WHERE display_name = ?",
                            own("erased-meanwhile"));
                    return confirmedGroup(call);
                })
                .when(fixtureGitLabGroups)
                .check(any());

        postGitLabWorkspace(gitLabCaller(own("erased-meanwhile")), own("gitlab-erased-owner"), DEFAULT_INSTANCE)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-erased-owner")))
                .isEmpty();
    }

    @Test
    void shouldRejectPreflightServerUrlWithPathOrQueryBeforeResolvingTheInstance() {
        ProblemDetail problem = webTestClient
                .post()
                .uri("/workspaces/gitlab/token-validation")
                .headers(gitLabCaller(own("conversation")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(
                        own("glpat-test"), DEFAULT_INSTANCE + "/api?redirect=1", null))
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
        Consumer<HttpHeaders> linkedElsewhere = gitLabCaller(own("elsewhere"), gitLabInstance("https://gitlab.com"));

        postGitLabWorkspace(linkedElsewhere, own("gitlab-other-instance"), DEFAULT_INSTANCE)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-other-instance")))
                .isEmpty();
    }

    @Test
    void shouldRefuseAnUnknownInstanceAndOneWhereOnlyTheCallerCanSignIn() {
        String signIn = "https://" + own("gitlab") + ".example.com";
        configureGitLabLogin(own("gitlab-example"), signIn);
        Consumer<HttpHeaders> linkedThere =
                gitLabCaller(own("example"), gitLabInstance(signIn), gitLabInstance(DEFAULT_INSTANCE));

        for (String instance : List.of(signIn, "https://gitlab.attacker.example")) {
            postGitLabWorkspace(linkedThere, own("gitlab-example"), instance)
                    .expectStatus()
                    .isEqualTo(422)
                    .expectBody(Void.class);
        }

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-example")))
                .isEmpty();
    }

    @Test
    void shouldRefuseWhenTheCallerHasTwoIdentitiesOnTheDefaultInstance() {
        Consumer<HttpHeaders> linkedTwice = gitLabCaller(
                own("twice"), gitLabInstance(DEFAULT_INSTANCE), gitLabInstance("HTTPS://GitLab.LRZ.de:443"));

        postGitLabWorkspace(linkedTwice, own("gitlab-ambiguous"), DEFAULT_INSTANCE)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-ambiguous")))
                .isEmpty();
    }

    @Test
    void shouldRefuseToReconnectAnActiveGitLabConnection() {
        Consumer<HttpHeaders> owner = gitLabCaller(own("connector"));
        WorkspaceDTO workspace = Objects.requireNonNull(postGitLabWorkspace(owner, own("gitlab-connect"), null)
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.workspaceSlug())
                .headers(owner)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(ReconnectGitLabRequestDTO.KIND, own("glpat-test")))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.id()))
                .singleElement()
                .extracting(Connection::getConfig)
                .isInstanceOfSatisfying(
                        GitLabConfig.class,
                        config -> assertThat(config.serverUrl()).isEqualTo(DEFAULT_INSTANCE));
    }

    @Test
    void shouldReconnectTheSameGitLabGroupWhileItsPreviousWebhookCleanupIsPending() {
        var caller = gitLabCallerWithMirror(own("reconnector"));
        Workspace workspace = createWorkspace(
                "reconnect-gitlab", "Reconnect GitLab", own("my-group"), AccountType.ORG, caller.scmUser());
        var previousConfig = new GitLabConfig(DEFAULT_INSTANCE, 42L, null);
        Connection previous = new Connection(workspace.getId(), IntegrationKind.GITLAB, previousConfig);

        previous.setCredentials(new BearerToken(own("previous-test-token"), null), credentialConverter);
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
        doAnswer(call -> List.copyOf(hooks.values())).when(webhookProvider).listGroupWebhooks(workspace.getId(), 42L);
        doAnswer(call -> List.copyOf(hooks.values()))
                .when(webhookProvider)
                .listGroupWebhooksWithCredentials(DEFAULT_INSTANCE, own("previous-test-token"), 42L);
        doAnswer(call -> {
                    WebhookConfig config = call.getArgument(2);
                    var fresh = new WebhookInfo(nextHook.getAndIncrement(), config.url());
                    hooks.put(fresh.id(), fresh);
                    return fresh;
                })
                .when(webhookProvider)
                .registerGroupWebhook(eq(workspace.getId()), eq(42L), any(WebhookConfig.class));
        // The pending-cleanup scenario needs an unconfirmed deletion, rather than the double's default success.
        doAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    throw new IllegalStateException("GitLab webhook removal is unconfirmed");
                })
                .when(webhookProvider)
                .deregisterGroupWebhookWithCredentials(
                        eq(DEFAULT_INSTANCE), eq(own("previous-test-token")), eq(42L), eq(99L), any());
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNativeId(12L);
        monitor.setNameWithOwner(Unique.name("my-group/test-project"));
        repositoryToMonitorRepository.save(monitor);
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
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(ReconnectGitLabRequestDTO.KIND, own("fresh-test-token")))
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
                    assertThat(tokenOf(connection)).isEqualTo(new BearerToken(own("fresh-test-token"), null));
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
        var caller = gitLabCallerWithMirror(own("reconnect-token-refused"));
        Workspace workspace = createWorkspace(
                own("reconnect-token-refused"),
                "Reconnect token refused",
                own("my-group"),
                AccountType.ORG,
                caller.scmUser());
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
                .bodyValue(new ReconnectGitLabRequestDTO(ReconnectGitLabRequestDTO.KIND, own("refused-test-token")))
                .exchange()
                .expectStatus()
                .isEqualTo(422);

        Connection unchanged = connectionRepository.findById(id).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(unchanged.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldKeepTheCurrentGitHubConnectionWhenGitLabReconnectIsRequested() {
        var caller = gitLabCallerWithMirror(own("reconnect-other-scm"));
        Workspace workspace = createWorkspace(
                own("reconnect-other-scm"), "Reconnect other SCM", own("my-group"), AccountType.ORG, caller.scmUser());
        Connection previous = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long id = persistedId(connectionRepository.saveAndFlush(previous).getId());
        Connection github =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(Unique.id(), null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        long githubId = persistedId(connectionRepository.saveAndFlush(github).getId());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(ReconnectGitLabRequestDTO.KIND, own("fresh-test-token")))
                .exchange()
                .expectStatus()
                .isBadRequest();

        Connection unchanged = connectionRepository.findById(id).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(unchanged.getCredentialsEncrypted()).isNull();
        assertThat(connectionRepository.findById(githubId).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldKeepGitLabDisconnectedWhenTheTokenIsMissingOrBlank() {
        var caller = gitLabCallerWithMirror(own("reconnect-token-missing"));
        Workspace workspace = createWorkspace(
                own("reconnect-token-missing"),
                "Reconnect token missing",
                own("my-group"),
                AccountType.ORG,
                caller.scmUser());
        Connection previous = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(DEFAULT_INSTANCE, 42L, null));
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long id = persistedId(connectionRepository.saveAndFlush(previous).getId());

        for (Map<String, String> body : List.of(
                Map.of("kind", "GITLAB"),
                Map.of("kind", "GITLAB", "accessToken", ""),
                Map.of("kind", "GITLAB", "accessToken", "   "))) {
            webTestClient
                    .post()
                    .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                    .headers(caller.headers())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody()
                    .jsonPath("$.errors.accessToken")
                    .value(messages -> assertThat(messages)
                            .as("%s", body)
                            .asInstanceOf(InstanceOfAssertFactories.LIST)
                            .contains("Enter an access token to reconnect GitLab."));
        }

        Connection unchanged = connectionRepository.findById(id).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(unchanged.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldGiveTheVerifiedCallerAWorkspaceOfTheGroupThatGitLabConfirmed() {
        User namesake = persistUser("mentor");
        List<Boolean> transactionOpen = new ArrayList<>();
        doAnswer(call -> {
                    transactionOpen.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return confirmedGroup(call);
                })
                .when(fixtureGitLabGroups)
                .check(any());
        IdentityProvider instance = gitLabInstance(DEFAULT_INSTANCE);
        Consumer<HttpHeaders> auth = gitLabCaller(own("conversation"), gitLabInstance("https://gitlab.com"), instance);

        var request = new CreateWorkspaceRequestDTO(
                own("gitlab-space"),
                "My GitLab Workspace",
                "my-group/my-project",
                null,
                IntegrationKind.GITLAB,
                own("glpat-test-token-12345"),
                "HTTPS://GitLab.LRZ.de:443",
                null,
                null);

        String response = webTestClient
                .post()
                .uri("/workspaces")
                .headers(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(transactionOpen)
                .as("a transaction is open while GitLab answers")
                .containsExactly(false);
        assertThat(response).doesNotContain(own("glpat-test-token-12345"));
        WorkspaceDTO workspace = mapper.readValue(Objects.requireNonNull(response), WorkspaceDTO.class);
        assertThat(workspace.workspaceSlug()).isEqualTo(own("gitlab-space"));
        assertThat(workspace.kind()).isEqualTo("GITLAB");
        assertThat(workspace.providerType()).isEqualTo(IdentityProviderType.GITLAB);
        assertThat(workspace.serverUrl()).isEqualTo(DEFAULT_INSTANCE);
        assertThat(workspace.status()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        Workspace persisted = workspaceRepository.findById(workspace.id()).orElseThrow();
        assertThat(persisted.getAccountLogin()).isEqualTo("my-group/my-project");
        Connection source = connectionRepository
                .findActive(workspace.id(), IntegrationKind.GITLAB)
                .orElseThrow();
        assertThat(source.getConfig())
                .isInstanceOfSatisfying(
                        GitLabConfig.class,
                        config -> assertThat(config.gitlabGroupId()).isEqualTo(42L));
        assertThat(tokenOf(source)).isEqualTo(new BearerToken(own("glpat-test-token-12345"), null));
        // A request that names no selection follows every project of the group.
        assertThat(persisted.getRepositorySelection()).isEqualTo(RepositorySelection.ALL);
        User instanceActor = userRepository
                .findByLoginAndProviderId(own("conversation"), persistedId(instance.getId()))
                .orElseThrow();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.id(), accountId(instanceActor)))
                .hasValueSatisfying(
                        membership -> assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER));
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.id(), accountId(namesake)))
                .as("a user of the mirror who sent nothing")
                .isEmpty();
        assertThat(webTestClient
                        .get()
                        .uri("/workspaces")
                        .headers(auth)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(WorkspaceListItemDTO.class)
                        .returnResult()
                        .getResponseBody())
                .as("the caller's list")
                .singleElement()
                .extracting(WorkspaceListItemDTO::providerType)
                .isEqualTo(IdentityProviderType.GITLAB);
    }

    /** Hephaestus renews the token, and GitLab then ends it for every other holder. */
    @Test
    void shouldRefuseATokenThatAnotherWorkspaceUsesWithoutNamingThatWorkspace() {
        var owner = gitLabCallerWithMirror(own("token-owner"));
        Workspace holder =
                createWorkspace("token-holder", "Token holder", "holder-group", AccountType.ORG, owner.scmUser());
        connection(holder, own("used-test-token"), ConnectionState.ACTIVE);
        var caller = gitLabCallerWithMirror(own("second-owner"));

        String refusal = "Another workspace already uses this token. Create a separate token for this workspace, then"
                + " enter that one.";
        webTestClient
                .post()
                .uri("/workspaces")
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        own("same-token"),
                        "Same token",
                        own("my-group"),
                        null,
                        IntegrationKind.GITLAB,
                        own("used-test-token"),
                        "HTTPS://GitLab.LRZ.de:443",
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(refusal);
        assertThat(workspaceRepository.findByWorkspaceSlug(own("same-token"))).isEmpty();

        Workspace returning = createWorkspace(
                "same-token-again", "Same token again", own("my-group"), AccountType.ORG, caller.scmUser());
        Connection ended = connection(returning, own("former-test-token"), ConnectionState.DISCONNECTED);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", returning.getWorkspaceSlug())
                .headers(caller.headers())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ReconnectGitLabRequestDTO(ReconnectGitLabRequestDTO.KIND, own("used-test-token")))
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
    void shouldNameTheFieldOfARequestWithoutATokenOrWithAnAddressWithoutTls() {
        Consumer<HttpHeaders> auth = gitLabCaller(own("admin"));
        Map<String, String> request = Map.of(
                "workspaceSlug",
                own("gitlab-refused"),
                "displayName",
                "Refused",
                "accountLogin",
                own("my-group"),
                "kind",
                "GITLAB");
        Map<String, String> withoutTls = new HashMap<>(request);
        withoutTls.put("accessToken", own("glpat-test-token"));
        withoutTls.put("serverUrl", "http://insecure.example.com");

        Map.of("accessToken", request, "serverUrl", withoutTls).forEach((field, body) -> {
            ProblemDetail problem = Objects.requireNonNull(webTestClient
                    .post()
                    .uri("/workspaces")
                    .headers(auth)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(ProblemDetail.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(problem.getTitle()).as(field).isEqualTo("Validation failed");
            assertThat(Objects.requireNonNull(problem.getProperties()).get("errors"))
                    .as(field)
                    .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                    .containsOnlyKeys(field);
        });
        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-refused")))
                .isEmpty();
    }

    @Test
    void shouldKeepNoWorkspaceWhenItsPracticesCannotBeInstalledAndCreateItOnTheNextTry() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("catalog-failure"));
        try (var _ = RowTrigger.refusingPracticesOf(own("my-group"))) {
            var problem = Objects.requireNonNull(postGitLabWorkspace(caller, own("gitlab-catalog"), DEFAULT_INSTANCE)
                    .expectStatus()
                    .isEqualTo(500)
                    .expectBody(ProblemDetail.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(problem.getTitle()).isEqualTo("Internal server error");
            assertThat(problem.getDetail())
                    .isEqualTo("We could not finish that. Try again. If it keeps failing, contact your instance"
                            + " operator.");
        }

        assertThat(workspaceRepository.findByWorkspaceSlug(own("gitlab-catalog")))
                .isEmpty();
        assertThat(countConnections()).isZero();

        postGitLabWorkspace(caller, own("gitlab-catalog"), DEFAULT_INSTANCE)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var workspace =
                workspaceRepository.findByWorkspaceSlug(own("gitlab-catalog")).orElseThrow();
        assertThat(workspace.getPracticeCatalogInstalledAt()).isNotNull();
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT v.created_by_account_id FROM practice p"
                                + " JOIN practice_version v ON v.id = p.current_version_id WHERE p.workspace_id = ?",
                        Long.class,
                        workspace.getId()))
                .as("the practices are there, and the caller created them")
                .singleElement()
                .isEqualTo(accountRepository.findAll().stream()
                        .filter(account -> own("catalog-failure").equals(account.getDisplayName()))
                        .map(Account::getId)
                        .findFirst()
                        .orElseThrow());
    }

    @Test
    void shouldCreateTheFirstWorkspaceForACallerWhoIsLinkedButNotYetSynced() {
        Account account = accountRepository.save(new Account(own("first-admin")));
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(persistedId(gitLabInstance(DEFAULT_INSTANCE).getId()));
        link.setProviderUserKey(Long.toString(Unique.id()));
        identityRepository.save(link);

        // Only the fields that a request must have, so the workspace is on the default instance.
        WorkspaceDTO created = webTestClient
                .post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + persistedId(account.getId())))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "workspaceSlug", own("gitlab-first"),
                        "displayName", "Default GitLab",
                        "accountLogin", own("my-group"),
                        "kind", "GITLAB",
                        "accessToken", own("glpat-test")))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(created).serverUrl()).isEqualTo(DEFAULT_INSTANCE);

        var workspace =
                workspaceRepository.findByWorkspaceSlug(own("gitlab-first")).orElseThrow();
        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), persistedId(account.getId()))
                .orElseThrow();
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    @WithAdminUser
    void gitLabWorkspaceLifecycleSuspendAndPurgeWorkCorrectly() {
        User owner = persistUser("lifecycle-owner");
        Workspace workspace = createPatWorkspace(
                new CreateWorkspaceRequestDTO(
                        own("gitlab-lifecycle"),
                        "Lifecycle Test",
                        own("lifecycle-group"),
                        null,
                        IntegrationKind.GITLAB,
                        own("glpat-lifecycle-token"),
                        null,
                        null,
                        null),
                owner);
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
        workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());
        Workspace purged =
                workspaceRepository.findById(persistedId(workspace.getId())).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    private CreateWorkspaceRequestDTO selecting(
            String slug,
            IntegrationKind kind,
            @Nullable RepositorySelection selection,
            @Nullable List<Long> projectIds) {
        return new CreateWorkspaceRequestDTO(
                slug, slug, own("my-group"), null, kind, own("glpat-test"), null, selection, projectIds);
    }

    @Test
    void shouldRefuseAContradictoryProjectSelectionBeforeAskingGitLab() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("conversation"));
        List<CreateWorkspaceRequestDTO> contradictory = List.of(
                selecting(own("selection-all-ids"), IntegrationKind.GITLAB, RepositorySelection.ALL, List.of(5L)),
                selecting(own("selection-ids-only"), IntegrationKind.GITLAB, null, List.of(5L)),
                selecting(own("selection-missing"), IntegrationKind.GITLAB, RepositorySelection.SELECTED, null),
                selecting(own("selection-empty"), IntegrationKind.GITLAB, RepositorySelection.SELECTED, List.of()),
                selecting(own("selection-zero"), IntegrationKind.GITLAB, RepositorySelection.SELECTED, List.of(0L)),
                selecting(
                        own("selection-negative"), IntegrationKind.GITLAB, RepositorySelection.SELECTED, List.of(-3L)),
                selecting(own("selection-github"), IntegrationKind.GITHUB, RepositorySelection.SELECTED, List.of(5L)));

        for (CreateWorkspaceRequestDTO request : contradictory) {
            webTestClient
                    .post()
                    .uri("/workspaces")
                    .headers(caller)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(request)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);

            assertThat(workspaceRepository.findByWorkspaceSlug(Objects.requireNonNull(request.workspaceSlug())))
                    .isEmpty();
        }
    }

    @Test
    void shouldApplyTheSelectionRuleToInProcessCallersToo() {
        persistUser("in-process-owner");
        var request = new CreateWorkspaceRequestDTO(
                own("selection-in-process"),
                "In process",
                own("my-group"),
                null,
                IntegrationKind.GITLAB,
                own("glpat-test"),
                null,
                RepositorySelection.ALL,
                List.of(5L));

        assertThatThrownBy(() -> workspaceCreation.create(request, false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(workspaceRepository.findByWorkspaceSlug(own("selection-in-process")))
                .isEmpty();
    }

    @Test
    void shouldRefuseToListProjectsWithoutAGroupOrOnAPageBeforeTheFirst() {
        Consumer<HttpHeaders> caller = gitLabCaller(own("conversation"));

        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, null))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects?cursor=0")
                .headers(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, own("my-group")))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/gitlab/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, own("my-group")))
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
                .headers(gitLabCaller(own("token-check")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, null))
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
                .headers(gitLabCaller(own("group-list")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, null))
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
                .headers(gitLabCaller(own("project-list")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new GitLabTokenValidationRequestDTO(own("glpat-test"), null, "course/team-one"))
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

    private void assertAsked(List<ClientRequest> sent, String... paths) {
        assertThat(sent).extracting(request -> request.url().getRawPath()).containsExactly(paths);
        assertThat(sent).allSatisfy(request -> {
            assertThat(request.url()).hasScheme("https").hasHost("gitlab.lrz.de");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + own("glpat-test"));
        });
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }

    private @Nullable BearerToken tokenOf(Connection connection) {
        return credentials
                .require(connection.getWorkspaceId(), connection.fencingToken(), ConnectionPurpose.WORK)
                .token();
    }
}
