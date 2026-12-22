package de.tum.cit.aet.hephaestus.work.outline;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineRouteCredential;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
 * With the integration enabled, Outline becomes a registered kind — which means
 * {@code IntegrationFrameworkBootstrap} demands an {@link ApiCredentialProvider} for it or the context fails
 * to start. This test booting at all is the proof those beans land together; the assertions pin the
 * registration.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineFrameworkRegistrationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<IntegrationManifest> manifests;

    @Autowired
    private List<ApiCredentialProvider> credentialProviders;

    @Test
    void outlineIsRegisteredWithTheRequiredFrameworkBeans() {
        assertThat(manifests).anyMatch(m -> m.kind() == IntegrationKind.OUTLINE);
        assertThat(credentialProviders).anyMatch(p -> p.kind() == IntegrationKind.OUTLINE);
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
    private OutlineRouteCredential outlineRoutes;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldReturnRetryableFailureWithoutPayloadWhenTheOutlineRouteChangesDuringAdmission() throws Exception {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("route-race-" + UUID.randomUUID()));
        long workspaceId = workspace.getId();
        var originalRoute = outlineRoutes.issue();
        var replacementRoute = outlineRoutes.issue();
        String subscription = UUID.randomUUID().toString();
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                "https://outline.example",
                new ConnectionConfig.OutlineConfig(
                        "https://outline.example", subscription, originalRoute.route(), Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        String body = """
                {"id":"%s","webhookSubscriptionId":"%s","event":"documents.update",
                 "payload":{"id":"private-document","text":"private work"}}
                """.formatted(UUID.randomUUID(), subscription);
        String time = Long.toString(Instant.now().toEpochMilli());
        var headers = Map.of(
                "Outline-Signature", "t=" + time + ",s=" + hmac(originalRoute.signingSecret(), time + ".", body));
        HeldTransaction changing = HeldTransaction.holdIn(transactions, jdbc, () -> {
            connections.acquireLifecycleLock(id, workspaceId);
            var current = connections.findByIdAndWorkspaceId(id, workspaceId).orElseThrow();
            current.setConfig(new ConnectionConfig.OutlineConfig(
                    "https://outline.example", subscription, replacementRoute.route(), Set.of()));
            connections.saveAndFlush(current);
        });
        var receiving =
                CompletableFuture.runAsync(() -> post("/webhooks/outline/" + originalRoute.route(), headers, body)
                        .expectStatus()
                        .isEqualTo(503)
                        .expectBody()
                        .jsonPath("$.detail")
                        .isEqualTo("store-failed"));
        changing.commitAfter(receiving);
        receiving.get(10, TimeUnit.SECONDS);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Integer.class, workspaceId))
                .isZero();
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
