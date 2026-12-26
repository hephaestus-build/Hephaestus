package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
    private SlackStoredConnections slack;

    @Autowired
    private ConnectionQueries queries;

    @Autowired
    private StoredConnectionQuery stored;

    @Autowired
    private SyncConnections syncConnections;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Test
    void shouldReadWorkspaceMetadataAcrossStatesWithoutReadingAnotherWorkspace() {
        String suffix = UUID.randomUUID().toString();
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("query-" + suffix));
        var other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + suffix));
        var active =
                new Connection(mine.getId(), IntegrationKind.SLACK, new SlackConfig("T-" + suffix, "Engineering", 12));
        ConnectionFixtures.reachState(active, ConnectionState.ACTIVE);
        active.setDisplayName("Engineering");
        active = connections.saveAndFlush(active);
        assertThat(slack.findActiveTeamId(mine.getId())).contains("T-" + suffix);
        assertThat(slack.retentionDays(mine.getId())).isEqualTo(12);
        assertThat(slack.findActiveTeamId(other.getId())).isEmpty();
        assertThat(slack.retentionDays(other.getId())).isEqualTo(SlackConfig.DEFAULT_RETENTION_DAYS);
        var former = new Connection(
                mine.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "team-" + suffix));
        ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
        former.setDisplayName("Former docs");
        former = connections.saveAndFlush(former);

        var foreign = new Connection(
                other.getId(), IntegrationKind.SLACK, new SlackConfig("foreign-" + suffix, "Other", null));
        ConnectionFixtures.reachState(foreign, ConnectionState.ACTIVE);
        foreign = connections.saveAndFlush(foreign);

        assertThat(slack.retentionDays(other.getId())).isEqualTo(SlackConfig.DEFAULT_RETENTION_DAYS);
        long foreignId = foreign.getId();
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        assertThat(connections.findSummaryRows(mine.getId(), Set.of(IntegrationKind.values())))
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactlyInAnyOrder(active.getId(), former.getId());
        assertThat(syncConnections.findForSync(mine.getId(), foreignId)).isEmpty();
        assertThat(syncConnections.holdForSync(mine.getId(), foreignId)).isEmpty();
        var source = new SyncConnections.Source(
                mine.getId(),
                former.getId(),
                IntegrationKind.OUTLINE,
                ConnectionState.DISCONNECTED,
                former.getProviderAccountId(),
                former.getLifecycleGeneration());
        assertThat(syncConnections.findForSync(mine.getId(), former.getId())).contains(source);
        assertThat(source.toRef())
                .isEqualTo(new WorkspaceConnectionRef(
                        IntegrationKind.OUTLINE, mine.getId(), former.getProviderAccountId(), former.getId()));
        assertThat(syncConnections.holdForSync(mine.getId(), former.getId())).contains(source);
        assertThat(queries.findByWorkspaceId(mine.getId()))
                .contains(
                        new ConnectionQueries.ConnectionView(
                                active.getId(),
                                active.getKind(),
                                active.getState(),
                                active.getProviderAccountId(),
                                active.getDisplayName()),
                        new ConnectionQueries.ConnectionView(
                                former.getId(),
                                former.getKind(),
                                former.getState(),
                                former.getProviderAccountId(),
                                former.getDisplayName()))
                .noneMatch(row -> row.id() == foreignId);
        assertThat(queries.findActiveRefs(mine.getId(), IntegrationKind.SLACK))
                .containsExactly(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, mine.getId(), "T-" + suffix, active.getId()));
        assertThat(queries.findActiveRefs(other.getId(), IntegrationKind.SLACK))
                .containsExactly(new WorkspaceConnectionRef(
                        IntegrationKind.SLACK, other.getId(), "foreign-" + suffix, foreignId));
        assertThat(queries.findActive(mine.getId(), IntegrationKind.SLACK))
                .contains(new ConnectionQueries.ConnectionView(
                        active.getId(),
                        active.getKind(),
                        active.getState(),
                        active.getProviderAccountId(),
                        active.getDisplayName()));
        assertThat(queries.findActive(mine.getId(), IntegrationKind.OUTLINE)).isEmpty();
        assertThat(queries.findReferenced(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, mine.getId(), null, foreignId)))
                .isEmpty();
        assertThat(queries.findReferenced(
                        new WorkspaceConnectionRef(IntegrationKind.OUTLINE, mine.getId(), null, active.getId())))
                .isEmpty();
        assertThat(queries.findReferenced(new WorkspaceConnectionRef(
                                IntegrationKind.OUTLINE, mine.getId(), "wrong-key", former.getId()))
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(former.getId());
        String formerKey = "team-" + suffix;
        assertThat(queries.findByProviderAccountId(mine.getId(), IntegrationKind.OUTLINE, formerKey)
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(former.getId());
        assertThat(queries.findByProviderAccountId(mine.getId(), IntegrationKind.SLACK, formerKey))
                .isEmpty();
        assertThat(queries.findByProviderAccountId(other.getId(), IntegrationKind.OUTLINE, formerKey))
                .isEmpty();
        assertThat(queries.findByProviderAccountId(mine.getId(), IntegrationKind.SLACK, "foreign-" + suffix))
                .isEmpty();
        assertThat(session.getStatistics().getEntityCount()).isZero();

        mine.suspend();
        workspaces.saveAndFlush(mine);
        assertThat(queries.findActiveRefs(mine.getId(), IntegrationKind.SLACK)).isEmpty();
    }

    /** A step can hold its reference while the workspace disconnects the tool and connects another account. */
    @Test
    void shouldNeverFindTheNewConnectionThroughAReferenceToTheOneItReplaced() {
        String suffix = UUID.randomUUID().toString();
        long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("replaced-" + suffix))
                .getId();
        Connection old = slackConnection(workspaceId, "T-OLD-" + suffix);
        WorkspaceConnectionRef held = old.toRef();
        ConnectionFixtures.reachState(old, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(old);
        Connection replacement = slackConnection(workspaceId, "T-NEW-" + suffix);
        Objects.requireNonNull(entityManager).clear();

        assertThat(queries.findReferenced(held)).hasValueSatisfying(found -> {
            assertThat(found.id()).isEqualTo(old.getId()).isNotEqualTo(replacement.getId());
            assertThat(found.state()).isEqualTo(ConnectionState.DISCONNECTED);
        });
        assertThat(queries.findActive(workspaceId, IntegrationKind.SLACK).map(ConnectionQueries.ConnectionView::id))
                .contains(replacement.getId());

        // Once the old row is gone, the reference finds nothing.
        connections.deleteById(old.getId());
        connections.flush();
        assertThat(queries.findReferenced(held)).isEmpty();
    }

    /** An ended connection stays as history, so an older version can have written its settings. */
    @Test
    void shouldFindTheActiveConnectionWhenAnEndedOneHasUnreadableSettings() {
        String suffix = UUID.randomUUID().toString();
        long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("unreadable-" + suffix))
                .getId();
        Connection ended = slackConnection(workspaceId, "T-OLD-" + suffix);
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        Connection active = slackConnection(workspaceId, "T-NEW-" + suffix);
        var manager = Objects.requireNonNull(entityManager);
        manager.createNativeQuery(
                        "UPDATE connection SET config = config || '{\"retentionDays\": \"many\"}' WHERE id = :id"
                                + " AND workspace_id = :workspaceId")
                .setParameter("id", ended.getId())
                .setParameter("workspaceId", workspaceId)
                .executeUpdate();
        manager.clear();

        assertThat(stored.findActive(workspaceId, IntegrationKind.SLACK)
                        .map(StoredConnectionQuery.StoredConnection::id))
                .contains(active.getId());
        assertThat(stored.findActive(active.toRef()).map(StoredConnectionQuery.StoredConnection::id))
                .contains(active.getId());
        assertThatThrownBy(() -> stored.findAll(workspaceId, IntegrationKind.SLACK))
                .as("the ended row is unreadable")
                .isInstanceOf(RuntimeException.class);
    }

    private Connection slackConnection(long workspaceId, String team) {
        var connection = new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig(team, "Engineering", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldSayWhichConnectionsHaveAStoredCredentialWhateverTheKeysCanRead() {
        String suffix = UUID.randomUUID().toString();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("setup-" + suffix));
        var converter = new CredentialBundleConverter("x".repeat(32));
        // A row from an older version stores the identity of the installation in the credential column.
        var app = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        app.setCredentials(new BearerToken("installation", null), converter);
        app = connections.saveAndFlush(app);
        var withoutCredential = connections.saveAndFlush(new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T-" + suffix, "Engineering", null)));
        var unreadable = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "team-" + suffix));
        unreadable.setCredentials(new BearerToken("synthetic", null), converter);
        unreadable.markCredentialRotationFailed(Instant.parse("2026-09-01T00:00:00Z"));
        unreadable.reportProblem(ConnectionProblemType.CREDENTIAL_REFUSED, Instant.parse("2026-09-02T00:00:00Z"));
        unreadable = connections.saveAndFlush(unreadable);

        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        var rows = connections.findSummaryRows(workspace.getId(), Set.of(IntegrationKind.values()));
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(rows)
                .filteredOn(ConnectionRepository.SummaryRow::managedAtProvider)
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactly(app.getId());
        assertThat(rows)
                .filteredOn(row -> row.kind() == IntegrationKind.OUTLINE)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.credentialPresent()).isTrue();
                    assertThat(row.rotationFailedAt()).isEqualTo(Instant.parse("2026-09-01T00:00:00Z"));
                    assertThat(row.reported())
                            .containsExactly(entry(
                                    ConnectionProblemType.CREDENTIAL_REFUSED,
                                    new Connection.ReportedProblem(
                                            Instant.parse("2026-09-02T00:00:00Z"), 1, Set.of(), true)));
                });

        assertThat(rows)
                .filteredOn(row -> !row.managedAtProvider() && row.credentialPresent())
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactly(unreadable.getId());
        assertThat(rows)
                .filteredOn(row -> !row.credentialPresent())
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactly(withoutCredential.getId());
        assertThat(queries.findAppInstallationKeys(workspace.getId(), IntegrationKind.GITHUB))
                .containsExactly("100");
        assertThat(queries.findAppInstallationKeys(workspace.getId(), IntegrationKind.SLACK))
                .isEmpty();
        assertThat(session.getStatistics().getEntityCount()).isZero();
    }

    @Test
    void shouldFindEachWorkspaceThatEverHadAConnectionToATeam() {
        String team = "T-" + UUID.randomUUID();
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("ever-" + UUID.randomUUID()));
        var former = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("former-" + UUID.randomUUID()));
        var active = new Connection(mine.getId(), IntegrationKind.SLACK, new SlackConfig(team, "Engineering", null));
        ConnectionFixtures.reachState(active, ConnectionState.ACTIVE);
        connections.saveAndFlush(active);
        var removed = new Connection(former.getId(), IntegrationKind.SLACK, new SlackConfig(team, "Engineering", null));
        ConnectionFixtures.reachState(removed, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(removed);

        assertThat(slack.findWorkspacesOfTeams(List.of(team, "T-unknown")))
                .containsExactlyInAnyOrder(
                        new SlackStoredConnections.TeamWorkspace(mine.getId(), team),
                        new SlackStoredConnections.TeamWorkspace(former.getId(), team));
        assertThat(slack.findWorkspacesOfTeams(List.of())).isEmpty();
    }
}
