package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.inbox.FailedEventReplayService;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The end of a connection erases its own source-control data and records the erasure once. */
class ConnectionEndErasureIntegrationTest extends BaseIntegrationTest {
    private static final String GITLAB = "https://gitlab.example.com";

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    private FailedEventReplayService replays;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle service;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private ConnectionErasureStep step;

    @Autowired
    private List<ConnectionDataErasure> owners;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RestoredDisconnects restored;

    @Autowired
    private ItemIndexService items;

    private Scenario scenario;
    private Workspace workspace;
    private long repository;
    private UUID result;
    private UUID feedback;

    @BeforeEach
    void connectGitLabWithReviewedWork() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = scenario.workspace();
        WorkspaceTestFixtures.connectGitLab(connections, workspace, GITLAB);
        repository = monitoredRepository();
        scenario = importedWork(connection(IntegrationKind.GITLAB));
        result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
        feedback = feedbackOn(result);
    }

    /** Work of its own: a workspace holds one item for one piece of work, and the scenario already has an item. */
    private Scenario importedWork(Connection source) {
        return data.onOtherWork(
                scenario,
                scenario.item().getKind(),
                Objects.requireNonNull(scenario.item().getSourceId()) + 1,
                source.getId());
    }

    /** Two connections read one repository. The end of one takes only what it stored itself. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheWorkThatAnotherGitLabConnectionReadsWhenSweepingOrRestoring(boolean restore) {
        long ws = workspace.getId();
        var first = connection(IntegrationKind.GITLAB);
        var peer = new Connection(ws, IntegrationKind.GITLAB, new GitLabConfig(GITLAB, 43L, null));
        ConnectionFixtures.reachState(peer, ConnectionState.ACTIVE);
        connections.saveAndFlush(peer);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, peer.getId(), "group/project", 9001L));
        var registration = new ItemRegistration(ws, new ItemKind("scm.repository"), repository, null);
        long root = items.importRoot(registration, first.getId()).itemId();
        assertThat(items.importRoot(registration, peer.getId()).itemId()).isEqualTo(root);
        var underRoot = data.onWorkUnder(
                scenario, root, Objects.requireNonNull(scenario.item().getSourceId()) + 1);
        long work = Objects.requireNonNull(underRoot.item().getId());
        var kept = data.result(underRoot, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
        var keptFeedback = feedbackOn(kept);
        for (long shared : new long[] {root, work})
            assertThat(readersOf(shared)).containsExactlyInAnyOrder(first.getId(), peer.getId());
        jdbc.update("""
                INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at)
                SELECT gen_random_uuid(),?,source,'same-key','PULL_REQUEST_OPENED',now()
                FROM unnest(ARRAY[?::bigint,?::bigint,NULL]) source
                """, ws, first.getId(), peer.getId());
        jdbc.update("""
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,evidence,evidence_expires_at)
                VALUES (gen_random_uuid(),?,?,'scm.pull_request.opened','v1',now(),'WEBHOOK','{"title":"review"}',now()+interval '1 day')
                """, ws, work);

        if (restore) {
            transactions.executeWithoutResult(
                    status -> assertThat(restored.disconnectAgain(ws, first.getId(), Instant.now()))
                            .isTrue());
            transactions.executeWithoutResult(
                    status -> assertThat(restored.disconnectAgain(ws, first.getId(), Instant.now()))
                            .isFalse());
        } else {
            disconnect(first);
            sweeper.sweepNow();
        }

        assertThat(erasuresOf(first)).isOne();
        assertThat(erasuresOf(peer)).isZero();
        assertThat(connections
                        .findByIdAndWorkspaceId(peer.getId(), ws)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(monitors.findByWorkspaceId(ws))
                .singleElement()
                .satisfies(monitor -> assertThat(monitor.getConnectionId()).isEqualTo(peer.getId()));
        assertThat(repositories.findById(repository)).isPresent();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item WHERE workspace_id=? AND id IN (?,?) AND removed_at IS NULL",
                        Long.class,
                        ws,
                        root,
                        work))
                .containsExactlyInAnyOrder(root, work);
        for (long shared : new long[] {root, work})
            assertThat(readersOf(shared)).containsExactly(peer.getId());
        assertThat(jdbc.queryForList(
                        "SELECT connection_id FROM activity_event WHERE workspace_id=? AND event_key='same-key'",
                        Long.class,
                        ws))
                .containsExactlyInAnyOrder(null, peer.getId());
        assertThat(jdbc.queryForList(
                        "SELECT item_id FROM item_event WHERE workspace_id=? AND evidence->>'title'='review'",
                        Long.class,
                        ws))
                .containsExactly(work);
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", kept)).isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", keptFeedback))
                .isOne();
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", result)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", feedback))
                .isZero();
    }

    @Test
    void shouldEndOnlyTheOpenGitLabEventsWhenTheWorkspaceErasesItsConnection() {
        long id = workspace.getId();
        String subject =
                "gitlab.?connection." + connection(IntegrationKind.GITLAB).getId() + ".issue";
        long queued = StoredEventHandling.stored(inbox, jdbc, id, subject);
        long failed = StoredEventHandling.leased(inbox, jdbc, id, subject);
        assertThat(inbox.dead(failed, 1, "Failure", Duration.ZERO)).isTrue();
        long handled = StoredEventHandling.leased(inbox, jdbc, id, subject);
        assertThat(inbox.complete(handled, 1)).isTrue();
        jdbc.update("UPDATE provider_event SET ended_at = ended_at - interval '1 day' WHERE id = ?", handled);
        long held = StoredEventHandling.leased(inbox, jdbc, id, subject);
        long other = StoredEventHandling.stored(inbox, jdbc, id, "outline.subscription.documents~update");
        long unassigned = StoredEventHandling.stored(inbox, jdbc, null, subject);

        var ended = endAccess();
        assertThat(erasures.eraseDue(id, ended.getId())).isEqualTo(ConnectionErasures.Outcome.DONE);

        assertThat(jdbc.queryForList("""
                SELECT id FROM provider_event WHERE id IN (?,?,?) AND state = 'DONE'
                AND octet_length(payload) = 0 AND leased_until IS NULL AND error_class IS NULL AND ended_at IS NOT NULL
                """, Long.class, queued, held, failed))
                .containsExactlyInAnyOrder(queued, held, failed);
        assertThat(jdbc.queryForList("""
                SELECT id FROM provider_event WHERE id IN (?,?) AND state = 'QUEUED' AND octet_length(payload) > 0
                """, Long.class, other, unassigned)).containsExactlyInAnyOrder(other, unassigned);
        assertThat(count(
                        "SELECT count(*) FROM provider_event WHERE id = ? AND ended_at < clock_timestamp() - interval '23 hours'",
                        handled))
                .as("the retention of a handled event does not start again")
                .isOne();
        ConnectionFixtures.connect(service, connection(IntegrationKind.GITLAB));
        assertThatThrownBy(() -> replays.replayWorkspace(id, failed, 42L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void shouldLeaveTheErasureDueWhenAHandlerHoldsTheEventAndNeedsTheWorkspace() {
        long id = workspace.getId();
        long held = StoredEventHandling.leased(inbox, jdbc, id, "gitlab.?connection.1.member");
        var ended = endAccess();

        var race = meetings.meet(
                Tx.stopping(
                        () -> Objects.requireNonNull(transactions.execute(status -> {
                            assertThat(inbox.claimStep(held, 1, "member")).isTrue();
                            return Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", Long.class, id));
                        })),
                        "INSERT INTO provider_event_step"),
                Tx.running(() -> {
                    sweeper.eraseNow(id, ended.getId());
                    return connection(IntegrationKind.GITLAB).getEraseAfter() != null;
                }));

        assertThat(race.secondWaited()).isFalse();
        assertThat(race.first()).isEqualTo(id);
        assertThat(race.second()).isTrue();
        assertOnlyReviewsErased(ended);
        sweeper.sweepNow();
        assertFinished(ended);
        assertThat(inbox.complete(held, 1)).isFalse();
    }

    @Test
    void shouldResumeAfterAStopBetweenReviewsAndWork() {
        var ended = endAccess();
        var reviews = owners.stream()
                .filter(owner -> owner.covers(ended.getKind()) && owner.rows() == ConnectionDataErasure.Rows.DERIVED)
                .findFirst()
                .orElseThrow();

        // The server stops after the first commit. Only the stored date can start the next pass.
        step.eraseDue(workspace.getId(), ended.getId(), ended.getLifecycleGeneration(), reviews);

        assertOnlyReviewsErased(ended);
        assertThatThrownBy(() -> ConnectionFixtures.connect(service, connection(IntegrationKind.GITLAB)))
                .isInstanceOf(ConnectionDataKeptException.class);
        endAccess();
        assertOnlyReviewsErased(ended);

        sweeper.sweepNow();

        assertFinished(ended);
    }

    @Test
    void shouldKeepTheErasureOfReviewsWhenTheSourceTransactionRollsBack() {
        long event = StoredEventHandling.stored(inbox, jdbc, workspace.getId(), "gitlab.?connection.1.issue");
        var ended = endAccess();
        var schema = PostgreSQLTestContainer.ownerJdbc();
        schema.execute("ALTER TABLE connection_audit ADD CONSTRAINT refuse_erasure CHECK (connection_id <> "
                + ended.getId() + " OR event_type <> 'DATA_ERASED')");
        try {
            sweeper.eraseNow(workspace.getId(), ended.getId());
            assertOnlyReviewsErased(ended);
            assertThat(count(
                            "SELECT count(*) FROM provider_event WHERE id = ? AND state = 'QUEUED' AND octet_length(payload) > 0",
                            event))
                    .isOne();
        } finally {
            schema.execute("ALTER TABLE connection_audit DROP CONSTRAINT refuse_erasure");
        }

        sweeper.sweepNow();

        assertFinished(ended);
    }

    @Test
    void shouldFinishOnceWhenTwoServersEraseTheSameConnection() {
        var ended = endAccess();
        var race = meetings.meet(
                Tx.stopping(
                        () -> erasures.eraseDue(workspace.getId(), ended.getId()),
                        "DELETE FROM result WHERE workspace_id"),
                Tx.running(() -> erasures.eraseDue(workspace.getId(), ended.getId())));

        assertThat(race.secondWaited()).isTrue();
        assertThat(List.of(race.first(), race.second()))
                .containsExactlyInAnyOrder(ConnectionErasures.Outcome.DONE, ConnectionErasures.Outcome.SKIPPED);
        assertFinished(ended);
    }

    private void assertOnlyReviewsErased(Connection ended) {
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", result)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", feedback))
                .isZero();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        assertThat(repositories.findById(repository)).isPresent();
        assertThat(connection(IntegrationKind.GITLAB).getEraseAfter()).isEqualTo(ended.getEraseAfter());
        assertThat(erasuresOf(ended)).isZero();
    }

    private void assertFinished(Connection ended) {
        var stored = connection(IntegrationKind.GITLAB);
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored.getEraseAfter()).isNull();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();
        assertThat(repositories.findById(repository)).isEmpty();
        assertThat(count("SELECT count(*) FROM result WHERE id = ?", result)).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id = ?", feedback))
                .isZero();
        assertThat(erasuresOf(ended)).isOne();
    }

    private Connection endAccess() {
        disconnect(connection(IntegrationKind.GITLAB));
        var ended = connection(IntegrationKind.GITLAB);
        assertThat(ended.getEraseAfter()).isNotNull();
        return ended;
    }

    private void disconnect(Connection connection) {
        service.disconnect(
                connection,
                new Cause("DISCONNECT", "SYSTEM", "test", UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> strategy.kind().equals(connection.getKind()))
                        .findFirst()
                        .orElseThrow());
    }

    private Connection connection(IntegrationKind kind) {
        return connections.findByWorkspaceId(workspace.getId()).stream()
                .filter(candidate -> candidate.getKind().equals(kind))
                .findFirst()
                .orElseThrow();
    }

    private long monitoredRepository() {
        var provider = identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, GITLAB)
                .orElseGet(() -> identityProviders.save(new IdentityProvider(IdentityProviderType.GITLAB, GITLAB)));
        var project = new Repository();
        project.setNativeId(9001L);
        project.setName("project");
        project.setNameWithOwner("group/project");
        project.setHtmlUrl(GITLAB + "/group/project");
        project.setVisibility(Repository.Visibility.PRIVATE);
        project.setDefaultBranch("main");
        project.setCreatedAt(Instant.now());
        project.setUpdatedAt(Instant.now());
        project.setProviderId(Objects.requireNonNull(provider.getId()));
        var saved = repositories.save(project);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, "group/project", 9001L));
        return Objects.requireNonNull(saved.getId());
    }

    private UUID feedbackOn(UUID basis) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feedback (id, workspace_id, review_id, item_id,item_kind, person_account_id, destination, state, body,
                    created_at)
                SELECT ?, workspace_id, review_id, item_id,(SELECT i.kind FROM item i WHERE i.id=result.item_id AND i.workspace_id=result.workspace_id), about_account_id, 'PRACTICE_PAGE', 'READY',
                    'Name the failing case in the test.', now()
                FROM result WHERE id = ?
                """, id, basis);
        jdbc.update("""
                INSERT INTO text_source (id, workspace_id, feedback_id, result_id, person_account_id, ordinal)
                SELECT ?, workspace_id, ?, id, about_account_id, 0 FROM result WHERE id = ?
                """, UUID.randomUUID(), id, basis);
        return id;
    }

    /** The connections that read the import now, or the import above this work. */
    private List<Long> readersOf(long item) {
        return jdbc.query(
                "SELECT connection_id FROM item_reader WHERE workspace_id=? AND item_id=? AND ended_at IS NULL",
                (row, number) -> row.getLong(1),
                workspace.getId(),
                item);
    }

    private long erasuresOf(Connection connection) {
        return count(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'CONNECTION_ERASED' AND refs->>'connectionId' = ?",
                Long.toString(Objects.requireNonNull(connection.getId())));
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
