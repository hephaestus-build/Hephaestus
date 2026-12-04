package de.tum.cit.aet.hephaestus.integration.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.core.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SelectedRepositoryVerifier;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspace.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceRoots;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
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
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Test
    void shouldReadProviderIdentityOutsideTransactionsThenCommitTheWorkspaceAndItsCredentialTogether() {
        String group = "bootstrap-" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var calls = new AtomicInteger();
        var service = service(group, nativeId, connections, calls);
        service.bootstrapDefaultGitLabPatWorkspace();
        var workspace = workspaces.findAllByAccountLoginIgnoreCase(group).stream()
                .findFirst()
                .orElseThrow();
        var config = connections.findActiveGitLabConfig(workspace.getId()).orElseThrow();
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
        var refused = mock(ConnectionService.class);
        doThrow(new IllegalStateException("write refused"))
                .when(refused)
                .provisionPatConnection(any(), any(), any(), any(), any(), any());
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
    void shouldRefuseAnAmbientBootstrapTransactionBeforeProviderIo() {
        String group = "ambient-" + UUID.randomUUID();
        var calls = new AtomicInteger();
        var service = service(group, 123L, connections, calls);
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
    void shouldMakeThePatOwnersOwnRowTheOwnerAfterGitHubRenamedThem() {
        databaseTestUtils.cleanDatabase();
        long providerId = gitHubProviderId();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        long ownerId = insertUser(nativeId, "old-" + UUID.randomUUID());
        String renamed = "renamed-" + UUID.randomUUID();
        var service = gitHubService(renamed, context.getBean(ErasedScmPeople.class), nativeId, renamed);

        service.bootstrapDefaultPatWorkspace();

        var workspace = workspaces.findAllByAccountLoginIgnoreCase(renamed).stream()
                .findFirst()
                .orElseThrow();
        assertThat(jdbc.queryForObject("SELECT login FROM \"user\" WHERE id=?", String.class, ownerId))
                .isEqualTo(renamed);
        assertThat(jdbc.queryForObject(
                        """
                        SELECT m.role FROM membership m JOIN identity i ON i.account_id = m.account_id
                        WHERE m.workspace_id = ? AND i.provider_id = ? AND i.provider_user_key = ? AND i.team_key = ''
                        """,
                        String.class,
                        workspace.getId(),
                        providerId,
                        Long.toString(nativeId)))
                .isEqualTo("OWNER");
        assertThat(userRows(nativeId)).isEqualTo(1L);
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
                context.getBean(SourceProviderNamespaces.class),
                context.getBean(WorkspaceMemberships.class),
                context.getBean(MembershipService.class),
                connections,
                List.of(),
                mock(ScmServerEndpointPolicy.class),
                github,
                List.of(),
                List.of(),
                transactions,
                List.of());
    }

    private WorkspaceProvisioningService service(
            String group, long nativeId, ConnectionService owner, AtomicInteger calls) {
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
        var verifier = mock(SelectedRepositoryVerifier.class);
        when(verifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(verifier.resolveAccountId("bootstrap-token", origin, group)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            calls.incrementAndGet();
            return 42L;
        });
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
                context.getBean(SourceProviderNamespaces.class),
                context.getBean(WorkspaceMemberships.class),
                context.getBean(MembershipService.class),
                owner,
                List.of(),
                endpoints,
                context.getBean(WebClient.Builder.class),
                List.of(verifier),
                List.of(),
                transactions,
                List.of());
    }
}
