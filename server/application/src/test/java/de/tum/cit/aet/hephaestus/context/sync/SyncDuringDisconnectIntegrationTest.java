package de.tum.cit.aet.hephaestus.context.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldDisconnectBetweenTwoWritesOfARunningSyncAndEraseWhatTheFirstOneStored(IntegrationKind kind) {
        String server = IntegrationKind.GITHUB.equals(kind) ? GITHUB : "https://" + UUID.randomUUID() + ".example.test";
        Workspace workspace = connectedWorkspace(kind, server);
        long workspaceId = Objects.requireNonNull(workspace.getId());
        long nativeId = randomId();
        var sync = requests.request(request(workspaceId, kind), null).orElseThrow();
        var bodyFinished = new AtomicBoolean();
        var stored = new AtomicReference<Place>();

        var claimed = Objects.requireNonNull(transactions.execute(
                status -> jobs.claim(sync.getId(), connection(workspaceId).getLifecycleGeneration())));
        jobs.runClaimed(claimed, handle -> {
            var grant = sourceWrites.begin(workspaceId, kind);
            stored.set(sourceWrites.write(grant, () -> {
                var place = repository(kind, server, nativeId);
                StoredWorkFixtures.connect(
                        jdbc, workspaceId, connection(workspaceId).getId(), place);
                return place;
            }));

            disconnect(workspaceId, kind);

            assertThat(handle.isCancellationRequested()).isTrue();
            assertThatThrownBy(() -> sourceWrites.write(grant, () -> repository(kind, server, randomId())))
                    .isInstanceOf(ConnectionEndedException.class);
            bodyFinished.set(true);
        });

        assertThat(bodyFinished).isTrue();
        assertThat(connection(workspaceId).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection(workspaceId).getEraseAfter()).isNull();
        var place = Objects.requireNonNull(stored.get());
        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM " + place.connectedTable() + " WHERE workspace_id = ?", workspaceId))
                .isEmpty();
        assertThat(fixtureRows.queryForList("SELECT id FROM " + place.table() + " WHERE id = ?", place.id()))
                .isEmpty();
        assertThat(jobRows.findById(sync.getId()).orElseThrow().getStatus())
                .as("the late outcome of the runner does not replace the end")
                .isEqualTo(SyncJobStatus.CANCELLED);
    }

    /** The job of the ended connection must not hold the one active job of the new one. */
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldStartANewSyncAtOnceAfterAReconnect(IntegrationKind kind) {
        String server = IntegrationKind.GITHUB.equals(kind) ? GITHUB : "https://" + UUID.randomUUID() + ".example.test";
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
        if (IntegrationKind.GITLAB.equals(kind)) {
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
                        .filter(strategy -> strategy.kind().equals(kind))
                        .findFirst()
                        .orElseThrow());
    }

    private Place repository(IntegrationKind kind, String server, long nativeId) {
        IdentityProviderType type = IdentityProviderType.valueOf(kind.name());
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        return StoredWorkFixtures.place(jdbc, provider, "ended-org/repo-" + UUID.randomUUID(), nativeId, "PRIVATE");
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
