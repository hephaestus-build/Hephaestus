package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.signsInWith;
import static de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubGitCredentialsFixture.gitHubGitCredentials;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubPushEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

/** One push that two workspaces receive, from the receiver to the clone of each. Git and GitHub are replaced. */
class GitHubPushWorkspaceAccessIntegrationTest extends BaseIntegrationTest {

    private static final String REPOSITORY = "HephaestusTest/TestRepository";
    private static final String CLONE_URL = "https://github.com/" + REPOSITORY + ".git";
    private static final String SHA = "5e25fac12d5c56488a01b1e4375828fe7d30d64e";
    private static final long REPOSITORY_NATIVE_ID = 998279771L;
    private static final long INSTALLATION = 30001L;

    @Autowired
    private OrganizationJobs jobs;

    @Autowired
    private GitHubSubjectKeyDeriver deriver;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private Clock clock;

    @Autowired
    private StoredCredentials credentials;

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
    private SourceWrites sourceWrites;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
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
        row.setServerId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        row.setNativeId(REPOSITORY_NATIVE_ID);
        row.setName("TestRepository");
        row.setNameWithOwner(REPOSITORY);
        row.setHtmlUrl("https://github.com/" + REPOSITORY);
        row.setVisibility(Repository.Visibility.PRIVATE);
        row.setDefaultBranch("main");
        repositoryId = Objects.requireNonNull(repositories.saveAndFlush(row).getId());

        when(git.isEnabled()).thenReturn(true);
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(INSTALLATION)).thenReturn("installation-token");
        consumer = consumer();
    }

    @AfterEach
    void stop() {
        consumer.close();
        registry.close();
    }

    @UnboundEntryPoint
    @Test
    void shouldFetchEachCloneWithTheAccessOfItsOwnWorkspaceWhenTwoWorkspacesReceiveOnePush() throws Exception {
        var installed = fixtureSql.first().bind().call(this::appWorkspace);
        var personal = fixtureSql.first().bind().call(() -> tokenWorkspace(new BearerToken("personal-token", null)));

        receivePush();

        verify(git).ensureRepository(eq(clone(installed)), eq(CLONE_URL), signsInWith("installation-token"));
        verify(git).ensureRepository(eq(clone(personal)), eq(CLONE_URL), signsInWith("personal-token"));
        verify(git, times(2)).ensureRepository(any(), any(), any());
        verify(appTokens).installationToken(INSTALLATION);
        assertThat(jdbc.queryForList("""
                SELECT workspace_id FROM connection_activity
                WHERE workspace_id IN (?, ?) AND last_event_at IS NOT NULL
                """, Long.class, installed.getId(), personal.getId()))
                .containsExactlyInAnyOrder(installed.getId(), personal.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldStoreThePayloadWithoutAFetchWhenTheReceivingWorkspaceHasNoToken() throws Exception {
        var installed = fixtureSql.first().bind().call(this::appWorkspace);
        var personal = fixtureSql.first().bind().call(() -> tokenWorkspace(null));

        receivePush();

        verify(git).ensureRepository(eq(clone(installed)), eq(CLONE_URL), signsInWith("installation-token"));
        verify(git, never()).ensureRepository(eq(clone(personal)), any(), any());
        verify(git).ensureRepository(any(), any(), any());
        // The replaced Git stores nothing, so the commit is the one of the payload.
        assertThat(fixtureSql.first().bind().call(() -> commits.findByShaAndRepositoryId(SHA, repositoryId)))
                .isPresent();
        assertThat(events.inRepository(ScmDomainEvent.CommitCreated.class, repositoryId))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isEqualTo(personal.getId()));
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepAllThreeRolesErasedOnAPushWithoutACapture(@Autowired ErasedAddresses addresses) throws Exception {
        fixtureSql.first().bind().run(() -> {
            appWorkspace();
            tokenWorkspace(null);
            long server = Objects.requireNonNull(
                    IdentityProviderFixtures.gitHub(providers).getId());
            addresses.keep(server, "author@example.org");
            addresses.keep(server, "committer@example.org");
            addresses.keep(server, "coauthor@example.org");
        });
        var payload = (ObjectNode)
                mapper.readTree(new ClassPathResource("integrations/github/push.json").getContentAsByteArray());
        var commit = (ObjectNode) payload.path("commits").path(0);
        ((ObjectNode) commit.path("author")).put("name", "Gone").put("email", "Author@example.org");
        ((ObjectNode) commit.path("committer")).put("name", "Gone").put("email", "Committer@example.org");
        commit.put("message", "Work\n\nCo-authored-by: Gone <Coauthor@example.org>");

        receivePush(payload);

        assertThat(fixtureSql.first().bind().call(() -> jdbc.queryForList("""
                SELECT ca.role FROM git.commit c JOIN git.commit_actor ca ON ca.commit_id=c.id
                JOIN git.actor a ON a.id=ca.actor_id
                WHERE c.repository_id=? AND c.sha=? AND c.text_erased AND c.message='' AND c.message_body IS NULL
                  AND a.erased AND a.name IS NULL AND a.email IS NULL
                """, String.class, repositoryId, SHA)))
                .containsExactlyInAnyOrder("AUTHOR", "COMMITTER", "CO_AUTHOR");
    }

    /** GitHub delivers the push once, for the installation, and both workspaces handle their copy of it. */
    private void receivePush() throws Exception {
        var payload = (ObjectNode)
                mapper.readTree(new ClassPathResource("integrations/github/push.json").getContentAsByteArray());
        receivePush(payload);
    }

    private void receivePush(ObjectNode payload) throws Exception {
        payload.put("ref", "refs/heads/main");
        ((ObjectNode) payload.path("installation")).put("id", INSTALLATION);

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        deriver.read(payload, Map.of("X-GitHub-Event", "push")),
                        "push-workspace-access",
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(new Stored(2));
        assertThat(StoredEventHandling.claimOne(consumer, jobs)).isTrue();
        assertThat(StoredEventHandling.claimOne(consumer, jobs)).isTrue();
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
                Objects.requireNonNull(workspace.getId()),
                IntegrationKind.GITHUB,
                new GitHubPatConfig("https://github.com"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(token, converter);
        connections.saveAndFlush(connection);
        return monitoring(workspace);
    }

    private Workspace monitoring(Workspace workspace) {
        long connection = WorkspaceTestFixtures.connectionOf(workspace);
        WorkFixtures.registerServer(workspace.getId(), connection);
        monitors.saveAndFlush(connectedRepository(workspace, connection, REPOSITORY, REPOSITORY_NATIVE_ID));
        return workspace;
    }

    private RepositoryKey clone(Workspace workspace) {
        return new RepositoryKey(Objects.requireNonNull(workspace.getId()), repositoryId);
    }

    private ProviderEventConsumer consumer() {
        var handler = new GitHubPushEventHandler(
                git,
                new GitCredentials(List.of(gitHubGitCredentials(credentials, appTokens))),
                repositories,
                identityProviders,
                commits,
                persister,
                authorResolver,
                publisher,
                sourceWrites,
                transactions);
        var dispatcher = new ProviderEventHandlerResolver(
                StoredEventHandling.registry(mapper, transactions, handler),
                new ProviderEventSubjects(List.of(new GitHubSubjectParser())));
        return new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                inbox,
                new ProviderEventErrorHandler(properties, registry, store, clock, EventTraceContexts.subjects()),
                traceContext,
                new ProviderEventMetrics(registry, clock, EventTraceContexts.subjects()),
                new ProviderEventNotifications(null),
                properties,
                publisher,
                clock);
    }
}
