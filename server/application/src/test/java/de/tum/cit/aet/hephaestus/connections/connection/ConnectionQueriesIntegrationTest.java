package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.slack.SlackBindings;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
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
    private ConnectionService connectionService;

    @Autowired
    private ConnectionQueries queries;

    @Autowired
    private SlackBindings slack;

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
                mine.getId(),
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
        var former = new Connection(
                mine.getId(),
                IntegrationKind.OUTLINE,
                "team-" + suffix,
                new ConnectionConfig.OutlineConfig("https://docs.example.test", null, null, Set.of()));
        ConnectionFixtures.reachState(former, IntegrationState.UNINSTALLED);
        former.setDisplayName("Former docs");
        former = connections.saveAndFlush(former);
        var foreign = new Connection(
                other.getId(),
                IntegrationKind.SLACK,
                "foreign-" + suffix,
                new ConnectionConfig.SlackConfig("foreign-" + suffix, "Other", null, Set.of()));
        ConnectionFixtures.reachState(foreign, IntegrationState.ACTIVE);
        foreign = connections.saveAndFlush(foreign);

        assertThat(slack.retentionDays(other.getId())).isEqualTo(ConnectionConfig.SlackConfig.DEFAULT_RETENTION_DAYS);
        long foreignId = foreign.getId();
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        assertThat(connections.findSummaryRows(mine.getId()))
                .extracting(ConnectionRepository.SummaryRow::id)
                .containsExactlyInAnyOrder(active.getId(), former.getId());
        assertThat(syncConnections.findForSync(mine.getId(), foreignId)).isEmpty();
        assertThat(syncConnections.holdForSync(mine.getId(), foreignId)).isEmpty();
        var source = new SyncConnections.Source(
                mine.getId(),
                former.getId(),
                IntegrationKind.OUTLINE,
                IntegrationState.UNINSTALLED,
                former.getInstanceKey());
        assertThat(syncConnections.findForSync(mine.getId(), former.getId())).contains(source);
        assertThat(source.toRef())
                .isEqualTo(new IntegrationRef(
                        IntegrationKind.OUTLINE, mine.getId(), former.getInstanceKey(), former.getId()));
        assertThat(syncConnections.holdForSync(mine.getId(), former.getId())).contains(source);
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
                                former.getId(),
                                former.getKind(),
                                former.getState(),
                                former.getConfig(),
                                former.getInstanceKey(),
                                former.getDisplayName()))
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
        assertThat(queries.hasConnectionInState(mine.getId(), IntegrationKind.OUTLINE, IntegrationState.UNINSTALLED))
                .isTrue();
        assertThat(queries.hasConnectionInState(other.getId(), IntegrationKind.OUTLINE, IntegrationState.UNINSTALLED))
                .isFalse();
        assertThat(queries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, mine.getId(), null, foreignId)))
                .isEmpty();
        assertThat(queries.findReferenced(
                        new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), null, active.getId())))
                .isEmpty();
        assertThat(queries.findReferenced(
                                new IntegrationRef(IntegrationKind.OUTLINE, mine.getId(), "wrong-key", former.getId()))
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(former.getId());
        String formerKey = "team-" + suffix;
        assertThat(queries.findByInstanceKey(mine.getId(), IntegrationKind.OUTLINE, formerKey)
                        .map(ConnectionQueries.ConnectionView::id))
                .contains(former.getId());
        assertThat(queries.findByInstanceKey(mine.getId(), IntegrationKind.SLACK, formerKey))
                .isEmpty();
        assertThat(queries.findByInstanceKey(other.getId(), IntegrationKind.OUTLINE, formerKey))
                .isEmpty();
        assertThat(queries.findByInstanceKey(mine.getId(), IntegrationKind.SLACK, "foreign-" + suffix))
                .isEmpty();
        assertThat(session.getStatistics().getEntityCount()).isZero();

        mine.suspend();
        workspaces.saveAndFlush(mine);
        assertThat(slack.findActiveRefs(mine.getId())).isEmpty();
    }

    /** A step can hold its reference while the workspace disconnects the tool and connects another account. */
    @Test
    void shouldNeverFindTheNewConnectionThroughAReferenceToTheOneItReplaced() {
        String suffix = UUID.randomUUID().toString();
        long workspaceId = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("replaced-" + suffix))
                .getId();
        Connection old = slackConnection(workspaceId, "T-OLD-" + suffix);
        IntegrationRef held = old.toRef();
        ConnectionFixtures.reachState(old, IntegrationState.UNINSTALLED);
        connections.saveAndFlush(old);
        Connection replacement = slackConnection(workspaceId, "T-NEW-" + suffix);
        Objects.requireNonNull(entityManager).clear();

        assertThat(queries.findReferenced(held)).hasValueSatisfying(found -> {
            assertThat(found.id()).isEqualTo(old.getId()).isNotEqualTo(replacement.getId());
            assertThat(found.state()).isEqualTo(IntegrationState.UNINSTALLED);
        });
        assertThat(connectionService.findReferenced(held))
                .hasValueSatisfying(found -> assertThat(found.getId()).isEqualTo(old.getId()));
        assertThat(queries.findActive(workspaceId, IntegrationKind.SLACK).map(ConnectionQueries.ConnectionSnapshot::id))
                .contains(replacement.getId());
        assertThat(activeSources
                        .findActiveSource(workspaceId, IntegrationKind.SLACK)
                        .map(ConnectionQueries.ActiveSource::connectionId))
                .contains(replacement.getId());

        // Once the old row is gone, the reference finds nothing.
        connections.deleteById(old.getId());
        connections.flush();
        assertThat(queries.findReferenced(held)).isEmpty();
        assertThat(connectionService.findReferenced(held)).isEmpty();
    }

    private Connection slackConnection(long workspaceId, String team) {
        var connection = new Connection(
                workspaceId,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "Engineering", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldSayWhichConnectionsHaveAStoredCredentialWhateverTheKeysCanRead() {
        String suffix = UUID.randomUUID().toString();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("setup-" + suffix));
        var converter = new CredentialBundleConverter("x".repeat(32));
        // A row from an older version stores the identity of the installation in the credential column.
        var app = new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, "acme", null, Set.of()));
        app.setCredentials(new BearerToken("installation", null), converter);
        app = connections.saveAndFlush(app);
        var withoutCredential = connections.saveAndFlush(new Connection(
                workspace.getId(),
                IntegrationKind.SLACK,
                "T-" + suffix,
                new ConnectionConfig.SlackConfig("T-" + suffix, "Engineering", null, Set.of())));
        var unreadable = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                "team-" + suffix,
                new ConnectionConfig.OutlineConfig("https://docs.example.test", null, null, Set.of()));
        unreadable.setCredentials(new BearerToken("synthetic", null), converter);
        unreadable.markCredentialRotationFailed(Instant.parse("2026-09-01T00:00:00Z"));
        unreadable.changeAttention(Problem.CREDENTIAL_REVOKED);
        unreadable = connections.saveAndFlush(unreadable);

        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        session.clear();
        var rows = connections.findSummaryRows(workspace.getId());
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(rows)
                .filteredOn(ConnectionRepository.SummaryRow::appInstallation)
                .extracting(ConnectionRepository.SummaryRow::id)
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
}
