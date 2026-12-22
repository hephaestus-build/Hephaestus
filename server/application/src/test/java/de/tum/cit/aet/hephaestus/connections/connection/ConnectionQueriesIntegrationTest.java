package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.slack.SlackBindings;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.spi.SyncConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class ConnectionQueriesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionQueries queries;

    @Autowired
    private SlackBindings slack;

    @Autowired
    private ConnectionQueries.ActiveSources activeSources;

    @Autowired
    private SyncConnections syncConnections;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Test
    void shouldReadWorkspaceMetadataAcrossStatesWithoutReadingAnotherWorkspace() {
        String suffix = UUID.randomUUID().toString();
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("query-" + suffix));
        var other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + suffix));
        var active = new Connection(
                mine,
                IntegrationKind.SLACK,
                "T-" + suffix,
                new ConnectionConfig.SlackConfig("T-" + suffix, "Engineering", 12, Set.of()));
        ConnectionFixtures.reachState(active, IntegrationState.ACTIVE);
        active.setDisplayName("Engineering");
        active = connections.saveAndFlush(active);
        assertThat(slack.findActiveTeamId(mine.getId())).contains("T-" + suffix);
        assertThat(slack.retentionDays(mine.getId())).isEqualTo(12);
        assertThat(slack.findActiveTeamId(other.getId())).isEmpty();
        assertThat(slack.retentionDays(other.getId())).isEqualTo(ConnectionConfig.SlackConfig.DEFAULT_RETENTION_DAYS);
        var paused = new Connection(
                mine,
                IntegrationKind.OUTLINE,
                "team-" + suffix,
                new ConnectionConfig.OutlineConfig("https://docs.example.test", null, null, Set.of()));
        ConnectionFixtures.reachState(paused, IntegrationState.SUSPENDED);
        paused.setDisplayName("Docs paused");
        paused = connections.saveAndFlush(paused);
        var foreign = new Connection(
                other,
                IntegrationKind.SLACK,
                "foreign-" + suffix,
                new ConnectionConfig.SlackConfig("foreign-" + suffix, "Other", null, Set.of()));
        ConnectionFixtures.reachState(foreign, IntegrationState.ACTIVE);
        foreign = connections.saveAndFlush(foreign);

        assertThat(slack.retentionDays(other.getId())).isEqualTo(ConnectionConfig.SlackConfig.DEFAULT_RETENTION_DAYS);
        long foreignId = foreign.getId();
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        assertThat(connections.findCatalogRows(mine.getId()))
                .extracting(ConnectionRepository.CatalogRow::id)
                .containsExactlyInAnyOrder(active.getId(), paused.getId());
        assertThat(syncConnections.findForSync(mine.getId(), foreignId)).isEmpty();
        assertThat(syncConnections.holdForSync(mine.getId(), foreignId)).isEmpty();
        var source = new SyncConnections.Source(
                mine.getId(),
                paused.getId(),
                IntegrationKind.OUTLINE,
                IntegrationState.SUSPENDED,
                paused.getInstanceKey());
        assertThat(syncConnections.findForSync(mine.getId(), paused.getId())).contains(source);
        assertThat(source.toRef())
                .isEqualTo(new IntegrationRef(
                        IntegrationKind.OUTLINE, mine.getId(), paused.getInstanceKey(), paused.getId()));
        assertThat(syncConnections.holdForSync(mine.getId(), paused.getId())).contains(source);
        assertThat(queries.findByWorkspaceId(mine.getId()))
                .contains(
                        new ConnectionQueries.ConnectionView(
                                active.getId(),
                                active.getKind(),
                                active.getState(),
                                active.getConfig(),
                                active.getInstanceKey(),
                                active.getDisplayName()),
                        new ConnectionQueries.ConnectionView(
                                paused.getId(),
                                paused.getKind(),
                                paused.getState(),
                                paused.getConfig(),
                                paused.getInstanceKey(),
                                paused.getDisplayName()))
                .noneMatch(row -> row.id() == foreignId);
        assertThat(slack.findActiveRefs(mine.getId()))
                .containsExactly(
                        new IntegrationRef(IntegrationKind.SLACK, mine.getId(), "T-" + suffix, active.getId()));
        assertThat(slack.findActiveRefs(other.getId()))
                .containsExactly(
                        new IntegrationRef(IntegrationKind.SLACK, other.getId(), "foreign-" + suffix, foreignId));
        assertThat(queries.findActive(mine.getId(), IntegrationKind.SLACK))
                .contains(new ConnectionQueries.ConnectionSnapshot(
                        active.getId(), active.getVersion(), active.getConfig()));
        assertThat(queries.findActive(mine.getId(), IntegrationKind.OUTLINE)).isEmpty();
        assertThat(activeSources.findActiveSource(mine.getId(), IntegrationKind.SLACK))
                .contains(new ConnectionQueries.ActiveSource(
                        active.getId(), active.getInstanceKey(), Optional.of("https://slack.com")));
        assertThat(activeSources.findActiveSource(mine.getId(), IntegrationKind.OUTLINE))
                .isEmpty();
        assertThat(queries.findActiveOrSuspendedConfig(mine.getId(), IntegrationKind.OUTLINE))
                .contains(paused.getConfig());
        assertThat(queries.findActiveOrSuspendedConfig(other.getId(), IntegrationKind.OUTLINE))
                .isEmpty();
        assertThat(queries.hasConnectionInState(mine.getId(), IntegrationKind.OUTLINE, IntegrationState.SUSPENDED))
                .isTrue();
        assertThat(queries.hasConnectionInState(other.getId(), IntegrationKind.OUTLINE, IntegrationState.SUSPENDED))
                .isFalse();
        assertThat(queries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, mine.getId(), null, foreignId)))
                .isEmpty();
        assertThat(queries.findReferenced(
                        new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), null, active.getId())))
                .isEmpty();
        assertThat(queries.findReferenced(
                                new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), "wrong-key", paused.getId()))
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(paused.getId());
        assertThat(queries.findReferenced(
                                new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), paused.getInstanceKey()))
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(paused.getId());
        assertThat(queries.findReferenced(new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), null)))
                .isEmpty();
        assertThat(queries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, mine.getId(), null))
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(active.getId());
        assertThat(session.getStatistics().getEntityCount()).isZero();

        mine.suspend();
        workspaces.saveAndFlush(mine);
        assertThat(slack.findActiveRefs(mine.getId())).isEmpty();
    }

    @Test
    void shouldSayWhichConnectionsHaveAStoredCredentialWhateverTheKeysCanRead() {
        String suffix = UUID.randomUUID().toString();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("setup-" + suffix));
        var converter = new CredentialBundleConverter("x".repeat(32));
        // A row from an older version stores the identity of the installation in the credential column.
        var app = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, "acme", null, Set.of()));
        app.setCredentials(new BearerToken("installation", null), converter);
        app = connections.saveAndFlush(app);
        var withoutCredential = connections.saveAndFlush(new Connection(
                workspace,
                IntegrationKind.SLACK,
                "T-" + suffix,
                new ConnectionConfig.SlackConfig("T-" + suffix, "Engineering", null, Set.of())));
        var unreadable = new Connection(
                workspace,
                IntegrationKind.OUTLINE,
                "team-" + suffix,
                new ConnectionConfig.OutlineConfig("https://docs.example.test", null, null, Set.of()));
        unreadable.setCredentials(new BearerToken("synthetic", null), converter);
        unreadable.markCredentialRotationFailed(Instant.parse("2026-09-01T00:00:00Z"));
        unreadable.changeAttention(Problem.CREDENTIAL_REVOKED);
        unreadable = connections.saveAndFlush(unreadable);

        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        var rows = connections.findCatalogRows(workspace.getId());
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(rows)
                .filteredOn(ConnectionRepository.CatalogRow::appInstallation)
                .extracting(ConnectionRepository.CatalogRow::id)
                .containsExactly(app.getId());
        assertThat(rows)
                .filteredOn(row -> row.kind() == IntegrationKind.OUTLINE)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.credentialPresent()).isTrue();
                    assertThat(row.rotationFailedAt()).isEqualTo(Instant.parse("2026-09-01T00:00:00Z"));
                    assertThat(row.attentionProblem()).isEqualTo(Problem.CREDENTIAL_REVOKED);
                });

        assertThat(rows)
                .filteredOn(row -> !row.appInstallation() && row.credentialPresent())
                .extracting(ConnectionRepository.CatalogRow::id)
                .containsExactly(unreadable.getId());
        assertThat(rows)
                .filteredOn(row -> !row.credentialPresent())
                .extracting(ConnectionRepository.CatalogRow::id)
                .containsExactly(withoutCredential.getId());
        assertThat(queries.findAppInstallationKeys(workspace.getId(), IntegrationKind.GITHUB))
                .containsExactly("100");
        assertThat(queries.findAppInstallationKeys(workspace.getId(), IntegrationKind.SLACK))
                .isEmpty();
        assertThat(session.getStatistics().getEntityCount()).isZero();
    }
}
