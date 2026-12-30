package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

/** A disconnect is never refused because a sync runs, and the sync stores nothing after it. */
class SyncDuringDisconnectIntegrationTest extends BaseIntegrationTest {
    private static final String GITHUB = "https://github.com";

    @Autowired
    private SyncJobService jobs;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private SyncJobRepository jobRows;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldDisconnectBetweenTwoWritesOfARunningSyncAndEraseWhatTheFirstOneStored(IntegrationKind kind) {
        String server = kind == IntegrationKind.GITHUB ? GITHUB : "https://" + UUID.randomUUID() + ".example.test";
        Workspace workspace = connectedWorkspace(kind, server);
        long workspaceId = Objects.requireNonNull(workspace.getId());
        Repository repository = repository(kind, server);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var sync = requests.request(request(workspaceId, kind), null).orElseThrow();
        var bodyFinished = new AtomicBoolean();

        var claimed = Objects.requireNonNull(transactions.execute(status -> jobs.claim(sync.getId())));
        jobs.runClaimed(claimed, handle -> {
            var grant = sourceWrites.begin(workspaceId, kind);
            sourceWrites.write(grant, () -> repositories.save(repository));

            disconnect(workspaceId, kind);

            assertThat(handle.isCancellationRequested()).isTrue();
            assertThatThrownBy(() -> sourceWrites.write(grant, () -> repositories.save(repository(kind, server))))
                    .isInstanceOf(ConnectionEndedException.class);
            bodyFinished.set(true);
        });

        assertThat(bodyFinished).isTrue();
        assertThat(connection(workspaceId).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection(workspaceId).getEraseAfter()).isNull();
        assertThat(monitors.findByWorkspaceId(workspaceId)).isEmpty();
        assertThat(repositories.findIdsByProvider(repository.getProviderId(), Set.of(repository.getNativeId())))
                .isEmpty();
        assertThat(jobRows.findById(sync.getId()).orElseThrow().getStatus())
                .as("the late outcome of the runner does not replace the end")
                .isEqualTo(SyncJobStatus.CANCELLED);
    }

    /** The job of the ended connection must not hold the one active job of the new one. */
    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStartANewSyncAtOnceAfterAReconnect(IntegrationKind kind) {
        String server = kind == IntegrationKind.GITHUB ? GITHUB : "https://" + UUID.randomUUID() + ".example.test";
        long workspaceId =
                Objects.requireNonNull(connectedWorkspace(kind, server).getId());
        var before = requests.request(request(workspaceId, kind), null).orElseThrow();

        var active = connection(workspaceId);
        var stale = new ConnectionAccessRestoredEvent(
                active.getId(), workspaceId, kind, active.getLifecycleGeneration(), false, Instant.now());
        var ended = new ConnectionLifecycleEvent.Deactivated(
                active.getId(), workspaceId, kind, active.getLifecycleGeneration() + 1, false);
        transactions.executeWithoutResult(tx -> {
            ConnectionFixtures.end(connectionLifecycle, active);
            assertThat(jobRows.findById(before.getId()).orElseThrow().getStatus())
                    .isEqualTo(SyncJobStatus.CANCELLED);
            events.publishEvent(ended);
        });
        ConnectionFixtures.connect(connectionLifecycle, connection(workspaceId));
        assertThat(requests.request(request(workspaceId, kind), stale)).isEmpty();
        var after = requests.request(request(workspaceId, kind), null).orElseThrow();
        transactions.executeWithoutResult(tx -> events.publishEvent(ended));

        assertThat(jobRows.findById(before.getId()).orElseThrow().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(jobRows.findById(after.getId()).orElseThrow().getStatus()).isEqualTo(SyncJobStatus.PENDING);
    }

    private Workspace connectedWorkspace(IntegrationKind kind, String server) {
        String slug = "sync-end-" + UUID.randomUUID();
        if (kind == IntegrationKind.GITLAB) {
            Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
            WorkspaceTestFixtures.connectGitLab(connections, workspace, server);
            return workspace;
        }
        long installationId = randomId();
        return WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, slug)
                        .withSlug(slug),
                installationId);
    }

    private SyncJobRequest request(long workspaceId, IntegrationKind kind) {
        return new SyncJobRequest(
                workspaceId,
                connection(workspaceId).getId(),
                kind,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SCHEDULED,
                null);
    }

    private Connection connection(long workspaceId) {
        return connections.findByWorkspaceId(workspaceId).getFirst();
    }

    private void disconnect(long workspaceId, IntegrationKind kind) {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connection(workspaceId),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> strategy.kind() == kind)
                        .findFirst()
                        .orElseThrow());
    }

    private Repository repository(IntegrationKind kind, String server) {
        IdentityProviderType type = IdentityProviderType.valueOf(kind.name());
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        String name = "repo-" + UUID.randomUUID();
        var repository = new Repository();
        repository.setNativeId(randomId());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(name);
        repository.setNameWithOwner("ended-org/" + name);
        repository.setHtmlUrl(server + "/ended-org/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        return repository;
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
