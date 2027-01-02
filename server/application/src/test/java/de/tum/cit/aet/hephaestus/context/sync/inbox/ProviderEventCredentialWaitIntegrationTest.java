package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore.Claimed;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** An event that fails while the provider refuses the credential of its connection waits for a working one. */
class ProviderEventCredentialWaitIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(5);

    /** Outline is off in the context of the integration tests, so its server claims no event of Outline. */
    private static final ProviderEventHandlerResolver OUTLINE_SERVER = StoredEventHandling.dispatcher(
            new ProviderEventHandlerRegistry(List.of(
                    StoredEventHandling.handler(new EventTypeKey(IntegrationKind.OUTLINE, "document"), attempt -> {}))),
            List.of(new OutlineSubjectParser()));

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventRepository events;

    @Autowired
    private ProviderEventErrorHandler failures;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventConsumerProperties properties;

    @Autowired
    private ProviderEventDispatch dispatch;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
        // The receiver, the consumer and the sync call these in the organization of the event. Only a scheduled pass
        // and
        // the gauges start without one.
        store = fixtureSql.asCaller(StoredEventHandling.asConsumer(store));
        failures = fixtureSql.asCaller(StoredEventHandling.asConsumer(failures));
        problems = fixtureSql.asWorkspaceCaller(problems);
        events = StoredEventHandling.asConsumer(events);
        storedEvents = StoredEventHandling.asConsumer(storedEvents);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "GITHUB", "SLACK", "OUTLINE"})
    void shouldKeepTheEventUnspentUntilTheProviderAcceptsACredential(IntegrationKind kind) {
        var connection = connected(kind);
        long event = stored(connection, "first");
        refuse(connection);

        failures.handleFailure(claim(event), unauthorized());

        assertThat(row(event))
                .containsEntry("state", "QUEUED")
                .containsEntry("attempt", 0)
                .containsEntry("failures", 0)
                .containsEntry("waits", true);
        assertThat(claim()).isEmpty();
        fixtureRows.update("UPDATE provider_event SET received_at = now() - interval '1 hour' WHERE id = ?", event);
        assertThat(oldestDue(kind)).as("the connection shows the problem").isZero();

        accept(connection);

        assertThat(oldestDue(kind)).isGreaterThanOrEqualTo(3600);
        var again = claim(event);
        assertThat(again.failures()).isZero();
        assertThat(row(event)).containsEntry("waits", false);
        assertThat(store.complete(event, again.leaseEpoch())).isTrue();
    }

    @Test
    void shouldKeepTheSameDeliveryIndependentForTwoConnectionsOnOneServer() {
        var first = connected(IntegrationKind.GITLAB);
        var second = new Connection(
                first.getWorkspaceId(),
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.example.org", 99L, null));
        ConnectionFixtures.reachState(second, ConnectionState.ACTIVE);
        connections.saveAndFlush(second);
        long waiting = stored(first, "shared");
        refuse(first);
        failures.handleFailure(claim(waiting), unauthorized());
        var peer = arrival(second, "shared", "other");
        assertThat(store.store(List.of(peer))).isOne();
        assertThat(store.store(List.of(peer))).isZero();
        var leased = claim().orElseThrow();
        assertThat(leased.event().details().connectionId()).isEqualTo(second.getId());
        fixtureSql
                .transactionsOf(first.getWorkspaceId())
                .executeWithoutResult(status -> events.endForDisconnect(
                        first.getWorkspaceId(), first.getKind().path(), first.getId()));
        assertThat(row(waiting)).containsEntry("state", "DONE");
        assertThat(store.complete(leased.id(), leased.leaseEpoch())).isTrue();
    }

    @Test
    void shouldTryALaterEventOfTheScopeAndKeepTheOrderAfterTheWait() {
        var connection = connected(IntegrationKind.GITLAB);
        long first = stored(connection, "first");
        long second = stored(connection, "second");
        refuse(connection);
        failures.handleFailure(claim(first), unauthorized());

        // It may need nothing from the provider, such as the removal of a member.
        failures.handleFailure(claim(second), unauthorized());
        assertThat(claim()).isEmpty();

        accept(connection);
        assertThat(store.complete(first, claim(first).leaseEpoch())).isTrue();
        assertThat(store.complete(second, claim(second).leaseEpoch())).isTrue();
    }

    /** During an update, a server from before the wait leases a waiting event and leaves the mark. */
    @Test
    void shouldLeaveTheScopeToAWaitingEventThatAnotherServerLeased() {
        var connection = connected(IntegrationKind.GITLAB);
        long first = stored(connection, "first");
        stored(connection, "second");
        refuse(connection);
        var claimed = claim(first);
        fixtureRows.update("UPDATE provider_event SET credential_wait_started_at = now() WHERE id = ?", claimed.id());

        assertThat(claim()).isEmpty();
    }

    @Test
    void shouldCountTheFailureWhenTheCredentialIsNotRefused() {
        var gitLab = connected(IntegrationKind.GITLAB);
        var slack = connection(gitLab.getWorkspaceId(), IntegrationKind.SLACK);
        long event = stored(gitLab, "counted");
        refuse(slack);
        refuse(connected(IntegrationKind.GITLAB));

        assertThat(failures.handleFailure(claim(event), unauthorized())).isTrue();

        assertThat(row(event))
                .containsEntry("state", "QUEUED")
                .containsEntry("failures", 1)
                .containsEntry("waits", false);
    }

    @Test
    void shouldRetryAfterAnOutageAndForgetItsWindowWhenTheEventThenWaits() {
        var connection = connected(IntegrationKind.GITLAB);
        long event = stored(connection, "outage");
        refuse(connection);

        failures.handleFailure(claim(event), answer(503));

        assertThat(row(event)).containsEntry("state", "QUEUED").containsEntry("waits", false);
        fixtureRows.update(
                "UPDATE provider_event SET available_at = now(), lock_wait_started_at = now() WHERE id = ?", event);

        failures.handleFailure(claim(event), unauthorized());

        assertThat(row(event)).containsEntry("waits", true);
        assertThat(fixtureRows.queryForMap(
                        "SELECT transient_since, lock_wait_started_at FROM provider_event WHERE id = ?", event))
                .containsEntry("transient_since", null)
                .containsEntry("lock_wait_started_at", null);
    }

    @Test
    void shouldEndAnEventThatDoesNotParseAlsoWhileTheCredentialIsRefused() {
        var connection = connected(IntegrationKind.GITLAB);
        long event = stored(connection, "broken");
        refuse(connection);

        failures.handleFailure(claim(event), new PayloadParsingException("broken"));

        assertThat(row(event)).containsEntry("state", "DEAD");
    }

    @Test
    void shouldRetryARemovalNoticeAlsoWhileTheCredentialIsRefused() {
        var connection = connected(IntegrationKind.SLACK);
        store.store(List.of(new Arrival(
                connection.getWorkspaceId(),
                IntegrationKind.SLACK,
                "slack.T1.workspace.app_uninstalled",
                "notice",
                true,
                ProviderEvents.details(),
                new byte[0])));
        refuse(connection);
        var notice = claim().orElseThrow();

        assertThat(failures.handleFailure(notice, unauthorized())).isTrue();

        assertThat(row(notice.id())).containsEntry("failures", 1).containsEntry("waits", false);
    }

    @Test
    void shouldEndTheWaitWhenTheConnectionEnds() {
        var connection = connected(IntegrationKind.GITLAB);
        long event = stored(connection, "disconnected");
        refuse(connection);
        failures.handleFailure(claim(event), unauthorized());
        assertThat(claim()).isEmpty();

        String refusal = fixtureRows.queryForObject(
                "SELECT CAST(problems AS text) FROM connection WHERE id = ?", String.class, connection.getId());
        var current = connections.findById(connection.getId()).orElseThrow();
        ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(current);
        // The removal of our access at the provider can meet the refusal too.
        fixtureRows.update(
                "UPDATE connection SET problems = CAST(? AS jsonb) WHERE id = ?", refusal, connection.getId());

        assertThat(claim(event).id()).isEqualTo(event);
    }

    @Test
    void shouldLeaveBusyEventsForTheNextRetentionPassWhenAnErasureHoldsThem() {
        var slack = connected(IntegrationKind.SLACK);
        long failed = stored(slack, "failed");
        assertThat(store.dead(failed, claim(failed).leaseEpoch(), "Failure", Duration.ZERO))
                .isTrue();
        long credential = stored(slack, "credential");
        refuse(slack);
        failures.handleFailure(claim(credential), unauthorized());
        long resume = stored(slack, "resume");
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", slack.getWorkspaceId());
        Instant cutoff = Instant.now().plusSeconds(3600);

        var meeting = meetings.meet(
                Tx.stopping(
                        () -> Objects.requireNonNull(transactions.execute(status -> fixtureRows.queryForList(
                                "SELECT id FROM provider_event WHERE workspace_id = ? ORDER BY id FOR UPDATE",
                                Long.class,
                                slack.getWorkspaceId()))),
                        "ORDER BY id FOR UPDATE"),
                Tx.running(() -> {
                    assertThat(store.deleteEnded(cutoff, cutoff)).isZero();
                    return store.deleteWaiting(cutoff);
                }));

        assertThat(meeting.secondWaited()).isFalse();
        assertThat(meeting.first()).containsExactly(failed, credential, resume);
        assertThat(meeting.second()).isEqualTo(new ProviderEventStore.Expired(0, 0));
        assertThat(store.deleteEnded(cutoff, cutoff)).isOne();
        assertThat(store.deleteWaiting(cutoff)).isEqualTo(new ProviderEventStore.Expired(1, 1));
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteAnEventThatWaitedForTheRetentionOfAFailedEvent() {
        var connection = connected(IntegrationKind.GITLAB);
        var ids = new ArrayList<Long>();
        for (String name : List.of("expired", "recent", "replayed")) ids.add(stored(connection, name));
        refuse(connection);
        for (long id : ids) failures.handleFailure(claim(id), unauthorized());
        long due = stored(connection, "due");
        long retention = properties.failedEventRetention().toSeconds();
        age(ids.get(0), retention + 3600);
        age(ids.get(1), retention - 3600);
        age(ids.get(2), retention + 3600);
        age(due, retention + 3600);
        fixtureRows.update("UPDATE provider_event SET replayed_at = now() WHERE id = ?", ids.get(2));

        fixtureSql.first().bind().run(consumer::deleteEnded);

        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event ORDER BY id", Long.class))
                .containsExactly(ids.get(1), ids.get(2), due);
    }

    @UnboundEntryPoint
    @Test
    void shouldDeleteAnEventThatWaitedAsLongForTheResumeOfItsWorkspaceButNeverARemoval() {
        var suspended = connected(IntegrationKind.SLACK);
        long expired = stored(suspended, "expired");
        long recent = stored(suspended, "recent");
        assertThat(store.store(List.of(new Arrival(
                        suspended.getWorkspaceId(),
                        IntegrationKind.SLACK,
                        "slack.T1.D9.message_im",
                        "deletion",
                        true,
                        ProviderEvents.details(),
                        new byte[0]))))
                .isOne();
        long active = stored(connected(IntegrationKind.GITLAB), "active");
        long retention = properties.failedEventRetention().toSeconds();
        fixtureRows.update(
                "UPDATE provider_event SET received_at = now() - make_interval(secs => ?) WHERE id <> ?",
                retention + 3600,
                recent);
        age(recent, retention - 3600);
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getWorkspaceId());

        fixtureSql.first().bind().run(consumer::deleteEnded);

        assertThat(fixtureRows.queryForList("SELECT id FROM provider_event ORDER BY id", Long.class))
                .doesNotContain(expired)
                .contains(recent, active)
                .hasSize(3);
    }

    /** Every waiting event is due at once when the credential works again. */
    @Test
    void shouldGiveOtherWorkspacesTheirTurnWhenManyEventsStopWaiting() {
        var busy = connected(IntegrationKind.GITLAB);
        fixtureRows.update("""
                INSERT INTO provider_event
                  (workspace_id, connection_id, provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures,
                   lease_epoch, credential_wait_started_at, received_at, available_at)
                SELECT ?, ?, 'gitlab', 'gitlab.?connection.7.note', NULL, 'busy:' || n, 'event-' || n, '{}'::bytea, 'QUEUED', 0, 0,
                       1, now(), now() - interval '1 day', now() - interval '1 day' FROM generate_series(1, 3000) n
                """, busy.getWorkspaceId(), busy.getId());
        refuse(busy);
        // Only the owner of a table can tell the planner its size. PostgreSQL ignores ANALYZE from another role.
        PostgreSQLTestContainer.ownerJdbc().execute("ANALYZE provider_event");
        LoggerFactory.getLogger(getClass())
                .info(
                        "Claim plan with waiting events\n{}",
                        String.join(
                                "\n",
                                StoredEventHandling.explainClaim(
                                        jdbc, List.of("gitlab"), List.of("GITLAB/note"), LEASE, false)));
        assertThat(claim()).isEmpty();
        accept(busy);
        var quiet = connected(IntegrationKind.GITLAB);
        stored(quiet, "quiet");

        var slots = new ProviderEventClaimers.Slots(8, resolver);
        var served = new ArrayList<Long>();
        for (int slot = 0; slot < 8; slot++) {
            slots.claim(store, LEASE)
                    .map(ProviderEventStore.Assignment::event)
                    .map(Claimed::workspaceId)
                    .ifPresent(served::add);
        }

        assertThat(served.subList(0, 3)).contains(quiet.getWorkspaceId());
    }

    @ParameterizedTest
    @CsvSource({"5, false, false", "7, false, true", "7, true, false"})
    void shouldRespondOnlyForSixHoursAfterTheReceiptOrTheReplay(int hours, boolean replayed, boolean tooLate) {
        var connection = connected(IntegrationKind.GITLAB);
        long event = stored(connection, "aged");
        age(event, Duration.ofHours(hours).toSeconds());
        if (replayed) fixtureRows.update("UPDATE provider_event SET replayed_at = now() WHERE id = ?", event);
        var answer = new AtomicReference<Boolean>();

        var service = new AtomicReference<Boolean>();

        StoredEventHandling.dispatch(
                dispatch,
                claim(event),
                StoredEventHandling.handler(new EventTypeKey(IntegrationKind.GITLAB, "note"), attempt -> {
                    answer.set(attempt.isTooLateToRespond());
                    service.set(storedEvents.isTooLateToRespond());
                }));

        assertThat(answer.get()).isEqualTo(tooLate);
        assertThat(service.get()).as("a service without the attempt").isEqualTo(tooLate);
        assertThat(storedEvents.isTooLateToRespond()).as("a sync").isFalse();
        assertThat(EventSteps.untracked().isTooLateToRespond()).isFalse();
    }

    @Test
    void shouldKeepTheVerifiedConnectionAndTraceWhenTheInboxClaimsAnEvent() {
        var connection = connected(IntegrationKind.GITLAB);
        var sender = new ProviderEvent.Webhook(
                "https://gitlab.example.org",
                connection.getWorkspaceId(),
                connection.getId(),
                42,
                UUID.randomUUID(),
                UUID.randomUUID(),
                99L,
                connection.getLifecycleGeneration());
        var details = new ProviderEvent.Details(
                null, sender.serverUrl(), sender, List.of(), Map.of("traceparent", "parent"), sender.connectionId());
        var delivery = new Arrival(
                sender.workspaceId(),
                IntegrationKind.GITLAB,
                "gitlab.?connection." + sender.connectionId() + ".note",
                "verified",
                false,
                details,
                "{}".getBytes(StandardCharsets.UTF_8));
        assertThat(store.store(List.of(delivery))).isOne();

        var event = claim().orElseThrow().event();
        assertThat(event.details()).isEqualTo(details);
        assertThat(event.subject()).isEqualTo(delivery.subject());
        var receivedAt = fixtureRows.queryForObject(
                "SELECT received_at FROM provider_event WHERE workspace_id = ? AND delivery_key = 'verified'",
                (row, index) -> row.getTimestamp(1).toInstant(),
                sender.workspaceId());
        assertThat(event.receivedAt()).isEqualTo(receivedAt);
    }

    @Test
    void shouldEndOnlyTheOpenEventsOfOneItemAndKeepNoPayload() {
        var connection = connected(IntegrationKind.SLACK);
        var other = connected(IntegrationKind.SLACK);
        long queued = stored(connection, "queued", "D9/100.1");
        long dead = stored(connection, "dead", "D9/100.1");
        long done = stored(connection, "done", "D9/100.1");
        long next = stored(connection, "next", "D9/100.2");
        long foreign = stored(other, "foreign", "D9/100.1");
        fixtureRows.update(
                "UPDATE provider_event SET state = 'DEAD', ended_at = now(), error_class = 'x' WHERE id = ?", dead);
        fixtureRows.update("UPDATE provider_event SET state = 'DONE', ended_at = now() WHERE id = ?", done);

        assertThat(storedEvents.endAbout(connection.getWorkspaceId(), IntegrationKind.SLACK, null, "message:D9/100.1"))
                .isEqualTo(2);

        for (long ended : List.of(queued, dead)) {
            assertThat(row(ended)).containsEntry("state", "DONE").containsEntry("bytes", 0);
        }
        for (long kept : List.of(done, next, foreign))
            assertThat(row(kept)).extractingByKey("bytes").isNotEqualTo(0);
        assertThat(row(next)).containsEntry("state", "QUEUED");
        assertThat(row(foreign)).containsEntry("state", "QUEUED");
        assertThat(store.replay(connection.getWorkspaceId(), dead, 42L)).isEmpty();
        assertThat(store.store(List.of(arrival(connection, "queued", "D9/100.1"))))
                .as("a repeated delivery")
                .isZero();
    }

    @Test
    void shouldNameOnlyTheOpenEventsOfTheSameItemAndWorkspaceAroundAnEvent() {
        var connection = connected(IntegrationKind.SLACK);
        var other = connected(IntegrationKind.SLACK);
        stored(other, "foreign before", "D9/100.1");
        long earlier = stored(connection, "earlier", "D9/100.1");
        long event = stored(connection, "event", "D9/100.1");
        long later = stored(connection, "later", "D9/100.1");
        long last = stored(connection, "last", "D9/100.1");
        stored(connection, "another item", "D9/100.2");
        stored(other, "foreign after", "D9/100.1");
        fixtureRows.update("UPDATE provider_event SET payload = delivery_key::bytea");

        assertThat(events.hasEarlierOpen(event)).isTrue();
        assertThat(texts(events.laterOpenPayloads(event))).containsExactly("later", "last");

        for (String state : List.of("DEAD", "DONE")) {
            fixtureRows.update(
                    "UPDATE provider_event SET state = ?, ended_at = now(), error_class = ? WHERE id IN (?, ?)",
                    state,
                    "DEAD".equals(state) ? "x" : null,
                    earlier,
                    last);
            assertThat(events.hasEarlierOpen(event)).as(state).isFalse();
            assertThat(texts(events.laterOpenPayloads(event))).as(state).containsExactly("later");
        }
        fixtureRows.update("UPDATE provider_event SET about = '{}' WHERE id IN (?, ?)", event, later);
        assertThat(events.hasEarlierOpen(later)).isFalse();
        assertThat(events.laterOpenPayloads(event)).isEmpty();
    }

    private static List<String> texts(List<byte[]> payloads) {
        return payloads.stream()
                .map(payload -> new String(payload, StandardCharsets.UTF_8))
                .toList();
    }

    @Test
    void shouldLetNoHandlerWriteAfterItsEventWasEnded() {
        var connection = connected(IntegrationKind.SLACK);
        long event = stored(connection, "leased", "D9/100.1");
        var claimed = claim(event);

        storedEvents.endAbout(connection.getWorkspaceId(), IntegrationKind.SLACK, null, "message:D9/100.1");

        assertThatThrownBy(() -> store.claimStep(event, claimed.leaseEpoch(), "slack.message"))
                .isInstanceOf(ProviderEventFenceException.class);
        assertThat(store.complete(event, claimed.leaseEpoch())).isFalse();
        assertThat(row(event)).containsEntry("state", "DONE").containsEntry("bytes", 0);
    }

    private Connection connected(IntegrationKind kind) {
        String name = "wait-" + UUID.randomUUID();
        return fixtureSql
                .first()
                .bind()
                .call(() -> connection(
                        Objects.requireNonNull(workspaces
                                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name))
                                .getId()),
                        kind));
    }

    private Connection connection(long workspaceId, IntegrationKind kind) {
        var connection = switch (kind.name()) {
            case "GITHUB" -> new Connection(workspaceId, kind, new GitHubPatConfig(null));
            case "GITLAB" ->
                new Connection(workspaceId, kind, new GitLabConfig("https://gitlab.example.org", 42L, null));
            case "SLACK" -> ConnectionFixtures.slack(workspaceId, new SlackConfig("T" + workspaceId, "Slack"));
            case "OUTLINE" ->
                ConnectionFixtures.outline(workspaceId, "https://outline.example.org", "team-" + workspaceId);
            default -> throw new IllegalArgumentException(kind.name());
        };
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    /** A suspension stops no event of another tool of the workspace. */
    @Test
    void shouldKeepAnEventOfGitHubUntilItsSuspensionEndsAndHandleTheEventsOfSlackAndOutline() {
        var github = connected(IntegrationKind.GITHUB);
        long event = stored(github, "during-suspension");
        report(github, ConnectionProblemType.PROVIDER_SUSPENDED, false);

        failures.handleFailure(claim(event), answer(403));

        assertThat(row(event))
                .containsEntry("state", "QUEUED")
                .containsEntry("failures", 0)
                .containsEntry("waits", true);
        assertThat(claim()).isEmpty();
        for (var kind : List.of(IntegrationKind.SLACK, IntegrationKind.OUTLINE)) {
            long other = stored(connection(github.getWorkspaceId(), kind), "of-" + kind);
            assertThat(store.complete(other, claim(other).leaseEpoch())).isTrue();
        }

        report(github, ConnectionProblemType.PROVIDER_SUSPENDED, true);

        assertThat(claim(event).failures()).isZero();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "GITHUB", "SLACK", "OUTLINE"})
    void shouldKeepTheEventsOfAPausedConnectionInOrder(IntegrationKind kind) {
        var organization = fixtureSql.first();
        var paused = connected(kind);
        long running = organization.bind().call(() -> stored(paused, "running"));
        long next = organization.bind().call(() -> {
            var claimed = claim(running);
            long later = stored(paused, "next");
            pause(paused, true);

            assertThatThrownBy(() -> store.claimStep(running, claimed.leaseEpoch(), "step"))
                    .isInstanceOf(ProviderEventPausedException.class);
            assertThat(store.complete(running, claimed.leaseEpoch())).isFalse();
            assertThat(store.release(running, claimed.leaseEpoch())).isTrue();
            assertThat(claim()).isEmpty();
            return later;
        });
        age(running, 3600);
        assertThat(oldestDue(kind)).as("the connection shows the pause").isZero();

        pause(paused, false);

        assertThat(oldestDue(kind)).isGreaterThanOrEqualTo(3600);
        organization.bind().run(() -> {
            for (long event : List.of(running, next)) {
                var again = claim(event);
                assertThat(again.failures()).isZero();
                assertThat(store.complete(event, again.leaseEpoch())).isTrue();
            }
        });
    }

    @Test
    void shouldHandleTheEventsOfAnotherConnectionInTheSameScopeDuringThePause() {
        var paused = connected(IntegrationKind.GITLAB);
        var other = new Connection(
                paused.getWorkspaceId(),
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.example.org", 99L, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        connections.saveAndFlush(other);
        stored(paused, "held");
        long due = stored(other, "due");
        fixtureRows.update("UPDATE provider_event SET scope_key = 'shared'");
        pause(paused, true);

        assertThat(store.complete(due, claim(due).leaseEpoch())).isTrue();
        assertThat(claim()).isEmpty();
    }

    @Test
    void shouldHandleARemovalWhileItsConnectionIsPaused() {
        var paused = connected(IntegrationKind.SLACK);
        store.store(List.of(new Arrival(
                paused.getWorkspaceId(),
                IntegrationKind.SLACK,
                "slack.T1.D9.message_im",
                "deletion",
                true,
                ProviderEvents.details(),
                new byte[0])));
        fixtureRows.update("UPDATE provider_event SET connection_id = ?", paused.getId());
        pause(paused, true);

        var removal = claim().orElseThrow();
        assertThat(store.claimStep(removal.id(), removal.leaseEpoch(), "step")).isTrue();
        assertThat(store.complete(removal.id(), removal.leaseEpoch())).isTrue();
    }

    private void pause(Connection connection, boolean paused) {
        fixtureRows.update(
                "UPDATE connection SET paused_at = CASE WHEN ? THEN now() END WHERE id = ?",
                paused,
                connection.getId());
    }

    private void refuse(Connection connection) {
        report(connection, ConnectionProblemType.CREDENTIAL_REFUSED, false);
    }

    private void accept(Connection connection) {
        report(connection, ConnectionProblemType.CREDENTIAL_REFUSED, true);
    }

    /** As a check of the connection reports it, which runs in the workspace of the connection. */
    private void report(Connection connection, ConnectionProblemType problem, boolean recovered) {
        OrganizationJobs.workspace(connection.getWorkspaceId())
                .run(() -> problems.report(connection.getId(), connection.getWorkspaceId(), problem, recovered));
    }

    private long stored(Connection connection, String delivery) {
        return stored(connection, delivery, "none/0");
    }

    private long stored(Connection connection, String delivery, String item) {
        assertThat(store.store(List.of(arrival(connection, delivery, item)))).isOne();
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                connection.getWorkspaceId(),
                delivery));
    }

    private static Arrival arrival(Connection connection, String delivery, String item) {
        String subject = switch (connection.getKind().name()) {
            case "GITHUB" -> "github.acme.repo.issues";
            case "GITLAB" -> "gitlab.?connection.7.note";
            case "SLACK" -> "slack.T1.D9.message_im";
            case "OUTLINE" -> "outline.subscription.documents~update";
            default -> throw new IllegalArgumentException(connection.getKind().name());
        };
        return new Arrival(
                connection.getWorkspaceId(),
                connection.getKind(),
                subject,
                delivery,
                false,
                new ProviderEvent.Details(
                        null,
                        null,
                        null,
                        IntegrationKind.SLACK.equals(connection.getKind()) ? List.of("message:" + item) : List.of(),
                        Map.of(),
                        connection.getId()),
                "{}".getBytes(StandardCharsets.UTF_8));
    }

    private Optional<Claimed> claim() {
        return StoredEventHandling.claim(store, resolver, LEASE)
                .or(() -> StoredEventHandling.claim(store, OUTLINE_SERVER, LEASE));
    }

    private Claimed claim(long expected) {
        var claimed = claim().orElseThrow();
        assertThat(claimed.id()).isEqualTo(expected);
        return claimed;
    }

    private void age(long id, long seconds) {
        fixtureRows.update(
                "UPDATE provider_event SET received_at = now() - make_interval(secs => ?) WHERE id = ?", seconds, id);
    }

    private Map<String, @Nullable Object> row(long id) {
        return fixtureRows.queryForMap("""
                SELECT state, attempt, failures, credential_wait_started_at IS NOT NULL AS waits, octet_length(payload) AS bytes
                FROM provider_event WHERE id = ?
                """, id);
    }

    private double oldestDue(IntegrationKind kind) {
        var meters = new SimpleMeterRegistry();
        var gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
        new ProviderEventBacklogSampler(
                events, gauges, TestTool.tools(), StoredEventHandling.organizations(fixtureSql.first()));
        gauges.sample();
        return meters.get(InboxMetricNames.OLDEST_DUE_SECONDS)
                .tag("provider", kind.path())
                .gauge()
                .value();
    }

    private static Throwable unauthorized() {
        return answer(401);
    }

    private static Throwable answer(int status) {
        return WebClientResponseException.create(
                status, "Refused", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }
}
