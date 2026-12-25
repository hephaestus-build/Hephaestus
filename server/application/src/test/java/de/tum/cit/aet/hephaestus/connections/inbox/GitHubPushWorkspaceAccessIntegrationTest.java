package de.tum.cit.aet.hephaestus.connections.inbox;

import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.signsInWith;
import static de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubGitCredentialsFixture.gitHubGitCredentials;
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
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.GitHubPushEventHandler;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** One push that two workspaces receive, from the receiver to the clone of each. Git and GitHub are replaced. */
class GitHubPushWorkspaceAccessIntegrationTest extends BaseIntegrationTest {

    private static final String SHA = "5e25fac12d5c56488a01b1e4375828fe7d30d64e";

    private final String login = Unique.name("HephaestusTest");
    private final String repositoryName = login + "/TestRepository";
    private final String cloneUrl = "https://github.com/" + repositoryName + ".git";
    private final long repositoryNativeId = Unique.id();
    private final long installation = Unique.id();

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ApplicationContext context;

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
    private ScopeIdResolver scopes;

    @Autowired
    private SourceWrites sourceWrites;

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
    private OwnInbox inbox;
    private ProviderEventConsumer consumer;
    private long repositoryId;

    @BeforeEach
    void setUp() {
        inbox = new OwnInbox(context);
        var row = new Repository();
        row.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        row.setNativeId(repositoryNativeId);
        row.setName("TestRepository");
        row.setNameWithOwner(repositoryName);
        row.setHtmlUrl("https://github.com/" + repositoryName);
        row.setVisibility(Repository.Visibility.PRIVATE);
        row.setDefaultBranch("main");
        row.setPushedAt(Instant.parse("2026-10-01T09:00:00Z"));
        repositoryId = Objects.requireNonNull(repositories.saveAndFlush(row).getId());

        when(git.isEnabled()).thenReturn(true);
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(installation)).thenReturn("installation-token");
        consumer = consumer();
    }

    @AfterEach
    void stop() {
        consumer.close();
        inbox.close();
        registry.close();
    }

    @Test
    void shouldFetchEachCloneWithTheAccessOfItsOwnWorkspaceWhenTwoWorkspacesReceiveOnePush() throws Exception {
        var installed = appWorkspace();
        var personal = tokenWorkspace(new BearerToken("personal-token", null));

        receivePush();

        verify(git).ensureRepository(eq(clone(installed)), eq(cloneUrl), signsInWith("installation-token"));
        verify(git).ensureRepository(eq(clone(personal)), eq(cloneUrl), signsInWith("personal-token"));
        verify(git, times(2)).ensureRepository(any(), any(), any());
        verify(appTokens).installationToken(installation);
    }

    @Test
    void shouldStoreThePayloadWithoutAFetchWhenTheReceivingWorkspaceHasNoToken() throws Exception {
        var installed = appWorkspace();
        var personal = tokenWorkspace(null);

        receivePush();

        verify(git).ensureRepository(eq(clone(installed)), eq(cloneUrl), signsInWith("installation-token"));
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
        ((ObjectNode) payload.path("installation")).put("id", installation);
        var pushed = (ObjectNode) payload.path("repository");
        pushed.put("id", repositoryNativeId);
        pushed.put("full_name", repositoryName);
        ((ObjectNode) pushed.path("owner")).put("login", login);
        String delivery = Unique.name("push-workspace-access");

        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        new GitHubSubjectKeyDeriver().read(payload, Map.of("X-GitHub-Event", "push")),
                        delivery,
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(new Stored(2));
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(jdbc.queryForList("SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery))
                .containsExactly("DONE", "DONE");
    }

    private Workspace appWorkspace() {
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, login)
                        .withSlug(Unique.name("push-access-app")),
                installation);
        return monitoring(workspace);
    }

    private Workspace tokenWorkspace(@Nullable BearerToken token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("push-access-token")));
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
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, repositoryName, repositoryNativeId));
        inbox.ownWorkspace(workspace.getId());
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
                scopes,
                sourceWrites,
                transactions);
        var dispatcher = new ProviderEventHandlerResolver(
                new ProviderEventHandlerRegistry(List.of(handler)),
                new ProviderEventSubjects(List.of(new GitHubSubjectParser())));
        return new ProviderEventConsumer(
                inbox.store(),
                dispatcher,
                List.of(),
                inbox.dispatch(),
                new ProviderEventErrorHandler(properties, registry, inbox.store(), clock),
                traceContext,
                new ProviderEventMetrics(registry, clock),
                mock(ProcessedEventListener.class),
                new ProviderEventNotifications(null),
                properties,
                publisher,
                clock);
    }
}
