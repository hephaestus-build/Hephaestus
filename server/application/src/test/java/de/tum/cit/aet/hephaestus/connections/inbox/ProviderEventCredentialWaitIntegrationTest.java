package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Claimed;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** An event that fails while the provider refuses the credential of its connection waits for a working one. */
@ResourceLock(OwnInbox.INSTALLATION_EVENTS)
class ProviderEventCredentialWaitIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(5);
    private static final String HEADER = "Hephaestus-Slack-Source";

    /** Outline is off in the context of the integration tests, so its server claims no event of Outline. */
    private static final ProviderEventHandlerResolver OUTLINE_SERVER = StoredEventHandling.dispatcher(
            new ProviderEventHandlerRegistry(List.of(
                    StoredEventHandling.handler(new EventTypeKey(IntegrationKind.OUTLINE, "document"), attempt -> {}))),
            List.of(new OutlineSubjectParser()));

    @Autowired
    private ApplicationContext context;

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
    private JdbcTemplate jdbc;

    private OwnInbox inbox;
    private ProviderEventStore store;

    @BeforeEach
    void openInbox() {
        inbox = new OwnInbox(context);
        store = inbox.store();
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "GITHUB", "SLACK", "OUTLINE"})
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
        jdbc.update("UPDATE provider_event SET received_at = now() - interval '1 hour' WHERE id = ?", event);
        assertThat(oldestDue(kind)).as("the connection shows the problem").isZero();

        accept(connection);

        assertThat(oldestDue(kind)).isGreaterThanOrEqualTo(3600);
        var again = claim(event);
        assertThat(again.failures()).isZero();
        assertThat(row(event)).containsEntry("waits", false);
        assertThat(store.complete(event, again.leaseEpoch())).isTrue();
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
        jdbc.update("UPDATE provider_event SET credential_wait_started_at = now() WHERE id = ?", claimed.id());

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
        jdbc.update("UPDATE provider_event SET available_at = now(), lock_wait_started_at = now() WHERE id = ?", event);

        failures.handleFailure(claim(event), unauthorized());

        assertThat(row(event)).containsEntry("waits", true);
        assertThat(jdbc.queryForMap(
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
                Map.of(),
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

        String refusal = jdbc.queryForObject(
                "SELECT CAST(problems AS text) FROM connection WHERE id = ?", String.class, connection.getId());
        var current = connections.findById(connection.getId()).orElseThrow();
        ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(current);
        // The removal of our access at the provider can meet the refusal too.
        jdbc.update("UPDATE connection SET problems = CAST(? AS jsonb) WHERE id = ?", refusal, connection.getId());

        assertThat(claim(event).id()).isEqualTo(event);
    }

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
        jdbc.update("UPDATE provider_event SET replayed_at = now() WHERE id = ?", ids.get(2));

        ScheduledLocks.free(jdbc, ProviderEventConsumer.class, "deleteEnded");
        consumer.deleteEnded();

        assertThat(events(connection)).containsExactly(ids.get(1), ids.get(2), due);
    }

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
                        Map.of(),
                        new byte[0]))))
                .isOne();
        var gitLab = connected(IntegrationKind.GITLAB);
        long active = stored(gitLab, "active");
        long retention = properties.failedEventRetention().toSeconds();
        jdbc.update(
                "UPDATE provider_event SET received_at = now() - make_interval(secs => ?) WHERE workspace_id IN (?, ?)",
                retention + 3600,
                suspended.getWorkspaceId(),
                gitLab.getWorkspaceId());
        age(recent, retention - 3600);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getWorkspaceId());

        ScheduledLocks.free(jdbc, ProviderEventConsumer.class, "deleteEnded");
        consumer.deleteEnded();

        assertThat(events(suspended))
                .as("the recent event and the deletion")
                .doesNotContain(expired)
                .contains(recent)
                .hasSize(2);
        assertThat(events(gitLab)).containsExactly(active);
    }

    @ParameterizedTest
    @CsvSource({"5, false, false", "7, false, true", "7, true, false"})
    void shouldRespondOnlyForSixHoursAfterTheReceiptOrTheReplay(int hours, boolean replayed, boolean tooLate) {
        var connection = connected(IntegrationKind.GITLAB);
        long event = stored(connection, "aged");
        age(event, Duration.ofHours(hours).toSeconds());
        if (replayed) jdbc.update("UPDATE provider_event SET replayed_at = now() WHERE id = ?", event);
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
        assertThat(EventAttempt.none().isTooLateToRespond()).isFalse();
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
        jdbc.update("UPDATE provider_event SET state = 'DEAD', ended_at = now(), error_class = 'x' WHERE id = ?", dead);
        jdbc.update("UPDATE provider_event SET state = 'DONE', ended_at = now() WHERE id = ?", done);

        assertThat(storedEvents.endByHeader(connection.getWorkspaceId(), IntegrationKind.SLACK, HEADER, "D9/100.1"))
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
        jdbc.update(
                "UPDATE provider_event SET payload = delivery_key::bytea WHERE workspace_id IN (?, ?)",
                connection.getWorkspaceId(),
                other.getWorkspaceId());

        assertThat(events.hasEarlierOpen(event, HEADER)).isTrue();
        assertThat(texts(events.laterOpenPayloads(event, HEADER))).containsExactly("later", "last");

        for (String state : List.of("DEAD", "DONE")) {
            jdbc.update(
                    "UPDATE provider_event SET state = ?, ended_at = now(), error_class = ? WHERE id IN (?, ?)",
                    state,
                    "DEAD".equals(state) ? "x" : null,
                    earlier,
                    last);
            assertThat(events.hasEarlierOpen(event, HEADER)).as(state).isFalse();
            assertThat(texts(events.laterOpenPayloads(event, HEADER))).as(state).containsExactly("later");
        }
        assertThat(events.hasEarlierOpen(later, "No-Such-Header")).isFalse();
        assertThat(events.laterOpenPayloads(event, "No-Such-Header")).isEmpty();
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

        storedEvents.endByHeader(connection.getWorkspaceId(), IntegrationKind.SLACK, HEADER, "D9/100.1");

        assertThatThrownBy(() -> store.claimStep(event, claimed.leaseEpoch(), "slack.message"))
                .isInstanceOf(ProviderEventFenceException.class);
        assertThat(store.complete(event, claimed.leaseEpoch())).isFalse();
        assertThat(row(event)).containsEntry("state", "DONE").containsEntry("bytes", 0);
    }

    private Connection connected(IntegrationKind kind) {
        Long workspace = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name("wait")))
                .getId();
        inbox.ownWorkspace(workspace);
        return connection(Objects.requireNonNull(workspace), kind);
    }

    private Connection connection(long workspaceId, IntegrationKind kind) {
        ConnectionConfig config = switch (kind) {
            case GITHUB -> new GitHubPatConfig(null);
            case GITLAB -> new GitLabConfig("https://gitlab.example.org", 42L, null);
            case SLACK -> new SlackConfig("T" + Unique.id(), "Slack", null);
            case OUTLINE -> new OutlineConfig("https://outline.example.org", Unique.name("team"));
            default -> throw new IllegalArgumentException(kind.name());
        };
        var connection = new Connection(workspaceId, kind, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private void refuse(Connection connection) {
        problems.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, false);
    }

    private void accept(Connection connection) {
        problems.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, true);
    }

    private long stored(Connection connection, String delivery) {
        return stored(connection, delivery, "none/0");
    }

    private long stored(Connection connection, String delivery, String item) {
        assertThat(store.store(List.of(arrival(connection, delivery, item)))).isOne();
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM provider_event WHERE workspace_id = ? AND delivery_key = ?",
                Long.class,
                connection.getWorkspaceId(),
                delivery));
    }

    private static Arrival arrival(Connection connection, String delivery, String item) {
        String subject = switch (connection.getKind()) {
            case GITHUB -> "github.acme.repo.issues";
            case GITLAB -> "gitlab.?connection.7.note";
            case SLACK -> "slack.T1.D9.message_im";
            case OUTLINE -> "outline.subscription.documents~update";
            default -> throw new IllegalArgumentException(connection.getKind().name());
        };
        return new Arrival(
                connection.getWorkspaceId(),
                connection.getKind(),
                subject,
                delivery,
                false,
                Map.of(HEADER, item),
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

    /** The events that are left of the connection's workspace, in the order in which it received them. */
    private List<@Nullable Long> events(Connection connection) {
        return jdbc.queryForList(
                "SELECT id FROM provider_event WHERE workspace_id = ? ORDER BY id",
                Long.class,
                connection.getWorkspaceId());
    }

    private void age(long id, long seconds) {
        jdbc.update(
                "UPDATE provider_event SET received_at = now() - make_interval(secs => ?) WHERE id = ?", seconds, id);
    }

    private Map<String, @Nullable Object> row(long id) {
        return jdbc.queryForMap("""
                SELECT state, attempt, failures, credential_wait_started_at IS NOT NULL AS waits, octet_length(payload) AS bytes
                FROM provider_event WHERE id = ?
                """, id);
    }

    private double oldestDue(IntegrationKind kind) {
        var meters = new SimpleMeterRegistry();
        var gauges = new StoredGauges(meters, Clock.systemUTC());
        new ProviderEventBacklogSampler(inbox.events(), gauges);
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
