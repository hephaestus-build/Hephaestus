package de.tum.cit.aet.hephaestus.connections.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.webhook.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.GitHubPushMessageHandler;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubWorkspaceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRecorder;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** One push that two workspaces receive, from the receiver to the clone of each. Only Git and GitHub are replaced. */
class GitHubPushWorkspaceAccessIntegrationTest extends BaseIntegrationTest {

    private static final String REPOSITORY = "HephaestusTest/TestRepository";
    private static final String CLONE_URL = "https://github.com/" + REPOSITORY + ".git";
    private static final String SUBJECT = "github.HephaestusTest.TestRepository.push";
    private static final String SHA = "5e25fac12d5c56488a01b1e4375828fe7d30d64e";
    private static final long REPOSITORY_NATIVE_ID = 998279771L;
    private static final long INSTALLATION = 30001L;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private DeliveryInbox inbox;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private Clock clock;

    @Autowired
    private ActiveScmCredentials credentials;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitDetailsPersister persister;

    @Autowired
    private CommitAuthorResolver authorResolver;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private ScopeIdResolver scopes;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private EventPayloadDeserializer deserializer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SharedEventRecorder events;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final GitHubAppTokenService appTokens = mock(GitHubAppTokenService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private ProviderEventConsumer consumer;
    private long repositoryId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var row = new Repository();
        row.setProvider(IdentityProviderFixtures.gitHub(providers));
        row.setNativeId(REPOSITORY_NATIVE_ID);
        row.setName("TestRepository");
        row.setNameWithOwner(REPOSITORY);
        row.setHtmlUrl("https://github.com/" + REPOSITORY);
        row.setVisibility(Repository.Visibility.PRIVATE);
        row.setDefaultBranch("main");
        row.setPushedAt(Instant.parse("2026-10-01T09:00:00Z"));
        repositoryId = Objects.requireNonNull(repositories.saveAndFlush(row).getId());

        when(git.isEnabled()).thenReturn(true);
        when(appTokens.isConfigured()).thenReturn(true);
        when(appTokens.getInstallationToken(INSTALLATION)).thenReturn("installation-token");
        consumer = consumer();
    }

    @AfterEach
    void stop() {
        consumer.close();
        registry.close();
    }

    @Test
    void shouldFetchEachCloneWithTheAccessOfItsOwnWorkspaceWhenTwoWorkspacesReceiveOnePush() throws Exception {
        var installed = appWorkspace();
        var personal = tokenWorkspace(new BearerToken("personal-token", null));

        receivePush();

        verify(git).ensureRepository(clone(installed), CLONE_URL, "installation-token");
        verify(git).ensureRepository(clone(personal), CLONE_URL, "personal-token");
        verify(git, times(2)).ensureRepository(any(), any(), any());
        verify(appTokens).getInstallationToken(INSTALLATION);
    }

    @Test
    void shouldStoreThePayloadWithoutAFetchWhenTheReceivingWorkspaceHasNoToken() throws Exception {
        var installed = appWorkspace();
        var personal = tokenWorkspace(null);

        receivePush();

        verify(git).ensureRepository(clone(installed), CLONE_URL, "installation-token");
        verify(git, never()).ensureRepository(eq(clone(personal)), any(), any());
        verify(git).ensureRepository(any(), any(), any());
        // The replaced Git stores nothing, so the commit is the one of the payload.
        assertThat(commits.findByShaAndRepositoryId(SHA, repositoryId)).isPresent();
        assertThat(events.inRepository(ScmDomainEvent.CommitCreated.class, repositoryId))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isEqualTo(personal.getId()));
    }

    /** GitHub delivers the push once, for the installation, and both workspaces handle their copy of it. */
    private void receivePush() throws Exception {
        var payload = (ObjectNode) mapper.readTree(new ClassPathResource("github/push.json").getContentAsByteArray());
        payload.put("ref", "refs/heads/main");
        ((ObjectNode) payload.path("installation")).put("id", INSTALLATION);

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        SUBJECT,
                        "push-workspace-access",
                        Map.of(ProviderEvent.GITHUB_INSTALLATION_ID, Long.toString(INSTALLATION)),
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(2);
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT state FROM provider_event WHERE delivery_key = 'push-workspace-access'", String.class))
                .containsExactly("DONE", "DONE");
    }

    private Workspace appWorkspace() {
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(INSTALLATION, "HephaestusTest")
                        .withSlug("push-access-app"),
                INSTALLATION);
        return monitoring(workspace);
    }

    private Workspace tokenWorkspace(@Nullable BearerToken token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("push-access-token"));
        var connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "pat",
                new ConnectionConfig.GitHubPatConfig("HephaestusTest", "https://github.com", Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setCredentials(token, converter);
        connections.saveAndFlush(connection);
        return monitoring(workspace);
    }

    private Workspace monitoring(Workspace workspace) {
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, REPOSITORY, REPOSITORY_NATIVE_ID));
        return workspace;
    }

    private RepositoryKey clone(Workspace workspace) {
        return new RepositoryKey(Objects.requireNonNull(workspace.getId()), repositoryId);
    }

    private ProviderEventConsumer consumer() {
        var handler = new GitHubPushMessageHandler(
                git,
                new GitHubWorkspaceAccess(credentials, appTokens),
                repositories,
                identityProviders,
                commits,
                persister,
                authorResolver,
                publisher,
                scopes,
                syncTargets,
                deserializer,
                transactions);
        var dispatcher = mock(IntegrationMessageDispatcher.class);
        when(dispatcher.dispatch(SUBJECT)).thenReturn(Optional.of(handler));
        return new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                inbox,
                new IntegrationPoisonHandler(properties, registry, store, clock),
                traceContext,
                new IntegrationMessageMeters(registry, clock),
                mock(ConnectionActivityRecorder.class),
                new ProviderEventNotifications(),
                properties,
                publisher,
                clock);
    }
}
