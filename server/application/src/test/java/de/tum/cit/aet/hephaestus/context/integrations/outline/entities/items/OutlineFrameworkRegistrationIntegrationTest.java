package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSigningSecret;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * With the integration enabled, Outline is a registered kind, and the start of the server checks that it has the beans
 * that it declares. That this test starts proves that those beans land together.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineFrameworkRegistrationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<IntegrationManifest> manifests;

    @Test
    void outlineIsRegisteredWithTheRequiredFrameworkBeans() {
        assertThat(manifests).anyMatch(m -> IntegrationKind.OUTLINE.equals(m.kind()));
    }

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private OutlineWebhookSigningSecret outlineRoutes;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldAcknowledgeWithoutStoringWhenTheOutlineSubscriptionIsReplacedDuringAdmission() throws Exception {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("route-race-" + UUID.randomUUID()));
        long workspaceId = workspace.getId();
        var originalRoute = outlineRoutes.issue();
        var replacementRoute = outlineRoutes.issue();
        String subscription = UUID.randomUUID().toString();
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example", "https://outline.example"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionWebhookFixtures.store(
                transactions,
                connections,
                connectionWebhooks,
                workspaceId,
                id,
                ConnectionWebhookFixtures.subscription(subscription, originalRoute.route()));
        String body = """
                {"id":"%s","webhookSubscriptionId":"%s","event":"documents.update",
                 "payload":{"id":"private-document","text":"private work"}}
                """.formatted(UUID.randomUUID(), subscription);
        String time = Long.toString(Instant.now().toEpochMilli());
        var headers = Map.of(
                "Outline-Signature", "t=" + time + ",s=" + hmac(originalRoute.signingSecret(), time + ".", body));
        var mismatch = meters.counter(
                InboxMetricNames.WEBHOOK_REJECTED, "provider", "outline", "reason", "connection-route-mismatch");
        double mismatches = mismatch.count();
        HeldTransaction changing = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, workspaceId);
            ConnectionWebhookFixtures.store(
                    transactions,
                    connections,
                    connectionWebhooks,
                    workspaceId,
                    id,
                    ConnectionWebhookFixtures.subscription(UUID.randomUUID().toString(), replacementRoute.route()));
        });
        var receiving = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> post("/webhooks/outline/" + originalRoute.route(), headers, body)
                        .expectStatus()
                        .isAccepted()
                        .expectBody(Void.class)));
        changing.commitAfter(receiving);
        receiving.get(10, TimeUnit.SECONDS);

        assertThat(mismatch.count()).isEqualTo(mismatches + 1);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, workspaceId))
                .isZero();
    }

    @Test
    void shouldTakeOnlyTheDeletionsOfASuspendedWorkspace() throws Exception {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("suspended-" + UUID.randomUUID()));
        long workspaceId = workspace.getId();
        var route = outlineRoutes.issue();
        String subscription = UUID.randomUUID().toString();
        var connection = ConnectionFixtures.outline(workspaceId, "https://outline.example", "https://outline.example");
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionWebhookFixtures.store(
                transactions,
                connections,
                connectionWebhooks,
                workspaceId,
                id,
                ConnectionWebhookFixtures.subscription(subscription, route.route()));
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        for (String event :
                List.of("documents.update", "documents.delete", "collections.update", "collections.delete")) {
            String body = """
                    {"id":"%s","webhookSubscriptionId":"%s","event":"%s","createdAt":"2026-12-23T12:00:00Z",
                     "payload":{"id":"one","model":{"id":"one","updatedAt":"2026-12-23T12:00:00Z",
                      "deletedAt":"2026-12-23T12:00:00Z","text":"private words"}}}
                    """.formatted(UUID.randomUUID(), subscription, event);
            String time = Long.toString(Instant.now().toEpochMilli());
            post(
                            "/webhooks/outline/" + route.route(),
                            Map.of(
                                    "Outline-Signature",
                                    "t=" + time + ",s=" + hmac(route.signingSecret(), time + ".", body)),
                            body)
                    .expectStatus()
                    .isAccepted();
        }

        assertThat(fixtureRows.queryForList(
                        "SELECT subject FROM provider_event WHERE workspace_id = ? ORDER BY id",
                        String.class,
                        workspaceId))
                .containsExactly(
                        "outline." + subscription + ".documents~delete",
                        "outline." + subscription + ".collections~delete");
        assertThat(fixtureRows.queryForList(
                        "SELECT convert_from(payload, 'UTF8') FROM provider_event WHERE workspace_id = ?",
                        String.class,
                        workspaceId))
                .allSatisfy(payload ->
                        assertThat(payload).contains("\"id\":\"one\"").doesNotContain("private words"));
    }

    private WebTestClient.ResponseSpec post(String path, Map<String, String> headers, String body) {
        return http.post()
                .uri(ApiWebTestClient.root(context, path))
                .headers(values -> headers.forEach(values::set))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body.getBytes(StandardCharsets.UTF_8))
                .exchange();
    }

    private static String hmac(String secret, String prefix, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update(prefix.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
