package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class WorkspaceBootstrapTransactionsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext context;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ConnectWorkspace connect;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence identities;

    @Autowired
    private PeopleRegistry people;

    @Test
    void shouldReadProviderIdentityOutsideTransactionsThenCommitTheWorkspaceAndItsCredentialTogether() {
        String group = "bootstrap-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var calls = new AtomicInteger();
        var service = service(group, nativeId, connect, calls);
        service.bootstrapDefaultGitLabPatWorkspace();
        var workspace = workspaces.findAllByAccountLoginIgnoreCase(group).stream()
                .findFirst()
                .orElseThrow();
        var config = (GitLabConfig) connections
                .findActiveConfig(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        assertThat(config.gitlabGroupId()).isEqualTo(42L);
        assertThat(connections
                        .findActiveBearerToken(workspace.getId(), IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("bootstrap-token");
        assertThat(jdbc.queryForObject(
                        "select count(*) from \"user\" where native_id = ? and login = ?", Long.class, nativeId, group))
                .isEqualTo(1L);
        assertThat(calls).hasValue(2);
        service.bootstrapDefaultGitLabPatWorkspace();
        assertThat(calls).hasValue(2);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group))
                .extracting(w -> w.getId())
                .containsExactly(workspace.getId());
    }

    @Test
    void shouldRollBackPreparedUserAndWorkspaceWhenTheConnectionWriteFails() {
        String group = "rollback-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var refused = mock(ConnectWorkspace.class);
        doThrow(new IllegalStateException("write refused"))
                .when(refused)
                .withToken(anyLong(), any(), any(), any(), any(), any());
        var service = service(group, nativeId, refused, new AtomicInteger());
        assertThatThrownBy(service::bootstrapDefaultGitLabPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("write refused");
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "select count(*) from \"user\" where native_id = ? and login = ?", Long.class, nativeId, group))
                .isZero();
    }

    @Test
    void shouldCreateTheDefaultWorkspaceWithThePracticesOnTheNextStartAfterAFailedCopy() {
        String group = "practices-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var service = service(group, nativeId, connect, new AtomicInteger());

        databaseTestUtils.withFailingCatalogCopy(() -> assertThatThrownBy(service::bootstrapDefaultGitLabPatWorkspace)
                .isInstanceOf(InvalidInputException.class));
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();

        service.bootstrapDefaultGitLabPatWorkspace();
        var workspace = workspaces.findAllByAccountLoginIgnoreCase(group).stream()
                .findFirst()
                .orElseThrow();
        assertThat(jdbc.queryForObject(
                        "select count(*) from practice where workspace_id = ? and state = 'ACTIVE'",
                        Long.class,
                        workspace.getId()))
                .isPositive();
    }

    @Test
    void shouldRefuseAnAmbientBootstrapTransactionBeforeProviderIo() {
        String group = "ambient-" + UUID.randomUUID();
        var calls = new AtomicInteger();
        var service = service(group, 123L, connect, calls);
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> assertThatThrownBy(service::bootstrapDefaultGitLabPatWorkspace)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("cannot hold a transaction"));
        assertThat(calls).hasValue(0);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).isEmpty();
    }

    @Test
    void shouldRefuseAnErasedPatOwnerBeforeAnyLoginIsFreed() {
        databaseTestUtils.cleanDatabase();
        long providerId = gitHubProviderId();
        String reportedLogin = "held-" + UUID.randomUUID();
        long holderId = insertUser(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE), reportedLogin);
        long erasedNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        databaseTestUtils.erase(providerId, Long.toString(erasedNativeId), null);
        String configured = "pat-" + UUID.randomUUID();
        var service = gitHubService(configured, context.getBean(ErasedScmPeople.class), erasedNativeId, reportedLogin);

        assertThatThrownBy(service::bootstrapDefaultPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        assertThat(jdbc.queryForObject("SELECT login FROM \"user\" WHERE id=?", String.class, holderId))
                .as("no login was freed for the erased owner")
                .isEqualTo(reportedLogin);
        assertThat(userRows(erasedNativeId)).isZero();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(configured)).isEmpty();
    }

    @Test
    void shouldReReadThePatOwnerByNativeIdWhenTheDatabaseRewroteItsLogin() {
        databaseTestUtils.cleanDatabase();
        long providerId = gitHubProviderId();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // The erasure commits after the bootstrap's own check: the upsert's trigger stores the tombstone, not the
        // login.
        databaseTestUtils.erase(providerId, Long.toString(nativeId), null);
        String configured = "pat-" + UUID.randomUUID();
        var service = gitHubService(configured, mock(ErasedScmPeople.class), nativeId, "reported-" + UUID.randomUUID());

        assertThatThrownBy(service::bootstrapDefaultPatWorkspace)
                .as("the owner row is found by its native ID, and the erased person takes no account")
                .isInstanceOf(HumanAccountRefusedException.class);

        assertThat(userRows(nativeId)).as("the bootstrap rolled back whole").isZero();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(configured)).isEmpty();
    }

    @Test
    void shouldHoldNoOwnerWhileTheGitHubBootstrapWaitsForAnErasure() throws Exception {
        databaseTestUtils.cleanDatabase();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        String login = "pat-" + UUID.randomUUID();
        var service = gitHubService(login, context.getBean(ErasedScmPeople.class), nativeId, login);

        assertOwnerFreeWhileWaiting(
                new PersonIdentity(gitHubProviderId(), Long.toString(nativeId), null),
                service::bootstrapDefaultPatWorkspace);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).hasSize(1);
    }

    @Test
    void shouldCreateNoWorkspaceWhenTheErasureThatTheBootstrapWaitedForErasedTheOwner() {
        databaseTestUtils.cleanDatabase();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long providerId = gitHubProviderId();
        String login = "pat-" + UUID.randomUUID();
        var service = gitHubService(login, context.getBean(ErasedScmPeople.class), nativeId, login);

        assertThatThrownBy(() -> assertOwnerFreeWhileWaiting(
                        new PersonIdentity(providerId, Long.toString(nativeId), null),
                        service::bootstrapDefaultPatWorkspace,
                        () -> databaseTestUtils.erase(providerId, Long.toString(nativeId), null)))
                .hasCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
    }

    @Test
    void shouldHoldNoOwnerWhileTheGitLabBootstrapWaitsForAnErasure() throws Exception {
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        String group = "waits-" + UUID.randomUUID();
        long providerId = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> context.getBean(IdentityProviderLookup.Registration.class)
                        .registerIdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
        var service = service(group, nativeId, connect, new AtomicInteger());

        assertOwnerFreeWhileWaiting(
                new PersonIdentity(providerId, Long.toString(nativeId), null),
                service::bootstrapDefaultGitLabPatWorkspace);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(group)).hasSize(1);
    }

    /**
     * Runs {@code bootstrap} while this thread holds the copy fence as an erasure does, and takes the owner's identity
     * key and account row once the bootstrap waits. A bootstrap that holds either one closes a deadlock.
     */
    private void assertOwnerFreeWhileWaiting(PersonIdentity owner, Runnable bootstrap) throws Exception {
        assertOwnerFreeWhileWaiting(owner, bootstrap, () -> {});
    }

    /** {@code erasure} runs in the transaction that holds the fence, before it commits. */
    private void assertOwnerFreeWhileWaiting(PersonIdentity owner, Runnable bootstrap, Runnable erasure)
            throws Exception {
        long account = people.ensureHuman(owner, "Bootstrap owner").requireAccountId();
        var thread = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                copies.holdForErasure();
                int backend = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                Future<?> started = thread.submit(bootstrap);
                awaitASessionBlockedBy(backend, started);
                identities.holdForErasure(List.of(owner));
                assertThat(jdbc.queryForList(
                                "SELECT id FROM account WHERE id = ? FOR UPDATE NOWAIT", Long.class, account))
                        .containsExactly(account);
                erasure.run();
                return started;
            }));
            waiting.get(30, TimeUnit.SECONDS);
        } finally {
            thread.shutdownNow();
        }
    }

    /** Reads pg_locks: pg_stat_activity would keep its first list of sessions until this transaction ends. */
    private void awaitASessionBlockedBy(int backend, Future<?> contender) {
        await().atMost(Duration.ofSeconds(30)).pollInSameThread().until(() -> {
            assertThat(contender.isDone())
                    .as("the bootstrap must wait for the erasure")
                    .isFalse();
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND locktype = 'advisory'"
                            + " AND ? = ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    backend));
        });
    }

    private long gitHubProviderId() {
        return Objects.requireNonNull(IdentityProviderFixtures.gitHub(providers).getId());
    }

    private long insertUser(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                gitHubProviderId(),
                login));
    }

    private long userRows(long nativeId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM \"user\" WHERE native_id=? AND provider_id=?",
                Long.class,
                nativeId,
                gitHubProviderId()));
    }

    /** The GitHub PAT bootstrap for {@code login}; GitHub answers {@code /users/{login}} from this test. */
    private WorkspaceProvisioningService gitHubService(
            String login, ErasedScmPeople erasure, long reportedNativeId, String reportedLogin) {
        var github = WebClient.builder().exchangeFunction(request -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(request.url().getPath()).isEqualTo("/users/" + login);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("{\"id\":" + reportedNativeId + ",\"login\":\"" + reportedLogin
                            + "\",\"name\":\"Pat Owner\",\"avatar_url\":\"https://avatars.example.com/p\","
                            + "\"html_url\":\"https://github.com/" + reportedLogin + "\"}")
                    .build());
        });
        var settings = new WorkspaceProperties(
                true,
                new WorkspaceProperties.DefaultProperties(login, "pat-token", List.of()),
                false,
                null,
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        return new WorkspaceProvisioningService(
                settings,
                context.getBean(WorkspaceRoots.class),
                context.getBean(WorkspaceLookup.class),
                context.getBean(RepositoryMonitorCommands.class),
                context.getBean(WorkspaceService.class),
                context.getBean(WorkspaceSlugService.class),
                context.getBean(UserRepository.class),
                erasure,
                context.getBean(IdentityProviderLookup.class),
                context.getBean(IdentityProviderLookup.Registration.class),
                copies,
                context.getBean(WorkspaceMemberships.class),
                context.getBean(MembershipService.class),
                List.of(new UnaskedSource(IntegrationKind.GITHUB, "https://github.com", connect, () -> {})),
                context.getBean(SourceConnections.class),
                mock(ScmServerEndpointPolicy.class),
                github,
                List.of(),
                transactions,
                List.of());
    }

    private WorkspaceProvisioningService service(
            String group, long nativeId, ConnectWorkspace connector, AtomicInteger calls) {
        String origin = "https://gitlab.com";
        var endpoints = mock(ScmServerEndpointPolicy.class);
        var client = WebClient.builder()
                .exchangeFunction(request -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(workspaces.findAllByAccountLoginIgnoreCase(group))
                            .isEmpty();
                    calls.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "application/json")
                            .body("{\"id\":" + nativeId + ",\"username\":\"" + group
                                    + "\",\"name\":\"Bootstrap owner\",\"bot\":false}")
                            .build());
                })
                .build();
        when(endpoints.clientFor(origin)).thenReturn(client);
        var settings = new WorkspaceProperties(
                false,
                null,
                true,
                new WorkspaceProperties.GitLabDefaultProperties(group, "bootstrap-token", origin),
                null);
        return new WorkspaceProvisioningService(
                settings,
                context.getBean(WorkspaceRoots.class),
                context.getBean(WorkspaceLookup.class),
                context.getBean(RepositoryMonitorCommands.class),
                context.getBean(WorkspaceService.class),
                context.getBean(WorkspaceSlugService.class),
                context.getBean(UserRepository.class),
                context.getBean(ErasedScmPeople.class),
                context.getBean(IdentityProviderLookup.class),
                context.getBean(IdentityProviderLookup.Registration.class),
                copies,
                context.getBean(WorkspaceMemberships.class),
                context.getBean(MembershipService.class),
                List.of(new UnaskedSource(IntegrationKind.GITLAB, origin, connector, calls::incrementAndGet)),
                context.getBean(SourceConnections.class),
                endpoints,
                context.getBean(WebClient.Builder.class),
                List.of(),
                transactions,
                List.of());
    }

    /** Confirms every token without a provider, and connects as the real one does. */
    private record UnaskedSource(IntegrationKind kind, String serverUrl, ConnectWorkspace connect, Runnable onConfirm)
            implements FirstSource {
        @Override
        public void requireLinkedPerson(@Nullable String serverUrl) {
            throw new AssertionError("The start of the server has no signed-in person");
        }

        @Override
        public Confirmed confirm(Request request) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            onConfirm.run();
            return new Confirmed(serverUrl, request.account(), 42L, AccountType.ORG, null, List.of());
        }

        @Override
        public void attach(long workspaceId, Confirmed source, String token) {
            String correlation = "start-" + workspaceId;
            if (kind == IntegrationKind.GITHUB) {
                connect.withToken(
                        workspaceId,
                        "pat",
                        new GitHubPatConfig(source.account(), null),
                        source.account(),
                        token,
                        correlation);
            } else {
                connect.withToken(
                        workspaceId,
                        serverUrl,
                        new GitLabConfig(serverUrl, source.accountId(), null),
                        source.account(),
                        token,
                        correlation);
            }
        }
    }
}
