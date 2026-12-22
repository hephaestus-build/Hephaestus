package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.metrics.IntegrationCoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.hibernate.Hibernate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What every tool that sends events must prove at its public address. An adapter connects a workspace and signs
 * synthetic deliveries as its tool does. {@link RegisteredRolesIntegrationTest} fails when an adapter that declares
 * incoming events has no such test.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
abstract class InboundDeliveryContract extends BaseIntegrationTest {
    record Delivery(String path, Map<String, String> headers, String body) {}

    @Autowired
    protected ConnectionRepository connections;

    @Autowired
    protected WorkspaceRepository workspaces;

    @Autowired
    protected MeterRegistry meters;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    abstract IntegrationKind kind();

    /** The key and the configuration of the connection that the deliveries belong to. */
    abstract Connection connection(Workspace workspace);

    /** An event that Hephaestus handles. */
    abstract String handledEvent();

    /** Events that the tool can send and Hephaestus does not handle, each with the label that counts it. */
    abstract Map<String, String> unhandledEvents();

    /** The delivery {@code id} of {@code event}, signed now. */
    abstract Delivery delivery(Connection connection, String event, String id);

    abstract String signatureHeader();

    /** Why the signature stays valid when the body changes, or null when the signature covers the body. */
    @Nullable
    String bodyNotSignedBecause() {
        return null;
    }

    @Test
    void shouldStoreOneEventWhenTheSameDeliveryArrivesTwice() {
        var connection = connect(IntegrationState.ACTIVE);
        String id = UUID.randomUUID().toString();
        var first = delivery(connection, handledEvent(), id);

        assertThat(post(first)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(post(delivery(connection, handledEvent(), id))).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(storedPayloads(connection)).containsExactly(first.body());
    }

    @Test
    void shouldStoreNothingWhenTheSignatureIsMissingOrWrong() {
        var connection = connect(IntegrationState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());

        assertThat(post(unsigned(signed))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(forged(signed))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(storedPayloads(connection)).isEmpty();

        assertThat(post(signed)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedPayloads(connection))
                .as("a refused copy must not hide the real delivery")
                .containsExactly(signed.body());
    }

    @Test
    void shouldRefuseAChangedBodyUnlessTheToolSignsNoBody() {
        var connection = connect(IntegrationState.ACTIVE);
        var signed = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        var changed = new Delivery(signed.path(), signed.headers(), signed.body() + " ");

        assertThat(post(changed))
                .as("body not signed because: %s", bodyNotSignedBecause())
                .isEqualTo(bodyNotSignedBecause() == null ? HttpStatus.UNAUTHORIZED : HttpStatus.ACCEPTED);
        assertThat(storedPayloads(connection)).hasSize(bodyNotSignedBecause() == null ? 0 : 1);
    }

    @Test
    void shouldAcknowledgeAndCountAnUnhandledEventWithoutStoringIt() {
        var connection = connect(IntegrationState.ACTIVE);
        assertThat(unhandledEvents()).isNotEmpty();

        unhandledEvents().forEach((event, label) -> {
            var delivery = delivery(connection, event, UUID.randomUUID().toString());
            assertThat(post(forged(delivery)))
                    .as("the signature of %s is checked first", event)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            var unhandled = meters.counter(
                    IntegrationCoreMetrics.WEBHOOK_UNHANDLED, "provider", provider(), "event_type", label);
            var published =
                    meters.counter(IntegrationCoreMetrics.WEBHOOK_PUBLISH, "stream", provider(), "outcome", "success");
            double before = unhandled.count();
            double publishedBefore = published.count();

            assertThat(post(delivery)).as(event).isEqualTo(HttpStatus.ACCEPTED);

            assertThat(unhandled.count()).as(event).isEqualTo(before + 1);
            assertThat(published.count())
                    .as("%s is not counted as stored", event)
                    .isEqualTo(publishedBefore);
            assertThat(storedPayloads(connection)).as(event).isEmpty();
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationState.class,
            names = {"PENDING", "SUSPENDED", "UNINSTALLED"})
    void shouldStoreADeliveryOnlyWhenItsConnectionIsActive(IntegrationState inactive) {
        var connection = connect(inactive);
        var delivery = delivery(connection, handledEvent(), UUID.randomUUID().toString());
        double before = rejected("connection-not-active");

        assertThat(post(unsigned(delivery))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post(forged(delivery))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(rejected("connection-not-active"))
                .as("the state of the connection is checked only after the signature")
                .isEqualTo(before);

        assertThat(post(delivery)).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(rejected("connection-not-active")).isEqualTo(before + 1);
        assertThat(storedPayloads(connection)).isEmpty();

        transactions.executeWithoutResult(status -> {
            long id = Objects.requireNonNull(connection.getId());
            long workspaceId = Objects.requireNonNull(connection.getWorkspace().getId());
            connections.acquireLifecycleLock(id, workspaceId);
            var resumed = connections.findByIdAndWorkspaceId(id, workspaceId).orElseThrow();
            ConnectionFixtures.reachState(resumed, IntegrationState.ACTIVE);
            connections.saveAndFlush(resumed);
        });

        assertThat(post(delivery)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedPayloads(connection))
                .as("the tool can send the delivery again after the connection resumes")
                .containsExactly(delivery.body());
    }

    protected final Connection connect(IntegrationState state) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("inbound-" + UUID.randomUUID()));
        workspace.setAccountLogin("inbound-" + workspace.getId());
        var connection = connection(workspaces.save(workspace));
        ConnectionFixtures.reachState(connection, state);
        // The save returns a copy whose workspace is not loaded, and a delivery can name the workspace's account.
        return Objects.requireNonNull(transactions.execute(status -> {
            var saved = connections.saveAndFlush(connection);
            Hibernate.initialize(saved.getWorkspace());
            return saved;
        }));
    }

    protected final Connection connection(Workspace workspace, String instanceKey, ConnectionConfig config) {
        return new Connection(workspace, kind(), instanceKey, config);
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

    protected final List<String> storedPayloads(Connection connection) {
        return jdbc
                .queryForList(
                        "SELECT payload FROM provider_event WHERE workspace_id = ?",
                        byte[].class,
                        connection.getWorkspace().getId())
                .stream()
                .map(payload -> new String(payload, StandardCharsets.UTF_8))
                .toList();
    }

    protected final double rejected(String reason) {
        return meters.counter(IntegrationCoreMetrics.WEBHOOK_REJECTED, "provider", provider(), "reason", reason)
                .count();
    }

    private String provider() {
        return kind().name().toLowerCase(Locale.ROOT);
    }

    private Delivery unsigned(Delivery signed) {
        var headers = new LinkedHashMap<>(signed.headers());
        assertThat(headers.remove(signatureHeader())).isNotNull();
        return new Delivery(signed.path(), headers, signed.body());
    }

    /** The delivery with one character of its signature changed. */
    private Delivery forged(Delivery signed) {
        String signature = Objects.requireNonNull(signed.headers().get(signatureHeader()));
        int position = signature.length() - 10;
        char other = signature.charAt(position) == 'a' ? 'b' : 'a';
        var headers = new LinkedHashMap<>(signed.headers());
        headers.put(signatureHeader(), signature.substring(0, position) + other + signature.substring(position + 1));
        return new Delivery(signed.path(), headers, signed.body());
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
