package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSigningSecret;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

class OutlineInboundDeliveryIntegrationTest extends InboundDeliveryContract {
    private static final String ORIGIN = "https://wiki.example.com";
    private static final String OTHER_ORIGIN = "https://other-wiki.example.com";

    /** Outline sends the complete document, also of a collection that no admin chose. */
    private static final String PAYLOAD = """
            {"id":"document-2","model":{"id":"document-2","collectionId":"collection-nobody-chose",
             "title":"private title","text":"private work","data":{"type":"doc","content":"private work"},
             "createdBy":{"id":"user-1","name":"private name"},"collaboratorIds":["user-1"],
             "updatedAt":"2026-01-01T00:00:00Z","archivedAt":null}}""";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private OutlineWebhookSigningSecret routes;

    @Value("${hephaestus.connections.webhook.signing-key}")
    private String presentKey;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private OutlineDocumentRepository documents;

    @Override
    IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    Connection connection(Workspace workspace) {
        return connection(workspace, ORIGIN);
    }

    private Connection connection(Workspace workspace, String origin) {
        var connection = connection(workspace, new OutlineConfig(origin, "outline-team"));
        connection.setCredentials(new BearerToken("synthetic-token", null), credentials);
        return connection;
    }

    @Override
    WebhookSet hooks() {
        return ConnectionWebhookFixtures.subscription(
                UUID.randomUUID().toString(), routes.issue().route());
    }

    @Override
    String handledEvent() {
        return "documents.update";
    }

    @Override
    Map<String, String> unhandledEvents() {
        return Map.of("stars.create", "other");
    }

    @Override
    String presentKey() {
        return presentKey;
    }

    @Override
    String retiredKey() {
        return "test-retired-routing-key-not-real-0123456789";
    }

    /** The address names the key, and the signing secret of the subscription is derived from it. */
    @Override
    Delivery delivery(Connection connection, String event, String id, String key) {
        String held = Objects.requireNonNull(held(connection).route());
        String routeId = held.substring(held.indexOf('/') + 1);
        String keyId = routingMac(key, "hephaestus-outline-route-key").substring(0, 16);
        String secret = routingMac(key, "hephaestus-outline-signing-secret\n" + routeId);
        return signed(connection, keyId + "/" + routeId, secret, event, id, PAYLOAD);
    }

    /** Only the event, the document, its collection and the time stay. No title, text or person does. */
    @Override
    protected String kept(Delivery delivery) {
        var body = JSON.readTree(delivery.body());
        return """
                {"id":"%s","webhookSubscriptionId":"%s","event":"%s","payload":{"id":"document-2",\
                "model":{"collectionId":"collection-nobody-chose","updatedAt":"2026-01-01T00:00:00Z"}}}""".formatted(
                        body.path("id").asString(),
                        body.path("webhookSubscriptionId").asString(),
                        body.path("event").asString());
    }

    @Override
    Change change(Connection connection) {
        var document = new OutlineDocument();
        document.setWorkspaceId(connection.getWorkspaceId());
        document.setConnectionId(Objects.requireNonNull(connection.getId()));
        document.setDocumentId("document-1");
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setCollectionId("collection-1");
        long row = Objects.requireNonNull(databaseTestUtils
                .saveInWorkspace(connection.getWorkspaceId(), documents, document)
                .getId());
        return new Change() {
            @Override
            public Delivery delivery(int version, String id) {
                String time = expected(version);
                return signed(
                        connection,
                        Objects.requireNonNull(held(connection).route()),
                        "documents.archive",
                        id,
                        """
                        {"id":"document-1","model":{"id":"document-1","collectionId":"collection-1",
                         "updatedAt":"%s","archivedAt":"%s"}}""".formatted(time, time));
            }

            @Override
            public String expected(int version) {
                return "2026-01-0" + version + "T00:00:00Z";
            }

            @Override
            public @Nullable String stored() {
                var archivedAt = asCaller(() -> OrganizationJobs.workspace(connection.getWorkspaceId())
                                .call(() -> documents.findByWorkspaceIdAndId(connection.getWorkspaceId(), row))
                                .orElseThrow())
                        .getArchivedAt();
                return archivedAt == null ? null : archivedAt.toString();
            }

            @Override
            public void undo() {
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE outline.document SET archived_at = NULL, outline_updated_at = NULL WHERE workspace_id = ? AND id = ?",
                                connection.getWorkspaceId(),
                                row);
            }
        };
    }

    private Delivery signed(Connection connection, String route, String event, String id, String payload) {
        String[] segments = route.split("/", 2);
        String secret =
                new String(routes.signingSecret(segments[0], segments[1]).orElseThrow(), StandardCharsets.UTF_8);
        return signed(connection, route, secret, event, id, payload);
    }

    private Delivery signed(
            Connection connection, String route, String secret, String event, String id, String payload) {
        String body = """
                {"id":"%s","webhookSubscriptionId":"%s","event":"%s","payload":%s}
                """.formatted(id, held(connection).single().orElseThrow().nativeId(), event, payload);
        String time = Long.toString(Instant.now().toEpochMilli());
        return new Delivery(
                "/webhooks/outline/" + route,
                Map.of(signatureHeader(), "t=" + time + ",s=" + hmac(secret, time + "." + body)),
                body);
    }

    @Override
    String signatureHeader() {
        return "Outline-Signature";
    }

    @Test
    void shouldStoreTheEventForTheWorkspaceOfTheRouteWhenTwoConnectionsHoldTheSameSubscriptionId() {
        String subscription = UUID.randomUUID().toString();
        var first = connect(
                ConnectionState.ACTIVE,
                this::connection,
                ConnectionWebhookFixtures.subscription(
                        subscription, routes.issue().route()));
        var second = connect(
                ConnectionState.ACTIVE,
                workspace -> connection(workspace, OTHER_ORIGIN),
                ConnectionWebhookFixtures.subscription(
                        subscription, routes.issue().route()));

        var forFirst = delivery(first, handledEvent(), UUID.randomUUID().toString());
        assertThat(post(forFirst)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedPayloads(first)).containsExactly(kept(forFirst));
        assertThat(storedPayloads(second)).isEmpty();

        var forSecond = delivery(second, handledEvent(), UUID.randomUUID().toString());
        assertThat(post(forSecond)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedPayloads(first)).containsExactly(kept(forFirst));
        assertThat(storedPayloads(second)).containsExactly(kept(forSecond));
    }

    /** One workspace holds both, so only the route can tell for which of them the event came. */
    @Test
    void shouldStoreTheEventForTheConnectionOfTheRouteWhenOneWorkspaceHoldsTwo() {
        String subscription = UUID.randomUUID().toString();
        var first = connect(
                ConnectionState.ACTIVE,
                this::connection,
                ConnectionWebhookFixtures.subscription(
                        subscription, routes.issue().route()));
        var beside = connection(workspace(first), new OutlineConfig(OTHER_ORIGIN, "other-team"));
        beside.setCredentials(new BearerToken("synthetic-token", null), credentials);
        var second = connect(
                ConnectionState.ACTIVE,
                beside,
                ConnectionWebhookFixtures.subscription(
                        subscription, routes.issue().route()));

        // Two servers can also give their deliveries the same number.
        String id = UUID.randomUUID().toString();
        assertThat(post(delivery(second, handledEvent(), id))).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(connectionsWithEvents(first)).containsExactly(second.getId());

        assertThat(post(delivery(first, handledEvent(), id))).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(connectionsWithEvents(first)).containsExactlyInAnyOrder(first.getId(), second.getId());
    }

    private List<@Nullable Long> connectionsWithEvents(Connection connection) {
        return jdbc.queryForList(
                "SELECT connection_id FROM provider_event WHERE workspace_id = ?",
                Long.class,
                connection.getWorkspaceId());
    }

    @Test
    void shouldStoreNothingWhenAnotherValidRouteNamesTheSubscription() {
        var connection = connect(ConnectionState.ACTIVE);
        double before = rejected("no-subscription");
        var foreign = signed(
                connection,
                routes.issue().route(),
                handledEvent(),
                UUID.randomUUID().toString(),
                PAYLOAD);

        assertThat(post(foreign)).isEqualTo(HttpStatus.ACCEPTED);

        assertThat(rejected("no-subscription")).isEqualTo(before + 1);
        assertThat(storedPayloads(connection)).isEmpty();
    }
}
