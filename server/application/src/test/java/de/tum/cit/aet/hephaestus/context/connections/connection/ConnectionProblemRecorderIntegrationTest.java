package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

class ConnectionProblemRecorderIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private ConnectionProblemService recorder;

    private ConnectionProblemQuery problems;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(FixtureSql fixtures, ConnectionProblemService recorder, ConnectionProblemQuery problems) {
        this.recorder = fixtures.asWorkspaceCaller(recorder);
        this.problems = fixtures.asWorkspaceCaller(problems);
    }

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private WorkspaceLifecycleService workspaces;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private SyncConnections syncConnections;

    @Test
    void shouldDeduplicateProblemsAndRecoverOnlyAnExistingIncident() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        var problem = ConnectionProblemType.CREDENTIAL_REFUSED;
        recorder.report(id, workspace, problem, true);
        recorder.report(id, workspace, problem, false);
        recorder.report(id, workspace, problem, false);
        var changes = events.of(ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, id);
        assertThat(changes).hasSize(1);
        assertThat(changes.getFirst().recovered()).isFalse();
        assertThat(problems.isCurrent(changes.getFirst())).isTrue();

        fixtureSql
                .transactionsOf(workspace)
                .executeWithoutResult(tx -> publisher.publishEvent(
                        new ConnectionLifecycleEvent.Activated(id, workspace, IntegrationKind.SLACK)));
        var recovered = events.stream(
                        ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, id)
                .filter(ConnectionProblemChangedEvent::recovered)
                .toList();
        assertThat(recovered).hasSize(1);
        assertThat(problems.isCurrent(changes.getFirst())).isFalse();
        assertThat(problems.isCurrent(recovered.getFirst())).isTrue();
    }

    @Test
    void shouldAlertOnceWhileOnlyTheProjectsWithoutAWebhookChange() {
        Connection connection = active(IntegrationKind.GITLAB);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();

        recorder.reportUnconfirmedWebhooks(connection.fencingToken(), workspace, Set.of(7L, 8L), true);
        recorder.reportUnconfirmedWebhooks(connection.fencingToken(), workspace, Set.of(8L), true);

        var changes = events.of(ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, id);
        assertThat(changes).hasSize(1);
        assertThat(recorder.isCurrent(changes.getFirst())).isTrue();
        assertThat(connections
                        .findByIdAndWorkspaceId(id, workspace)
                        .orElseThrow()
                        .projectsWithoutWebhook())
                .containsExactly(8L);
    }

    @Test
    void shouldShowOnlyTheRefusedCredentialWhenItAlsoKeepsTheWebhookUnconfirmed() {
        Connection connection = active(IntegrationKind.GITLAB);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        recorder.report(id, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false);

        recorder.reportUnconfirmedWebhooks(connection.fencingToken(), workspace, Set.of(), true);

        assertThat(connections
                        .findByIdAndWorkspaceId(id, workspace)
                        .orElseThrow()
                        .getProblems())
                .containsOnlyKeys(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    @Test
    void shouldReportARefusedAppOnceAndEndItWithTheNextToken() {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        Connection connection = connection(IntegrationKind.GITHUB, new GitHubAppConfig(installation, 42L, null));
        recorder.observeInstallation(42L, installation, true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .as("a connection that is not active reports nothing")
                .isEmpty();
        move(connection, ConnectionState.ACTIVE);

        recorder.observeInstallation(42L, installation, false);
        recorder.observeInstallation(42L, installation, true);
        recorder.observeInstallation(42L, installation, true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.PROVIDER_REFUSED);
        recorder.observeInstallation(42L, installation, false);

        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(events.of(
                        ConnectionProblemChangedEvent.class,
                        ConnectionProblemChangedEvent::connectionId,
                        connection.getId()))
                .extracting(ConnectionProblemChangedEvent::problem, ConnectionProblemChangedEvent::recovered)
                .containsExactly(
                        tuple(ConnectionProblemType.PROVIDER_REFUSED, false),
                        tuple(ConnectionProblemType.PROVIDER_REFUSED, true));
    }

    /** The answer to a request can arrive after a person connected again or stored another token. */
    @Test
    void shouldReportNothingAboutTheWebhooksOfAnEarlierStartOrCredential() {
        Connection connection = active(IntegrationKind.GITLAB);
        long workspace = connection.getWorkspaceId();
        ConnectionFencingToken first = connection.fencingToken();
        Connection stored = current(connection);
        stored.setCredentials(new BearerToken("stored", null), converter);
        ConnectionFencingToken second = connections.save(stored).fencingToken();

        recorder.reportUnconfirmedWebhooks(first, workspace, Set.of(), true);
        recorder.observeWebhooks(first, workspace, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();

        recorder.observeWebhooks(second, workspace, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
        recorder.reportUnconfirmedWebhooks(second, workspace, Set.of(), true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactlyInAnyOrder(
                        ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, ConnectionProblemType.WEBHOOK_UNAVAILABLE);

        move(connection, ConnectionState.DISCONNECTED);
        move(connection, ConnectionState.ACTIVE);
        assertThat(current(connection).fencingToken()).isNotEqualTo(second);
        recorder.reportUnconfirmedWebhooks(second, workspace, Set.of(), true);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
    }

    @Test
    void shouldAnnounceThatWebhooksDeliverAgainOnlyForTheActiveConnectionOfTheWorkspace() {
        Connection connection = active(IntegrationKind.GITLAB);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();

        recorder.reportRestoredAccess(connection.fencingToken(), workspace + 1000000);
        assertThat(restored(id)).isEmpty();

        recorder.reportRestoredAccess(connection.fencingToken(), workspace);
        assertThat(restored(id)).singleElement().satisfies(event -> {
            assertThat(event.workspaceId()).isEqualTo(workspace);
            assertThat(event.kind()).isEqualTo(IntegrationKind.GITLAB);
            assertThat(event.initial()).isFalse();
            assertThat(event.readAfter()).isNotNull();
            assertThat(event.generation()).isEqualTo(current(connection).getLifecycleGeneration());
        });
    }

    @Test
    void shouldAnnounceThatWebhooksDeliverAgainWhenTheLastDeliveryProblemEnds() {
        Connection connection = active(IntegrationKind.GITLAB);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        var failures = Set.of(ConnectionProblemType.WEBHOOK_HTTP_ERROR);

        recorder.observeDeliveries(id, workspace, WebhookSet.NONE, failures, true);
        // A webhook without an answer can be the one that failed.
        recorder.observeDeliveries(id, workspace, WebhookSet.NONE, Set.of(), false);
        assertThat(restored(id)).isEmpty();

        recorder.observeDeliveries(id, workspace, WebhookSet.NONE, Set.of(), true);
        recorder.observeDeliveries(id, workspace, WebhookSet.NONE, Set.of(), true);

        assertThat(restored(id)).hasSize(1);
    }

    @Test
    void shouldIgnoreAnOldWebhookCheckAndAnOldTokenAfterAReconnect() {
        var connection = active(IntegrationKind.GITLAB);
        var replacement = new ConnectionCredentialsReplacedEvent(
                connection.getId(),
                connection.getWorkspaceId(),
                connection.getKind(),
                ConnectionProblemType.CREDENTIAL_REFUSED,
                Instant.EPOCH.plusSeconds(1));
        var checked = Instant.now();
        recorder.reportRestoredAccess(replacement);
        assertThat(restored(connection.getId()))
                .singleElement()
                .satisfies(event -> assertThat(event.readAfter())
                        .as("a sync between the replacement and the end of the check misses what no webhook delivered")
                        .isAfterOrEqualTo(checked));
        fixtureSql.transactionsOf(connection.getWorkspaceId()).executeWithoutResult(tx -> {
            var stored = current(connection);
            stored.end();
            stored.connect(Instant.EPOCH.plusSeconds(2));
        });
        recorder.reportRestoredAccess(connection.fencingToken(), connection.getWorkspaceId());
        recorder.reportRestoredAccess(replacement);
        assertThat(restored(connection.getId())).hasSize(1);
    }

    @Test
    void shouldAnnounceThatWebhooksDeliverAgainWhenATokenWasRenewedDuringTheCheck() {
        var connection = active(IntegrationKind.GITLAB);
        var checked = connection.fencingToken();
        var stored = current(connection);
        stored.setCredentials(new BearerToken("renewed", null), converter);
        connections.save(stored);
        assertThat(current(connection).fencingToken()).isNotEqualTo(checked);

        recorder.reportRestoredAccess(checked, connection.getWorkspaceId());

        assertThat(restored(connection.getId())).hasSize(1);
    }

    @Test
    void shouldReadOnceWhenTheProviderAcceptsTheSameTokenAgain() {
        var connection = active(IntegrationKind.GITLAB);
        refuse(connection);
        for (int attempt = 0; attempt < 2; attempt++)
            recorder.observeCredential(connection.getWorkspaceId(), connection.fencingToken(), Instant.MAX, false);
        assertThat(restored(connection.getId())).hasSize(1);
    }

    private List<ConnectionAccessRestoredEvent> restored(long connectionId) {
        return events.of(
                ConnectionAccessRestoredEvent.class, ConnectionAccessRestoredEvent::connectionId, connectionId);
    }

    @Test
    void shouldNotReadAnotherWorkspaceOrPersistARolledBackIncident() {
        Connection connection = connection();
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        assertThat(problems.isCurrent(new ConnectionProblemChangedEvent(
                        id,
                        workspace + 1000000,
                        IntegrationKind.SLACK,
                        ConnectionProblemType.CREDENTIAL_REFUSED,
                        false,
                        0L,
                        Instant.now())))
                .isFalse();
        assertThat(connections
                        .findByIdAndWorkspaceId(id, workspace)
                        .orElseThrow()
                        .getProblemsRevision())
                .isZero();
        fixtureSql.transactionsOf(workspace).executeWithoutResult(tx -> {
            recorder.report(id, workspace, ConnectionProblemType.CREDENTIAL_REFUSED, false);
            tx.setRollbackOnly();
        });
        assertThat(ConnectionFixtures.problemsOf(
                        connections.findByIdAndWorkspaceId(id, workspace).orElseThrow()))
                .isEmpty();
        var change = events.stream(ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, id)
                .findFirst()
                .orElseThrow();
        assertThat(problems.isCurrent(change)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLACK", "OUTLINE"})
    void shouldWarnAboutTheStoredTokenOnlyAndClearWhenTheProviderAcceptsIt(IntegrationKind kind) {
        Connection connection = active(kind);
        long workspace = connection.getWorkspaceId();

        observe(kind, workspace, "earlier", true);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();

        observe(kind, workspace, "stored", true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);

        observe(kind, workspace, "stored", false);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
    }

    @Test
    void shouldRecordARefusalOnlyForTheCredentialThatMadeTheCall() {
        Connection connection = active(IntegrationKind.OUTLINE);
        long workspace = connection.getWorkspaceId();
        ConnectionFencingToken first = connection.fencingToken();
        // The same text, stored again, is another credential.
        Connection stored = current(connection);
        stored.setCredentials(new BearerToken("stored", null), converter);
        ConnectionFencingToken second = connections.save(stored).fencingToken();
        assertThat(second).isNotEqualTo(first);

        observe(workspace, first, Instant.now(), true);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();

        observe(workspace, second, Instant.now(), true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    @Test
    void shouldEndARefusalOnlyWithACallThatBeganAfterIt() {
        Connection connection = active(IntegrationKind.OUTLINE);
        long workspace = connection.getWorkspaceId();
        ConnectionFencingToken fencingToken = connection.fencingToken();
        Instant beforeTheRefusal = Instant.now().minusSeconds(1);
        observe(workspace, fencingToken, Instant.now(), true);

        observe(workspace, fencingToken, beforeTheRefusal, false);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);

        observe(workspace, fencingToken, Instant.now().plusSeconds(1), false);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
    }

    @Test
    void shouldReportTheEndOfAConnectionThatAlreadyHadAWarning() {
        Connection connection = active(IntegrationKind.SLACK);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        observe(IntegrationKind.SLACK, workspace, "stored", true);

        recorder.reportEnded(id, workspace);

        var changes = events.of(ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, id);
        assertThat(changes).hasSize(2).noneMatch(ConnectionProblemChangedEvent::recovered);
        assertThat(problems.isCurrent(changes.getFirst())).isFalse();
        assertThat(problems.isCurrent(changes.getLast())).isTrue();
    }

    /** As the call of a workspace's job or request tells it. */
    private void observe(long workspace, ConnectionFencingToken token, Instant began, boolean refused) {
        OrganizationJobs.workspace(workspace).run(() -> recorder.observeCredential(workspace, token, began, refused));
    }

    private void observe(IntegrationKind kind, long workspace, String token, boolean refused) {
        OrganizationJobs.workspace(workspace).run(() -> recorder.observeCredential(kind, workspace, token, refused));
    }

    private Connection active(IntegrationKind kind) {
        Connection connection = connection(
                kind,
                switch (kind.name()) {
                    case "SLACK" -> new SlackConfig("T1", "Problem test");
                    case "GITLAB" -> new GitLabConfig("https://gitlab.example.com", 42L, null);
                    default -> new OutlineConfig("https://wiki.example.com", "wiki-team");
                });
        connection.setCredentials(new BearerToken("stored", null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.save(connection);
    }

    @Test
    void shouldWithdrawAPendingAlertWhenTheConnectionStops() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        var alert = refuse(connection);
        assertThat(problems.isCurrent(alert)).isTrue();

        move(connection, ConnectionState.DISCONNECTED);

        assertThat(problems.isCurrent(alert)).isFalse();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
    }

    @Test
    void shouldKeepEachProblemUntilItsOwnEnd() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        var webhook = report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        var refused = refuse(connection);
        var suspended = report(connection, ConnectionProblemType.PROVIDER_SUSPENDED);

        assertThat(List.of(webhook, refused, suspended)).allMatch(problems::isCurrent);
        assertThat(problemOf(connection).orElseThrow().type()).isEqualTo(ConnectionProblemType.PROVIDER_SUSPENDED);

        end(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        assertThat(problems.isCurrent(suspended)).isFalse();
        assertThat(problems.isCurrent(refused)).isTrue();
        assertThat(problemOf(connection).orElseThrow().type()).isEqualTo(ConnectionProblemType.CREDENTIAL_REFUSED);

        end(connection, ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(problems.isCurrent(webhook)).isTrue();
        assertThat(problemOf(connection).orElseThrow().type()).isEqualTo(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

        // The next report of the same type is another incident, so the alert about the first one stays withdrawn.
        var again = refuse(connection);
        assertThat(problems.isCurrent(refused)).isFalse();
        assertThat(problems.isCurrent(again)).isTrue();
    }

    /** The end of a suspension starts a sync, so a report that changes nothing must publish nothing. */
    @Test
    void shouldAnnounceTheEndOfASuspensionOnceAndOnlyWhileTheConnectionIsActive() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        end(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        report(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        report(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        end(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        end(connection, ConnectionProblemType.PROVIDER_SUSPENDED);
        assertThat(restored(connection.getId()))
                .extracting(ConnectionAccessRestoredEvent::initial)
                .containsExactly(true);

        move(connection, ConnectionState.DISCONNECTED);
        recorder.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.PROVIDER_SUSPENDED, false);
        recorder.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.PROVIDER_SUSPENDED, true);

        assertThat(restored(connection.getId())).hasSize(1);
    }

    @Test
    void shouldEndEachProblemOfAConnectionThatIsActivatedAgain() {
        Connection connection = connection();
        report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        refuse(connection);

        fixtureSql
                .transactionsOf(connection.getWorkspaceId())
                .executeWithoutResult(tx -> publisher.publishEvent(new ConnectionLifecycleEvent.Activated(
                        connection.getId(), connection.getWorkspaceId(), IntegrationKind.SLACK)));

        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(events.stream(
                                ConnectionProblemChangedEvent.class,
                                ConnectionProblemChangedEvent::connectionId,
                                connection.getId())
                        .filter(ConnectionProblemChangedEvent::recovered)
                        .map(ConnectionProblemChangedEvent::problem))
                .containsExactlyInAnyOrder(
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE, ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    /** The activation announces the access itself, and a second announcement would ask for a second sync. */
    @Test
    void shouldAnnounceNoAccessOfItsOwnWhenAnActivationEndsASuspension() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        report(connection, ConnectionProblemType.PROVIDER_SUSPENDED);

        fixtureSql
                .transactionsOf(connection.getWorkspaceId())
                .executeWithoutResult(tx -> publisher.publishEvent(new ConnectionLifecycleEvent.Activated(
                        connection.getId(), connection.getWorkspaceId(), IntegrationKind.SLACK)));

        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(restored(connection.getId())).isEmpty();
    }

    @Test
    void shouldNotSendAnAlertThatWasReportedAfterTheConnectionStopped() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        move(connection, ConnectionState.DISCONNECTED);

        var late = report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE);

        assertThat(problems.isCurrent(late)).isFalse();
    }

    @Test
    void shouldKeepTheAlertOfAConnectionThatTheProviderEnded() {
        Connection connection = connection();
        move(connection, ConnectionState.DISCONNECTED);

        assertThat(problems.isCurrent(refuse(connection))).isTrue();
    }

    @Test
    void shouldWithdrawTheAlertOfAConnectionThatAnotherOneReplaced() {
        Connection ended = connection();
        move(ended, ConnectionState.DISCONNECTED);
        var alert = refuse(ended);
        String team = "T" + UUID.randomUUID();
        Connection replacement = connections.save(
                ConnectionFixtures.slack(ended.getWorkspaceId(), new SlackConfig(team, "Replacement")));
        assertThat(problems.isCurrent(alert)).isTrue();

        move(replacement, ConnectionState.ACTIVE);
        assertThat(problems.isCurrent(alert)).isFalse();

        fixtureSql
                .transactionsOf(ended.getWorkspaceId())
                .executeWithoutResult(tx -> workspaces.suspendWorkspace(workspaceRepository
                        .findById(ended.getWorkspaceId())
                        .orElseThrow()
                        .getWorkspaceSlug()));
        assertThat(problems.isCurrent(alert)).isFalse();
    }

    @Test
    void shouldSayWhenAProblemStartedAndForgetItWithTheProblem() {
        Connection connection = connection();
        move(connection, ConnectionState.ACTIVE);
        var refused = refuse(connection);

        var problem = problemOf(connection).orElseThrow();
        assertThat(problem.type()).isEqualTo(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(problem.action()).isEqualTo(ConnectionProblemAction.RECONNECT);
        // PostgreSQL keeps microseconds.
        assertThat(problem.since()).isCloseTo(refused.occurredAt(), within(1, ChronoUnit.MILLIS));

        end(connection, refused.problem());
        assertThat(problemOf(connection)).isEmpty();
    }

    @Test
    void shouldOfferNoOperationForAConnectionThatEnded() {
        Connection connection = connection();
        move(connection, ConnectionState.DISCONNECTED);
        var alert = refuse(connection);

        assertThat(problemOf(connection)).isEmpty();
        // The email about an app that Slack removed still says what to do.
        assertThat(problems.findAction(alert)).contains(ConnectionProblemAction.RECONNECT);
    }

    private Optional<ConnectionProblem> problemOf(Connection connection) {
        var problem = connections.findSummaryRows(connection.getWorkspaceId(), Set.of(connection.getKind())).stream()
                .filter(row -> row.id() == connection.getId())
                .findFirst()
                .map(ConnectionRepository.SummaryRow::problem);
        // A sync asks only whether there is one.
        assertThat(WorkFixtures.inWorkspace(
                        connection.getWorkspaceId(),
                        () -> syncConnections.hasProblem(connection.getWorkspaceId(), connection.getId())))
                .isEqualTo(problem.isPresent());
        return problem;
    }

    private ConnectionProblemChangedEvent refuse(Connection connection) {
        return report(connection, ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    private ConnectionProblemChangedEvent report(Connection connection, ConnectionProblemType problem) {
        recorder.report(connection.getId(), connection.getWorkspaceId(), problem, false);
        return events.of(
                        ConnectionProblemChangedEvent.class,
                        ConnectionProblemChangedEvent::connectionId,
                        connection.getId())
                .getLast();
    }

    private void end(Connection connection, ConnectionProblemType problem) {
        recorder.report(connection.getId(), connection.getWorkspaceId(), problem, /* recovered */ true);
    }

    private void move(Connection connection, ConnectionState next) {
        fixtureSql
                .transactionsOf(connection.getWorkspaceId())
                .executeWithoutResult(tx -> ConnectionFixtures.reachState(current(connection), next));
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private Connection connection() {
        return connection(IntegrationKind.SLACK, new SlackConfig("T1", "Problem test"));
    }

    private Connection connection(IntegrationKind kind, ConnectionConfig config) {
        String suffix = UUID.randomUUID().toString();
        var owner = persistUser("problem-" + suffix);
        var workspace = createWorkspace("problem-" + suffix, "Problem test", "problem-org", AccountType.ORG, owner);
        return connections.save(
                config instanceof SlackConfig slack
                        ? ConnectionFixtures.slack(workspace.getId(), slack)
                        : new Connection(workspace.getId(), kind, config));
    }
}
