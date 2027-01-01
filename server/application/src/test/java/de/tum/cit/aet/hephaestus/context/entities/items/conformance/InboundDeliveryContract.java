package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.sync.inbox.FailedEventReplayService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.webhook.WebhookMetricNames;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What every tool that sends events must prove, from its public address to the change that an event makes. An adapter
 * connects a workspace and signs synthetic deliveries as its tool does. {@link RegisteredRolesIntegrationTest} fails when
 * an adapter that declares incoming events has no such test.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com,https://docs.example.com"
        })
abstract class InboundDeliveryContract extends BaseIntegrationTest {
    record Delivery(String path, Map<String, String> headers, String body) {}

    /** One stored record that an event of the tool changes without a call to the tool. */
    interface Change {
        /** The signed delivery {@code id} that brings the record to {@code version}; a higher version is newer. */
        Delivery delivery(int version, String id);

        /** What {@link #stored} reads after {@code version} was applied. */
        String expected(int version);

        @Nullable
        String stored();

        /** Takes the change out of the record, so that a second application of the same event shows. */
        void undo();
    }

    private record Identity(long id, String deliveryKey, Instant receivedAt) {}

    @Autowired
    protected ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    protected WorkspaceRepository workspaces;

    @Autowired
    protected MeterRegistry meters;

    @Autowired
    @FixtureSql.Rows
    protected JdbcTemplate jdbc;

    @Autowired
    protected TransactionTemplate transactions;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private FailedEventReplayService replays;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SqlRequestTrace trace;

    @Value("${hephaestus.connections.webhook.max-payload-bytes}")
    private long maxPayloadBytes;

    abstract IntegrationKind kind();

    /** The key and the configuration of the connection that the deliveries belong to. */
    abstract Connection connection(Workspace workspace);

    /** The hooks of the connection, for a tool that Hephaestus registers its hooks at. */
    WebhookSet hooks() {
        return WebhookSet.NONE;
    }

    /** An event that Hephaestus handles. */
    abstract String handledEvent();

    /** Events that the tool can send and Hephaestus does not handle, each with the label that counts it. */
    abstract Map<String, String> unhandledEvents();

    /** The key that the operator configured, which signs each delivery now. */
    abstract String presentKey();

    /** A key that signed the deliveries before a rotation: its end time has passed, or it is no longer configured. */
    abstract String retiredKey();

    /** The delivery {@code id} of {@code event}, signed now with {@code key}. */
    abstract Delivery delivery(Connection connection, String event, String id, String key);

    /** The delivery {@code id} of {@code event}, signed now with the present key. */
    final Delivery delivery(Connection connection, String event, String id) {
        return delivery(connection, event, id, presentKey());
    }

    /** Null when the delivery carries a passcode in its body. */
    abstract @Nullable String signatureHeader();

    HttpStatus accepted() {
        return HttpStatus.ACCEPTED;
    }

    HttpStatus unknownEventStatus() {
        return accepted();
    }

    /** Stores the record that the events of {@code connection} change. */
    abstract Change change(Connection connection);

    /** Why a replayed old event puts its older state back, or null when the newer state stays. */
    @Nullable
    String olderStateReturnsBecause() {
        return null;
    }

    /** Why the signature stays valid when the body changes, or null when the signature covers the body. */
    @Nullable
    String bodyNotSignedBecause() {
        return null;
    }

    @Test
    void shouldStoreOneEventWhenTheSameDeliveryArrivesTwice() {
        var connection = connect(ConnectionState.ACTIVE);
        String id = UUID.randomUUID().toString();
        var first = delivery(connection, handledEvent(), id);
        assertThat(accepted()).isIn(HttpStatus.OK, HttpStatus.ACCEPTED);

        assertThat(post(first)).isEqualTo(accepted());
        assertThat(post(delivery(connection, handledEvent(), id))).isEqualTo(accepted());

        assertThat(storedPayloads(connection)).containsExactly(kept(first));
    }

    @Test
    void shouldStoreNothingWhenTheSignatureIsMissingOrWrong() {
        var connection = connect(ConnectionState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());

        assertThat(post(unsigned(signed))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(forged(signed))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(storedPayloads(connection)).isEmpty();

        assertThat(post(signed)).isEqualTo(accepted());
        assertThat(storedPayloads(connection))
                .as("a refused copy must not hide the real delivery")
                .containsExactly(kept(signed));
    }

    /**
     * The retired key made the signature. For GitHub and Slack it is the previous secret of a server that started after
     * its end time. For GitLab and Outline the address names a key that the server does not have.
     */
    @Test
    void shouldStoreOnlyTheDeliveryOfThePresentKeyWhenAnEarlierKeyIsRetired() {
        var connection = connect(ConnectionState.ACTIVE);
        String id = UUID.randomUUID().toString();
        var retired = delivery(connection, handledEvent(), id, retiredKey());
        var present = delivery(connection, handledEvent(), id, presentKey());
        assertThat(unsigned(retired).body()).isEqualTo(unsigned(present).body());

        assertThat(post(retired)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(storedPayloads(connection)).isEmpty();

        assertThat(post(present)).isEqualTo(accepted());
        assertThat(storedPayloads(connection)).containsExactly(kept(present));
    }

    /**
     * Before authentication only the host and signing key can be resolved. No delivery may reach a workspace.
     * Only the request reference differs where tracing is on.
     */
    @Test
    void shouldGiveOneAnswerToEachRefusedDeliveryAndReadOnlyRoutingAndProof() {
        var connection = connect(ConnectionState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var refused = new ArrayList<>(List.of(unsigned(signed), forged(signed)));
        if (signed.path().indexOf('/', "/webhooks/".length()) > 0) {
            refused.add(new Delivery(signed.path() + "x", signed.headers(), signed.body()));
            refused.add(new Delivery(signed.path() + "/x", signed.headers(), signed.body()));
        }

        var answers = new HashSet<String>();
        for (var delivery : refused) {
            var measured = trace.measure(http, client -> answer(client, delivery));
            var queries = measured.sent().stream()
                    .map(statement -> statement.sql().strip())
                    .toList();
            String host = "SELECT id, host, first_organization, state FROM organization WHERE host = ?";
            if (kind().equals(IntegrationKind.SLACK) && delivery.path().equals(signed.path())) {
                assertThat(queries)
                        .as(delivery.path())
                        .containsExactly(
                                host,
                                """
                        SELECT pg_catalog.set_config('row_security', 'on', true),
                               pg_catalog.set_config('hephaestus.organization_id', ?, true),
                               pg_catalog.set_config('hephaestus.owner_workspace', ?, true)
                        """.strip(),
                                "SELECT set_config('hephaestus.webhook_registration', 'on', true)",
                                "SELECT native_app_id, signing_secret FROM public.webhook_registration(?)");
            } else {
                assertThat(queries).as(delivery.path()).containsExactly(host);
            }
            // Slack declares only /{app} and /{app}/interactivity. An extra segment stays behind CSRF.
            if (kind().equals(IntegrationKind.SLACK) && delivery.path().equals(signed.path() + "/x")) {
                assertThat(measured.value())
                        .startsWith("403 ")
                        .contains(ProblemType.CSRF_TOKEN_REJECTED.uri().toString());
                continue;
            }
            answers.add(measured.value()
                    .replace(delivery.path(), "<address>")
                    .replaceAll(",\"" + RequestReference.PROPERTY + "\":\"[0-9a-f]{32}\"", ""));
        }

        assertThat(answers).singleElement(STRING).startsWith("401 ").contains("\"detail\":\"invalid\"");
    }

    /** The sender declares a large body and then sends none of it, so an answer proves that nothing waited for it. */
    @Test
    void shouldRefuseATooLargeDeliveryBeforeItsBodyArrives() throws IOException {
        var connection = connect(ConnectionState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var address = URI.create(ApiWebTestClient.root(context, signed.path()));

        try (var socket = new Socket(address.getHost(), address.getPort())) {
            socket.setSoTimeout(20_000);
            var request = new StringBuilder("POST ")
                    .append(signed.path())
                    .append(" HTTP/1.1\r\nHost: ")
                    .append(address.getAuthority())
                    .append("\r\nContent-Type: application/json\r\nContent-Length: ")
                    .append(maxPayloadBytes + 1)
                    .append("\r\n");
            signed.headers()
                    .forEach((name, value) ->
                            request.append(name).append(": ").append(value).append("\r\n"));
            socket.getOutputStream().write(request.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));

            assertThat(new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                            .readLine())
                    .startsWith("HTTP/1.1 413");
        }
    }

    @Test
    void shouldRefuseAChangedBodyUnlessTheToolSignsNoBody() {
        var connection = connect(ConnectionState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var changed = new Delivery(signed.path(), signed.headers(), signed.body() + " ");

        assertThat(post(changed))
                .as("body not signed because: %s", bodyNotSignedBecause())
                .isEqualTo(bodyNotSignedBecause() == null ? HttpStatus.UNAUTHORIZED : accepted());
        assertThat(storedPayloads(connection)).hasSize(bodyNotSignedBecause() == null ? 0 : 1);
    }

    @Test
    void shouldCountAnUnhandledEventWithoutStoringIt() {
        var connection = connect(ConnectionState.ACTIVE);
        assertThat(unhandledEvents()).isNotEmpty();

        unhandledEvents().forEach((event, label) -> {
            var delivery = delivery(connection, event, UUID.randomUUID().toString());
            assertThat(post(forged(delivery)))
                    .as("the signature of %s is checked first", event)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            var unhandled = meters.counter(WebhookMetricNames.UNHANDLED, "provider", provider(), "event_type", label);
            var published = meters.counter(WebhookMetricNames.PUBLISH, "stream", provider(), "outcome", "success");
            double before = unhandled.count();
            double publishedBefore = published.count();

            double refused = rejected("unverified");
            var status = unknownEventStatus();
            assertThat(status).isIn(accepted(), HttpStatus.UNAUTHORIZED);
            assertThat(post(delivery)).as(event).isEqualTo(status);

            if (status == HttpStatus.UNAUTHORIZED) {
                assertThat(rejected("unverified")).as(event).isEqualTo(refused + 1);
                assertThat(unhandled.count()).as(event).isEqualTo(before);
            } else {
                assertThat(unhandled.count()).as(event).isEqualTo(before + 1);
            }
            assertThat(published.count())
                    .as("%s is not counted as stored", event)
                    .isEqualTo(publishedBefore);
            assertThat(storedPayloads(connection)).as(event).isEmpty();
        });
    }

    @Test
    void shouldStoreADeliveryOnlyWhenItsConnectionIsActive() {
        var connection = connect(ConnectionState.DISCONNECTED);
        var delivery = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        double before = rejected("connection-not-active");

        assertThat(post(unsigned(delivery))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(forged(delivery))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rejected("connection-not-active"))
                .as("the state of the connection is checked only after the signature")
                .isEqualTo(before);

        assertThat(post(delivery)).isEqualTo(accepted());

        assertThat(rejected("connection-not-active")).isEqualTo(before + 1);
        assertThat(storedPayloads(connection)).isEmpty();

        transactions.executeWithoutResult(status -> {
            long id = Objects.requireNonNull(connection.getId());
            long workspaceId = connection.getWorkspaceId();
            connections.acquireLifecycleLock(id, workspaceId);
            var resumed = connections.findByIdAndWorkspaceId(id, workspaceId).orElseThrow();
            ConnectionFixtures.reachState(resumed, ConnectionState.ACTIVE);
            connections.saveAndFlush(resumed);
        });

        assertThat(post(delivery)).isEqualTo(accepted());
        assertThat(storedPayloads(connection))
                .as("the tool can send the delivery again after the connection resumes")
                .containsExactly(kept(delivery));
    }

    @UnboundEntryPoint
    @Test
    void shouldApplyADeliveryOnceWhenTheServerStopsBeforeItRecordsTheEnd() {
        databaseTestUtils.cleanDatabase();
        var connection = connect(ConnectionState.ACTIVE);
        var change = asCaller(() -> change(connection));
        String before = change.stored();
        var delivery = change.delivery(1, UUID.randomUUID().toString());
        assertThat(post(delivery)).isEqualTo(accepted());
        long event = onlyEvent(connection).id();
        String payload = storedPayloads(connection).getFirst();
        handle(event);
        assertThat(change.stored()).isEqualTo(change.expected(1)).isNotEqualTo(before);

        // The change is committed, and the row is as a stopped server leaves it: with its payload, and leased until the
        // lease expires.
        change.undo();
        jdbc.update(
                "UPDATE provider_event SET state = 'LEASED', ended_at = NULL, payload = ?,"
                        + " leased_until = clock_timestamp() - interval '1 second' WHERE id = ?",
                payload.getBytes(StandardCharsets.UTF_8),
                event);
        asCaller(() -> {
            consumer.reap();
            return true;
        });
        handle(event);

        assertThat(change.stored()).as("the event is not applied again").isEqualTo(before);
    }

    @UnboundEntryPoint
    @Test
    void shouldApplyAReplayedDeliveryOnceUnderItsFirstIdentity() {
        databaseTestUtils.cleanDatabase();
        var connection = connect(ConnectionState.ACTIVE);
        var change = asCaller(() -> change(connection));
        String before = change.stored();
        var delivery = change.delivery(1, UUID.randomUUID().toString());
        assertThat(post(delivery)).isEqualTo(accepted());
        var event = onlyEvent(connection);
        fail(event.id());

        replay(connection, event.id());

        assertThat(change.stored()).isEqualTo(change.expected(1));
        change.undo();
        assertThat(post(delivery)).isEqualTo(accepted());
        assertThat(onlyEvent(connection))
                .as("the tool's own second delivery is the same event")
                .isEqualTo(event);
        assertThat(storedPayloads(connection))
                .as("a second delivery brings no content back")
                .containsExactly("");
        assertThat(claimAndHandle()).isFalse();
        assertThat(change.stored()).isEqualTo(before);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheNewerStateWhenAnOlderDeliveryIsReplayedUnlessNoVersionIsStored() {
        databaseTestUtils.cleanDatabase();
        var connection = connect(ConnectionState.ACTIVE);
        var change = asCaller(() -> change(connection));
        assertThat(post(change.delivery(1, UUID.randomUUID().toString()))).isEqualTo(accepted());
        long older = onlyEvent(connection).id();
        fail(older);
        assertThat(post(change.delivery(2, UUID.randomUUID().toString()))).isEqualTo(accepted());
        handle(events(connection).getLast().id());
        assertThat(change.stored()).isEqualTo(change.expected(2));

        replay(connection, older);

        assertThat(change.stored())
                .as("the older state returns because: %s", olderStateReturnsBecause())
                .isEqualTo(change.expected(olderStateReturnsBecause() == null ? 2 : 1));
    }

    /** Sends {@code delivery} and handles the event that it stored. */
    protected final void apply(Connection connection, Delivery delivery) {
        assertThat(post(delivery)).isEqualTo(accepted());
        long event = events(connection).getLast().id();
        // The inbox is shared, so an event that another test left can come first.
        do {
            assertThat(claimAndHandle()).isTrue();
        } while ("QUEUED".equals(state(event)));
        assertThat(state(event)).isEqualTo("DONE");
    }

    /** The claimers visit each organization in turn, so the consumer always has one. */
    private boolean claimAndHandle() {
        return asCaller(consumer::claimAndHandle);
    }

    private @Nullable String state(long event) {
        return jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, event);
    }

    /** Lets the consumer claim and handle the one due event. */
    private void handle(long event) {
        assertThat(claimAndHandle()).isTrue();
        assertThat(state(event)).isEqualTo("DONE");
    }

    /** Ends a queued event as one whose attempts are used and that changed nothing. */
    private void fail(long event) {
        assertThat(jdbc.update(
                        "UPDATE provider_event SET state = 'DEAD', ended_at = clock_timestamp(),"
                                + " error_class = 'SyntheticFailure' WHERE id = ? AND state = 'QUEUED'",
                        event))
                .isOne();
    }

    private void replay(Connection connection, long event) {
        long operator = 1;
        fixtureSql.asCaller(replays).replayWorkspace(connection.getWorkspaceId(), event, operator);
        handle(event);
    }

    private Identity onlyEvent(Connection connection) {
        var events = events(connection);
        assertThat(events).hasSize(1);
        return events.getFirst();
    }

    private List<Identity> events(Connection connection) {
        return jdbc.query(
                "SELECT id, delivery_key, received_at FROM provider_event WHERE workspace_id = ? ORDER BY id",
                (row, index) -> new Identity(
                        row.getLong("id"),
                        row.getString("delivery_key"),
                        row.getTimestamp("received_at").toInstant()),
                connection.getWorkspaceId());
    }

    protected final Connection connect(ConnectionState state) {
        return connect(state, this::connection, hooks());
    }

    protected final Connection connect(
            ConnectionState state, Function<Workspace, Connection> connecting, WebhookSet hooks) {
        return asCaller(() -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("inbound-" + UUID.randomUUID()));
            workspace.setAccountLogin("inbound-" + workspace.getId());
            return connect(state, connecting.apply(workspaces.save(workspace)), hooks);
        });
    }

    protected final Connection connect(ConnectionState state, Connection connection, WebhookSet hooks) {
        ConnectionFixtures.reachState(connection, state);
        return asCaller(() -> {
            var saved = connections.saveAndFlush(connection);
            // Activation registers the server. Without it, no delivery reaches the connection.
            WorkFixtures.registerServer(saved.getWorkspaceId(), saved.getId());
            ConnectionWebhookFixtures.store(
                    transactions, connections, connectionWebhooks, saved.getWorkspaceId(), saved.getId(), hooks);
            return saved;
        });
    }

    /** The organization of the person or job that prepares the connection, also when the test itself has none. */
    protected final <T> T asCaller(Supplier<T> step) {
        return fixtureSql.first().bind().call(step::get);
    }

    protected final WebhookSet held(Connection connection) {
        return asCaller(() -> connectionWebhooks.find(connection.getWorkspaceId(), connection.getId()));
    }

    protected final Workspace workspace(Connection connection) {
        return asCaller(() -> workspaces.findById(connection.getWorkspaceId()).orElseThrow());
    }

    protected final Connection connection(Workspace workspace, ConnectionConfig config) {
        return new Connection(workspace.getId(), kind(), config);
    }

    protected final HttpStatus post(Delivery delivery) {
        var status = http.post()
                .uri(ApiWebTestClient.root(context, delivery.path()))
                .headers(values -> delivery.headers().forEach(values::set))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(delivery.body().getBytes(StandardCharsets.UTF_8))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus();
        return HttpStatus.valueOf(status.value());
    }

    private String answer(WebTestClient client, Delivery delivery) {
        var answer = client.post()
                .uri(ApiWebTestClient.root(context, delivery.path()))
                .headers(values -> delivery.headers().forEach(values::set))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(delivery.body().getBytes(StandardCharsets.UTF_8))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        return answer.getStatus().value() + " " + answer.getResponseBody();
    }

    /** What the inbox keeps of an accepted delivery: all of it, unless the adapter leaves something out. */
    protected String kept(Delivery delivery) {
        return delivery.body();
    }

    protected final List<String> storedPayloads(Connection connection) {
        return jdbc
                .queryForList(
                        "SELECT payload FROM provider_event WHERE workspace_id = ?",
                        byte[].class,
                        connection.getWorkspaceId())
                .stream()
                .map(payload -> new String(payload, StandardCharsets.UTF_8))
                .toList();
    }

    protected final double rejected(String reason) {
        return meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", provider(), "reason", reason)
                .count();
    }

    private String provider() {
        return kind().name().toLowerCase(Locale.ROOT);
    }

    private Delivery unsigned(Delivery signed) {
        var header = signatureHeader();
        if (header == null) return bodyPasscode(signed, false);
        var headers = new LinkedHashMap<>(signed.headers());
        assertThat(headers.remove(header)).isNotNull();
        return new Delivery(signed.path(), headers, signed.body());
    }

    /** The delivery with one character of its signature changed. */
    private Delivery forged(Delivery signed) {
        var header = signatureHeader();
        if (header == null) return bodyPasscode(signed, true);
        String signature = Objects.requireNonNull(signed.headers().get(header));
        var headers = new LinkedHashMap<>(signed.headers());
        headers.put(header, corrupted(signature));
        return new Delivery(signed.path(), headers, signed.body());
    }

    private static Delivery bodyPasscode(Delivery signed, boolean forge) {
        var body = JsonMapper.builder().build().readValue(signed.body(), ObjectNode.class);
        String passcode = body.required("passcode").asString();
        if (forge) body.put("passcode", corrupted(passcode));
        else body.remove("passcode");
        return new Delivery(signed.path(), signed.headers(), body.toString());
    }

    private static String corrupted(String signature) {
        int position = signature.length() - 10;
        char other = signature.charAt(position) == 'a' ? 'b' : 'a';
        return signature.substring(0, position) + other + signature.substring(position + 1);
    }

    /** What GitLab's and Outline's webhook addresses and keys are derived with. */
    protected static String routingMac(String key, String text) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(HexFormat.of().parseHex(hmac(key, text)));
    }

    protected static String hmac(String secret, String signedText) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(signedText.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
