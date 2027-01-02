package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class ConnectionAnswersIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MessageTeams teams;

    @Autowired
    private MessageHistory history;

    @Autowired
    private ConnectionStatus activeConnections;

    @Autowired
    private StoredConnectionQuery stored;

    @Autowired
    private SyncConnections syncConnections;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        teams = fixtureSql.asWorkspaceCaller(teams);
        history = fixtureSql.asWorkspaceCaller(history);
        activeConnections = fixtureSql.asWorkspaceCaller(activeConnections);
        stored = fixtureSql.asWorkspaceCaller(stored);
        syncConnections = fixtureSql.asWorkspaceCaller(syncConnections);
    }

    @Test
    void shouldReadWorkspaceMetadataAcrossStatesWithoutReadingAnotherWorkspace() {
        String suffix = UUID.randomUUID().toString();
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("query-" + suffix));
        var other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + suffix));
        var active = ConnectionFixtures.slack(mine.getId(), new SlackConfig("T-" + suffix, "Engineering", 12));
        ConnectionFixtures.reachState(active, ConnectionState.ACTIVE);
        active.setDisplayName("Engineering");
        active = connections.saveAndFlush(active);
        assertThat(teams.findActive(mine.getId())).map(MessageTeam::teamId).contains("T-" + suffix);
        assertThat(history.retentionDays(mine.getId())).hasValue(12);
        assertThat(teams.findActive(other.getId())).isEmpty();
        assertThat(history.retentionDays(other.getId())).isEmpty();
        var former = new Connection(
                mine.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "team-" + suffix));
        ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
        former.setDisplayName("Former docs");
        former = connections.saveAndFlush(former);

        var foreign = ConnectionFixtures.slack(other.getId(), new SlackConfig("foreign-" + suffix, "Other", null));
        ConnectionFixtures.reachState(foreign, ConnectionState.ACTIVE);
        foreign = connections.saveAndFlush(foreign);

        assertThat(history.retentionDays(other.getId())).isEmpty();
        long foreignId = foreign.getId();
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        assertThat(connections.findSummaryRows(
                        mine.getId(), IntegrationKind.linked().collect(Collectors.toSet())))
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
                former.getLifecycleGeneration(),
                former.getOrigin());
        assertThat(syncConnections.findForSync(mine.getId(), former.getId())).contains(source);
        assertThat(source.toRef())
                .isEqualTo(new WorkspaceConnectionRef(
                        IntegrationKind.OUTLINE, mine.getId(), former.getProviderAccountId(), former.getId()));
        assertThat(syncConnections.holdForSync(mine.getId(), former.getId())).contains(source);
        assertThat(connections.findViewsByWorkspaceId(mine.getId()))
                .contains(
                        new ConnectionView(
                                active.getId(),
                                active.getKind(),
                                active.getState(),
                                active.getProviderAccountId(),
                                active.getDisplayName()),
                        new ConnectionView(
                                former.getId(),
                                former.getKind(),
                                former.getState(),
                                former.getProviderAccountId(),
                                former.getDisplayName()))
                .noneMatch(row -> row.id() == foreignId);
        assertThat(teams.findUse(mine.getId()).allowed().map(MessageTeam::ref))
                .contains(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, mine.getId(), "T-" + suffix, active.getId()));
        assertThat(teams.findUse(other.getId()).allowed().map(MessageTeam::ref))
                .contains(new WorkspaceConnectionRef(
                        IntegrationKind.SLACK, other.getId(), "foreign-" + suffix, foreignId));
        assertThat(activeConnections.hasActive(mine.getId(), IntegrationKind.SLACK))
                .isTrue();
        assertThat(activeConnections.hasActive(mine.getId(), IntegrationKind.OUTLINE))
                .isFalse();
        assertThat(session.getStatistics().getEntityCount()).isZero();

        mine.suspend();
        workspaces.saveAndFlush(mine);
        assertThat(teams.findUse(mine.getId())).isEqualTo(ConnectionFixtures.NO_MESSAGE_USE);
        assertThat(teams.findActive(mine.getId())).map(MessageTeam::teamId).contains("T-" + suffix);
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

        assertThat(stored.findActive(held)).isEmpty();
        assertThat(stored.findActive(replacement.toRef())).isPresent();
    }

    @Test
    void shouldSayThatAToolIsConnectedAlsoWhenTheWorkspaceHasTwoOfIt() {
        String suffix = UUID.randomUUID().toString();
        long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("two-" + suffix))
                .getId();
        for (String team : List.of("first-", "second-")) {
            var connection = new Connection(
                    workspaceId,
                    IntegrationKind.OUTLINE,
                    new OutlineConfig("https://docs.example.test", team + suffix));
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            connections.saveAndFlush(connection);
        }

        assertThat(activeConnections.hasActive(workspaceId, IntegrationKind.OUTLINE))
                .isTrue();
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
        WorkFixtures.inWorkspace(
                workspaceId,
                () -> manager.createNativeQuery(
                                "UPDATE connection SET config = config || '{\"retentionDays\": \"many\"}' WHERE id = :id"
                                        + " AND workspace_id = :workspaceId")
                        .setParameter("id", ended.getId())
                        .setParameter("workspaceId", workspaceId)
                        .executeUpdate());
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
        var connection = ConnectionFixtures.slack(workspaceId, new SlackConfig(team, "Engineering", null));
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
        var withoutCredential = connections.saveAndFlush(
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-" + suffix, "Engineering", null)));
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
        var rows = connections.findSummaryRows(
                workspace.getId(), IntegrationKind.linked().collect(Collectors.toSet()));
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(rows)
                .filteredOn(ConnectionRepository.SummaryRow::managedAtProvider)
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactly(app.getId());
        assertThat(rows)
                .filteredOn(row -> IntegrationKind.OUTLINE.equals(row.kind()))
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
        assertThat(session.getStatistics().getEntityCount()).isZero();
    }

    @Test
    void shouldFindEachWorkspaceThatEverHadAConnectionToATeam(@Autowired MessageHistory history) {
        String team = "T-" + UUID.randomUUID();
        var mine = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("ever-" + UUID.randomUUID()));
        var former = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("former-" + UUID.randomUUID()));
        var active = ConnectionFixtures.slack(mine.getId(), new SlackConfig(team, "Engineering", null));
        ConnectionFixtures.reachState(active, ConnectionState.ACTIVE);
        connections.saveAndFlush(active);
        var removed = ConnectionFixtures.slack(former.getId(), new SlackConfig(team, "Engineering", null));
        ConnectionFixtures.reachState(removed, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(removed);

        assertThat(history.findWorkspaceIdsByTeam(List.of(team, "T-unknown")))
                .containsOnlyKeys(team)
                .hasEntrySatisfying(
                        team, ids -> assertThat(ids).containsExactlyInAnyOrder(mine.getId(), former.getId()));
        assertThat(history.findWorkspaceIdsByTeam(List.of())).isEmpty();
    }
}
